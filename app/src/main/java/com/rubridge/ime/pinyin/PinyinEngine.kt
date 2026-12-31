package com.rubridge.ime.pinyin

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ln

data class PinyinCandidate(
    val text: String,
    val consumedChars: Int,
    val score: Double = 0.0,
    val isSentence: Boolean = false,
    val isAiGuess: Boolean = false
)

data class PinyinQueryResult(
    val displayPinyin: String,
    val candidates: List<PinyinCandidate>
)

private data class DictEntry(
    val text: String,
    val weight: Int
)

/**
 * Fast, pure-Kotlin offline Simplified Chinese Pinyin engine with flagship typing assists:
 * - Full Pinyin single chars (8,500+) & multi-char phrases (55,000+)
 * - Dynamic-programming (Viterbi) whole-sentence decoding
 * - QWERTY neighbor-key typo correction (e.g. "nihap" -> "你好", "woxiangqumosiko" -> "我想去莫斯科")
 * - Adjacent letter transposition repair (e.g. "nhiao" -> "你好", "xeixie" -> "谢谢")
 * - Fuzzy Pinyin support (z/zh, c/ch, s/sh, n/l, f/h, an/ang, en/eng, in/ing)
 * - Prefix completion for long common phrases (e.g. "nihaom" -> "你好吗")
 * - Post-commit next-word association prediction (e.g. "你好" -> ["请问", "呀", "吗", ...])
 * - Adaptive user word-frequency learning
 */
class PinyinEngine {

    private val validSyllables = HashSet<String>(512)
    private val charMap = HashMap<String, List<DictEntry>>(512)
    private val exactWordMap = HashMap<String, ArrayList<DictEntry>>(40000)
    private val initialsMap = HashMap<String, ArrayList<DictEntry>>(16000)
    private val wordPrefixMap = HashMap<String, ArrayList<DictEntry>>(20000)
    private val syllablePrefixCache = HashMap<String, List<String>>(2048)
    private val nextWordMap = HashMap<String, List<String>>(5000)
    private val userBoost = ConcurrentHashMap<String, Int>()

    @Volatile
    var isReady: Boolean = false
        private set

    fun load(
        charsStream: InputStream,
        wordsStream: InputStream,
        nextStream: InputStream? = null,
        initialUserBoost: Map<String, Int> = emptyMap()
    ) {
        userBoost.clear()
        userBoost.putAll(initialUserBoost)

        BufferedReader(InputStreamReader(charsStream, Charsets.UTF_8)).use { reader ->
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val l = line ?: continue
                val tab = l.indexOf('\t')
                if (tab <= 0) continue
                val syl = l.substring(0, tab)
                val body = l.substring(tab + 1)
                validSyllables.add(syl)
                val list = ArrayList<DictEntry>(32)
                body.split(',').forEach { token ->
                    val colon = token.indexOf(':')
                    if (colon > 0) {
                        val ch = token.substring(0, colon)
                        val w = token.substring(colon + 1).toIntOrNull() ?: 1
                        list.add(DictEntry(ch, w))
                    }
                }
                charMap[syl] = list
            }
        }

        // Build syllable prefix index
        val prefixTmp = HashMap<String, MutableList<Pair<String, Int>>>()
        for ((syl, entries) in charMap) {
            val topW = entries.firstOrNull()?.weight ?: 1
            for (len in 1..minOf(syl.length, 5)) {
                val p = syl.substring(0, len)
                prefixTmp.getOrPut(p) { ArrayList() }.add(syl to topW)
            }
        }
        for ((p, pairs) in prefixTmp) {
            syllablePrefixCache[p] = pairs.sortedByDescending { it.second }.map { it.first }
        }

        // Load words (already sorted descending by weight)
        var wordRank = 0
        BufferedReader(InputStreamReader(wordsStream, Charsets.UTF_8)).use { reader ->
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val l = line ?: continue
                val p1 = l.indexOf('\t')
                if (p1 <= 0) continue
                val p2 = l.indexOf('\t', p1 + 1)
                if (p2 <= p1) continue
                val p3 = l.indexOf('\t', p2 + 1)
                if (p3 <= p2) continue

                val joined = l.substring(0, p1)
                val initials = l.substring(p1 + 1, p2)
                val text = l.substring(p2 + 1, p3)
                val weight = l.substring(p3 + 1).toIntOrNull() ?: 1
                val entry = DictEntry(text, weight)

                val exactList = exactWordMap.getOrPut(joined) { ArrayList(4) }
                if (exactList.size < 12) {
                    exactList.add(entry)
                }

                if (initials.length in 2..6) {
                    val initList = initialsMap.getOrPut(initials) { ArrayList(4) }
                    if (initList.size < 10) {
                        initList.add(entry)
                    }
                }

                // Index prefixes of top 12,000 high-frequency words for instant lookahead completion
                if (wordRank < 12000 && joined.length >= 5) {
                    val minP = 4
                    val maxP = minOf(joined.length - 1, 9)
                    for (plen in minP..maxP) {
                        val pref = joined.substring(0, plen)
                        val plist = wordPrefixMap.getOrPut(pref) { ArrayList(3) }
                        if (plist.size < 4) {
                            plist.add(entry)
                        }
                    }
                }
                wordRank++
            }
        }

        // Load next-word association table
        if (nextStream != null) {
            BufferedReader(InputStreamReader(nextStream, Charsets.UTF_8)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val l = line ?: continue
                    val tab = l.indexOf('\t')
                    if (tab <= 0) continue
                    val prefix = l.substring(0, tab)
                    val items = l.substring(tab + 1).split(',').filter { it.isNotEmpty() }
                    if (items.isNotEmpty()) {
                        nextWordMap[prefix] = items
                    }
                }
            }
        }

        isReady = true
    }

    fun recordSelection(text: String) {
        if (text.isBlank()) return
        val prev = userBoost[text] ?: 0
        userBoost[text] = (prev + 1).coerceAtMost(500)
    }

    fun exportUserBoost(): Map<String, Int> = HashMap(userBoost)

    /**
     * Post-commit next-word association prediction (e.g. after typing "你好" -> ["请问", "呀", "吗", ...]).
     */
    fun predictNext(committedText: String, maxItems: Int = 10): List<String> {
        if (!isReady || committedText.isEmpty()) return emptyList()
        val trimmed = committedText.trim()
        if (trimmed.isEmpty()) return emptyList()

        val result = LinkedHashSet<String>()
        val maxLookback = minOf(4, trimmed.length)
        for (len in maxLookback downTo 1) {
            val suffix = trimmed.substring(trimmed.length - len)
            nextWordMap[suffix]?.forEach { cand ->
                result.add(cand)
                if (result.size >= maxItems) return result.toList()
            }
        }
        return result.toList()
    }

    fun query(
        rawInput: String,
        maxCandidates: Int = 48,
        fuzzyEnabled: Boolean = true,
        typoCorrectionEnabled: Boolean = true,
        touchBiases: IntArray? = null
    ): PinyinQueryResult {
        val cleaned = rawInput.lowercase().filter { it in 'a'..'z' || it == '\'' }
        if (cleaned.isEmpty()) {
            return PinyinQueryResult("", emptyList())
        }
        if (!isReady) {
            return PinyinQueryResult(cleaned, listOf(PinyinCandidate(cleaned, cleaned.length)))
        }

        val spans = segmentSyllables(cleaned)
        val displayPinyin = spans.joinToString("'") { it.text }
        val pureNoApos = cleaned.replace("'", "")

        val results = LinkedHashMap<String, PinyinCandidate>()
        fun addCandidate(text: String, consumed: Int, score: Double, isSentence: Boolean = false) {
            val boosted = score + boostBonus(text)
            val existing = results[text]
            if (existing == null || boosted > existing.score) {
                results[text] = PinyinCandidate(text, consumed, boosted, isSentence)
            }
        }

        // 1. Exact full-input word matches (highest priority)
        val exactHits = exactWordMap[pureNoApos]
        exactHits?.forEachIndexed { idx, e ->
            addCandidate(
                text = e.text,
                consumed = cleaned.length,
                score = 220.0 + ln(e.weight.toDouble() + 1.0) * 5.0 - idx * 0.5
            )
        }

        // 2. Viterbi / DP whole-sentence decoding over spans
        val hasInvalidSpan = spans.any { !validSyllables.contains(it.text) }
        if (spans.size >= 2) {
            val sentence = decodeSentenceDp(spans, allowRepair = typoCorrectionEnabled, fuzzyEnabled = fuzzyEnabled)
            if (sentence != null) {
                addCandidate(
                    text = sentence.first,
                    consumed = cleaned.length,
                    score = (if (hasInvalidSpan) 172.0 else 200.0) + sentence.second,
                    isSentence = true
                )
            }
        }

        // 3. Lookahead prefix completion for high-frequency phrases (e.g. "nihaom" -> "你好吗")
        if (pureNoApos.length in 4..9 && exactHits == null) {
            wordPrefixMap[pureNoApos]?.forEachIndexed { idx, e ->
                addCandidate(
                    text = e.text,
                    consumed = cleaned.length,
                    score = 186.0 + ln(e.weight.toDouble() + 1.0) * 3.8 - idx * 1.2
                )
            }
        }

        // 4. Smart Typo Correction (transposition + QWERTY neighbor-key repair)
        if (typoCorrectionEnabled && exactHits == null && pureNoApos.length in 3..14) {
            // 4a. Adjacent letter transposition (e.g. "nhiao" -> "nihao", "xeixie" -> "xiexie", "wdoe" -> "wode")
            for (i in 0 until pureNoApos.length - 1) {
                if (pureNoApos[i] == pureNoApos[i + 1]) continue
                val swapped = buildString(pureNoApos.length) {
                    append(pureNoApos, 0, i)
                    append(pureNoApos[i + 1])
                    append(pureNoApos[i])
                    append(pureNoApos, i + 2, pureNoApos.length)
                }
                exactWordMap[swapped]?.take(3)?.forEachIndexed { idx, e ->
                    addCandidate(
                        text = e.text,
                        consumed = cleaned.length,
                        score = 194.0 + ln(e.weight.toDouble() + 1.0) * 4.5 - idx * 1.0
                    )
                }
            }

            // 4b. Single-key QWERTY physical neighbor substitution (prioritizing finger-edge bias if available!)
            for (i in pureNoApos.indices) {
                val ch = pureNoApos[i]
                val neighbors = QWERTY_NEIGHBORS[ch] ?: continue
                val bias = if (touchBiases != null && i < touchBiases.size) touchBiases[i] else 0
                val preferredNb = directionalNeighbor(ch, bias)
                for (nb in neighbors) {
                    val alt = buildString(pureNoApos.length) {
                        append(pureNoApos, 0, i)
                        append(nb)
                        append(pureNoApos, i + 1, pureNoApos.length)
                    }
                    val dirBonus = if (preferredNb != null && nb == preferredNb) 10.0 else 0.0
                    exactWordMap[alt]?.take(2)?.forEachIndexed { idx, e ->
                        addCandidate(
                            text = e.text,
                            consumed = cleaned.length,
                            score = 190.0 + dirBonus + ln(e.weight.toDouble() + 1.0) * 4.4 - idx * 1.0
                        )
                    }
                }
            }
        }

        // 4c. Long fast-typed sentence repair (up to 28 letters): if any span is invalid, repair near invalid region
        if (typoCorrectionEnabled && exactHits == null && pureNoApos.length in 6..28 && hasInvalidSpan) {
            trySentenceNeighborRepair(pureNoApos, fuzzyEnabled)?.let { (repairedText, score) ->
                addCandidate(
                    text = repairedText,
                    consumed = cleaned.length,
                    score = 196.0 + score,
                    isSentence = true
                )
            }
        }

        // 5. Fuzzy Pinyin exact word lookup (e.g. "sijian" -> "shijian", "zongguo" -> "zhongguo", "neng/nen")
        if (fuzzyEnabled && spans.size in 1..4) {
            generateFuzzyWordKeys(spans).forEach { fuzzyKey ->
                if (fuzzyKey != pureNoApos) {
                    exactWordMap[fuzzyKey]?.take(4)?.forEachIndexed { idx, e ->
                        addCandidate(
                            text = e.text,
                            consumed = cleaned.length,
                            score = 185.0 + ln(e.weight.toDouble() + 1.0) * 4.2 - idx * 1.0
                        )
                    }
                }
            }
        }

        // 6. Initials / Jianpin matching (e.g. "nh" -> "你好", "els" -> "俄罗斯", "bhys" -> "不好意思")
        if (pureNoApos.length in 2..6 && spans.all { it.text.length == 1 || !validSyllables.contains(it.text) }) {
            initialsMap[pureNoApos]?.forEachIndexed { idx, e ->
                addCandidate(
                    text = e.text,
                    consumed = cleaned.length,
                    score = 178.0 + ln(e.weight.toDouble() + 1.0) * 4.2 - idx * 0.8
                )
            }
        } else if (pureNoApos.length in 2..4) {
            initialsMap[pureNoApos]?.take(4)?.forEachIndexed { idx, e ->
                addCandidate(
                    text = e.text,
                    consumed = cleaned.length,
                    score = 135.0 + ln(e.weight.toDouble() + 1.0) * 3.0 - idx * 1.2
                )
            }
        }

        // 7. Prefix multi-syllable word matches
        if (spans.size >= 2) {
            val maxPrefix = minOf(spans.size - 1, 6)
            for (endIdx in maxPrefix downTo 2) {
                val joinedPrefix = buildString {
                    for (k in 0 until endIdx) append(spans[k].text)
                }
                val consumed = spans[endIdx - 1].endExclusive
                exactWordMap[joinedPrefix]?.take(6)?.forEachIndexed { idx, e ->
                    addCandidate(
                        text = e.text,
                        consumed = consumed,
                        score = 110.0 + endIdx * 8.0 + ln(e.weight.toDouble() + 1.0) * 2.5 - idx
                    )
                }
            }
        }

        // 8. Single syllable / partial syllable character candidates (plus fuzzy single syllable)
        if (spans.size == 1 && !validSyllables.contains(spans[0].text)) {
            val matchedSyls = syllablePrefixCache[spans[0].text].orEmpty().take(5)
            matchedSyls.forEachIndexed { sIdx, syl ->
                charMap[syl]?.take(10)?.forEachIndexed { cIdx, e ->
                    addCandidate(
                        text = e.text,
                        consumed = cleaned.length,
                        score = 95.0 - sIdx * 5.0 + ln(e.weight.toDouble() + 1.0) * 2.5 - cIdx * 0.6
                    )
                }
            }
            // Single-syllable neighbor repair (e.g. "wj" -> "wo" / "wu")
            if (typoCorrectionEnabled && spans[0].text.length in 2..6) {
                for (nbSyl in repairSyllableByNeighbor(spans[0].text).take(3)) {
                    charMap[nbSyl]?.take(6)?.forEachIndexed { cIdx, e ->
                        addCandidate(
                            text = e.text,
                            consumed = cleaned.length,
                            score = 88.0 + ln(e.weight.toDouble() + 1.0) * 2.2 - cIdx * 0.6
                        )
                    }
                }
            }
        } else if (spans.isNotEmpty()) {
            val first = spans[0]
            val exactChars = charMap[first.text]
            if (exactChars != null) {
                val limit = if (spans.size == 1) 42 else 16
                exactChars.take(limit).forEachIndexed { idx, e ->
                    val base = if (spans.size == 1) 160.0 else 70.0
                    addCandidate(
                        text = e.text,
                        consumed = first.endExclusive,
                        score = base + ln(e.weight.toDouble() + 1.0) * 3.0 - idx * 0.4
                    )
                }
                if (fuzzyEnabled && spans.size == 1) {
                    fuzzyVariantsForSyllable(first.text).forEach { altSyl ->
                        if (altSyl != first.text) {
                            charMap[altSyl]?.take(10)?.forEachIndexed { idx, e ->
                                addCandidate(
                                    text = e.text,
                                    consumed = first.endExclusive,
                                    score = 138.0 + ln(e.weight.toDouble() + 1.0) * 2.5 - idx * 0.5
                                )
                            }
                        }
                    }
                }
            } else {
                val matchedSyls = syllablePrefixCache[first.text].orEmpty().take(3)
                matchedSyls.forEachIndexed { sIdx, syl ->
                    charMap[syl]?.take(6)?.forEachIndexed { cIdx, e ->
                        addCandidate(
                            text = e.text,
                            consumed = first.endExclusive,
                            score = 55.0 - sIdx * 4.0 + ln(e.weight.toDouble() + 1.0) * 2.0 - cIdx * 0.5
                        )
                    }
                }
            }
        }

        // Always keep raw letters as last fallback candidate
        addCandidate(cleaned, cleaned.length, -100.0)

        val sorted = results.values
            .sortedByDescending { it.score }
            .take(maxCandidates)

        return PinyinQueryResult(displayPinyin, sorted)
    }

    private fun boostBonus(text: String): Double {
        val count = userBoost[text] ?: return 0.0
        return 18.0 + ln(count.toDouble() + 1.0) * 10.0
    }

    private data class SyllableSpan(
        val text: String,
        val start: Int,
        val endExclusive: Int
    )

    private fun segmentSyllables(input: String): List<SyllableSpan> {
        val result = ArrayList<SyllableSpan>()
        var chunkStart = 0
        while (chunkStart < input.length) {
            if (input[chunkStart] == '\'') {
                chunkStart++
                continue
            }
            var chunkEnd = input.indexOf('\'', chunkStart)
            if (chunkEnd == -1) chunkEnd = input.length
            val chunk = input.substring(chunkStart, chunkEnd)
            val segs = segmentChunkDp(chunk, chunkStart)
            result.addAll(segs)
            chunkStart = chunkEnd + 1
        }
        return result
    }

    private fun segmentChunkDp(chunk: String, offset: Int): List<SyllableSpan> {
        val n = chunk.length
        if (n == 0) return emptyList()

        val dpScore = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val prevIdx = IntArray(n + 1) { -1 }
        dpScore[0] = 0.0

        for (i in 0 until n) {
            if (dpScore[i] == Double.NEGATIVE_INFINITY) continue
            val maxLen = minOf(6, n - i)
            var matchedValid = false
            for (len in maxLen downTo 1) {
                val sub = chunk.substring(i, i + len)
                if (validSyllables.contains(sub)) {
                    matchedValid = true
                    val weightBonus = ln((charMap[sub]?.firstOrNull()?.weight ?: 10).toDouble() + 1.0) * 0.25
                    val stepScore = (len * len) * 2.5 - 8.0 + weightBonus
                    if (dpScore[i] + stepScore > dpScore[i + len]) {
                        dpScore[i + len] = dpScore[i] + stepScore
                        prevIdx[i + len] = i
                    }
                }
            }
            if (i + 1 <= n) {
                val rest = chunk.substring(i)
                if (rest.length <= 5 && !validSyllables.contains(rest) && syllablePrefixCache.containsKey(rest)) {
                    val stepScore = (rest.length * rest.length) * 1.1 - 10.0
                    if (dpScore[i] + stepScore > dpScore[n]) {
                        dpScore[n] = dpScore[i] + stepScore
                        prevIdx[n] = i
                    }
                }
            }
            val fallbackScore = dpScore[i] - 25.0
            if (!matchedValid && fallbackScore > dpScore[i + 1]) {
                dpScore[i + 1] = fallbackScore
                prevIdx[i + 1] = i
            } else if (fallbackScore > dpScore[i + 1]) {
                dpScore[i + 1] = fallbackScore
                prevIdx[i + 1] = i
            }
        }

        val spans = ArrayList<SyllableSpan>()
        var cur = n
        while (cur > 0) {
            val prev = prevIdx[cur].coerceAtLeast(0)
            spans.add(SyllableSpan(chunk.substring(prev, cur), offset + prev, offset + cur))
            cur = prev
        }
        spans.reverse()
        return spans
    }

    private fun decodeSentenceDp(
        spans: List<SyllableSpan>,
        allowRepair: Boolean,
        fuzzyEnabled: Boolean
    ): Pair<String, Double>? {
        val m = spans.size
        val dp = DoubleArray(m + 1) { Double.NEGATIVE_INFINITY }
        val prev = IntArray(m + 1) { -1 }
        val chosen = arrayOfNulls<String>(m + 1)
        dp[0] = 0.0

        // Precompute optional repaired syllable alternatives for each span
        val spanOptions = Array(m) { idx ->
            val raw = spans[idx].text
            val opts = LinkedHashSet<String>()
            opts.add(raw)
            if (fuzzyEnabled && validSyllables.contains(raw)) {
                fuzzyVariantsForSyllable(raw).take(2).forEach { opts.add(it) }
            }
            if (allowRepair && !validSyllables.contains(raw)) {
                repairSyllableByNeighbor(raw).take(3).forEach { opts.add(it) }
            }
            opts.toList()
        }

        for (i in 0 until m) {
            if (dp[i] == Double.NEGATIVE_INFINITY) continue

            // Try multi-character words of length 2..6
            val maxWordLen = minOf(6, m - i)
            for (len in 2..maxWordLen) {
                // Fast exact path first
                val exactJoined = buildString {
                    for (k in i until i + len) append(spans[k].text)
                }
                var topWord = exactWordMap[exactJoined]?.firstOrNull()
                var repairPenalty = 0.0

                // If exact phrase missed and repair/fuzzy enabled, try single-span substitution inside this phrase window
                if (topWord == null && (allowRepair || fuzzyEnabled) && len <= 4) {
                    var bestAlt: DictEntry? = null
                    for (pos in 0 until len) {
                        val alts = spanOptions[i + pos]
                        if (alts.size <= 1) continue
                        for (aIdx in 1 until alts.size) {
                            val altJoined = buildString {
                                for (k in 0 until len) {
                                    append(if (k == pos) alts[aIdx] else spans[i + k].text)
                                }
                            }
                            val hit = exactWordMap[altJoined]?.firstOrNull()
                            if (hit != null && (bestAlt == null || hit.weight > bestAlt.weight)) {
                                bestAlt = hit
                            }
                        }
                    }
                    if (bestAlt != null) {
                        topWord = bestAlt
                        repairPenalty = 3.5
                    }
                }

                if (topWord != null) {
                    val score = len * (ln(topWord.weight.toDouble() + 1.0) * 1.2 + 4.0) - 10.0 - repairPenalty + boostBonus(topWord.text) * 0.25
                    if (dp[i] + score > dp[i + len]) {
                        dp[i + len] = dp[i] + score
                        prev[i + len] = i
                        chosen[i + len] = topWord.text
                    }
                }
            }

            // Try single syllable character
            val syl = spans[i].text
            val topChar = charMap[syl]?.firstOrNull()
                ?: spanOptions[i].drop(1).firstNotNullOfOrNull { charMap[it]?.firstOrNull() }
                ?: syllablePrefixCache[syl]?.firstOrNull()?.let { charMap[it]?.firstOrNull() }
            if (topChar != null) {
                val penalty = if (charMap.containsKey(syl)) 0.0 else 4.0
                val score = ln(topChar.weight.toDouble() + 1.0) * 0.85 - 10.0 - penalty + boostBonus(topChar.text) * 0.15
                if (dp[i] + score > dp[i + 1]) {
                    dp[i + 1] = dp[i] + score
                    prev[i + 1] = i
                    chosen[i + 1] = topChar.text
                }
            }
        }

        if (dp[m] == Double.NEGATIVE_INFINITY) return null

        val parts = ArrayList<String>()
        var cur = m
        while (cur > 0) {
            val piece = chosen[cur] ?: return null
            parts.add(piece)
            cur = prev[cur]
        }
        parts.reverse()
        val sentence = parts.joinToString("")
        return sentence to (dp[m] / m.coerceAtLeast(1))
    }

    /**
     * Repairs a single mistyped letter in a long fast-typed sentence (e.g. "woxiangqumosiko" -> "我想去莫斯科")
     * by checking neighbor substitutions near invalid spans.
     */
    private fun trySentenceNeighborRepair(pureInput: String, fuzzyEnabled: Boolean): Pair<String, Double>? {
        val origSpans = segmentSyllables(pureInput)
        val badIndices = ArrayList<Int>()
        for (sp in origSpans) {
            if (!validSyllables.contains(sp.text)) {
                for (idx in maxOf(0, sp.start - 1) until minOf(pureInput.length, sp.endExclusive + 1)) {
                    badIndices.add(idx)
                }
            }
        }
        if (badIndices.isEmpty()) return null

        var best: Pair<String, Double>? = null
        for (pos in badIndices.distinct().take(6)) {
            val ch = pureInput[pos]
            val replacements = buildString {
                QWERTY_NEIGHBORS[ch]?.let { append(it) }
                if (ch in "aeiou") append("aeiou")
            }.toCharArray().distinct().filter { it != ch }
            for (nb in replacements) {
                val candidateStr = buildString(pureInput.length) {
                    append(pureInput, 0, pos)
                    append(nb)
                    append(pureInput, pos + 1, pureInput.length)
                }
                val segs = segmentSyllables(candidateStr)
                if (segs.any { !validSyllables.contains(it.text) }) continue
                val decoded = decodeSentenceDp(segs, allowRepair = false, fuzzyEnabled = fuzzyEnabled) ?: continue
                if (best == null || decoded.second > best.second) {
                    best = decoded
                }
            }
        }
        return best
    }

    private fun repairSyllableByNeighbor(syl: String): List<String> {
        val hits = ArrayList<Pair<String, Int>>()
        // Try single neighbor substitution
        for (i in syl.indices) {
            val nbs = QWERTY_NEIGHBORS[syl[i]] ?: continue
            for (nb in nbs) {
                val alt = buildString(syl.length) {
                    append(syl, 0, i)
                    append(nb)
                    append(syl, i + 1, syl.length)
                }
                if (validSyllables.contains(alt)) {
                    hits.add(alt to (charMap[alt]?.firstOrNull()?.weight ?: 1))
                }
            }
        }
        // Try adjacent swap inside syllable
        for (i in 0 until syl.length - 1) {
            val alt = buildString(syl.length) {
                append(syl, 0, i)
                append(syl[i + 1])
                append(syl[i])
                append(syl, i + 2, syl.length)
            }
            if (validSyllables.contains(alt)) {
                hits.add(alt to (charMap[alt]?.firstOrNull()?.weight ?: 1))
            }
        }
        return hits.sortedByDescending { it.second }.map { it.first }.distinct()
    }

    private fun fuzzyVariantsForSyllable(syl: String): List<String> {
        val variants = LinkedHashSet<String>()
        variants.add(syl)

        // Initial consonant fuzzy pairs
        val initialPairs = listOf(
            "zh" to "z", "ch" to "c", "sh" to "s",
            "n" to "l", "f" to "h"
        )
        val afterInitial = LinkedHashSet<String>()
        afterInitial.add(syl)
        for ((a, b) in initialPairs) {
            if (syl.startsWith(a)) {
                afterInitial.add(b + syl.substring(a.length))
            } else if (syl.startsWith(b) && !(b.length == 1 && syl.startsWith("${b}h"))) {
                afterInitial.add(a + syl.substring(b.length))
            }
        }

        // Final nasal fuzzy pairs
        val finalPairs = listOf("ang" to "an", "eng" to "en", "ing" to "in")
        for (cand in afterInitial) {
            if (validSyllables.contains(cand)) variants.add(cand)
            for ((a, b) in finalPairs) {
                val swapped = when {
                    cand.endsWith(a) -> cand.substring(0, cand.length - a.length) + b
                    cand.endsWith(b) -> cand.substring(0, cand.length - b.length) + a
                    else -> null
                }
                if (swapped != null && validSyllables.contains(swapped)) {
                    variants.add(swapped)
                }
            }
        }
        return variants.toList()
    }

    private fun generateFuzzyWordKeys(spans: List<SyllableSpan>): List<String> {
        var acc = listOf("")
        for (sp in spans) {
            val opts = fuzzyVariantsForSyllable(sp.text).take(3)
            val next = ArrayList<String>(acc.size * opts.size)
            for (prefix in acc) {
                for (opt in opts) {
                    next.add(prefix + opt)
                    if (next.size >= 18) break
                }
                if (next.size >= 18) break
            }
            acc = next
        }
        return acc
    }

    companion object {
        private fun directionalNeighbor(ch: Char, bias: Int): Char? {
            if (bias == 0) return null
            val rows = arrayOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
            for (row in rows) {
                val idx = row.indexOf(ch)
                if (idx >= 0) {
                    val target = idx + bias
                    return if (target in row.indices) row[target] else null
                }
            }
            return null
        }

        private val QWERTY_NEIGHBORS: Map<Char, String> = mapOf(
            'q' to "wa",
            'w' to "qeas",
            'e' to "wrsd",
            'r' to "etdf",
            't' to "ryfg",
            'y' to "tugh",
            'u' to "yihj",
            'i' to "uojk",
            'o' to "ipkl",
            'p' to "ol",
            'a' to "qwsz",
            's' to "awedxz",
            'd' to "serfcx",
            'f' to "drtgvc",
            'g' to "ftyhbv",
            'h' to "gyujnb",
            'j' to "huikmn",
            'k' to "jiolm",
            'l' to "kop",
            'z' to "asx",
            'x' to "zsdc",
            'c' to "xdfv",
            'v' to "cfgb",
            'b' to "vghn",
            'n' to "bhjm",
            'm' to "njk"
        )
    }
}
