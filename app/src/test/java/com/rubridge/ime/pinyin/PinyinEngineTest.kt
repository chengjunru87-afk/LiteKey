package com.rubridge.ime.pinyin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class PinyinEngineTest {

    private lateinit var engine: PinyinEngine

    @Before
    fun setUp() {
        engine = PinyinEngine()
        val assetsDir = findAssetsDir()
        File(assetsDir, "pinyin_chars.tsv").inputStream().use { chars ->
            File(assetsDir, "pinyin_words.tsv").inputStream().use { words ->
                File(assetsDir, "pinyin_next.tsv").inputStream().use { next ->
                    engine.load(chars, words, next)
                }
            }
        }
    }

    private fun findAssetsDir(): File {
        val candidates = listOf(
            File("src/main/assets"),
            File("app/src/main/assets")
        )
        return candidates.first { it.exists() }
    }

    @Test
    fun exactCommonWordsRankFirst() {
        assertEquals("你好", engine.query("nihao").candidates.first().text)
        assertEquals("俄罗斯", engine.query("eluosi").candidates.first().text)
        assertEquals("莫斯科", engine.query("mosike").candidates.first().text)
        assertEquals("翻译", engine.query("fanyi").candidates.first().text)
    }

    @Test
    fun wholeSentenceDecodingWorks() {
        val res = engine.query("woxiangqumosike")
        val topTexts = res.candidates.take(5).map { it.text }
        assertTrue("Expected full sentence decode in $topTexts", topTexts.any { it == "我想去莫斯科" })

        val res2 = engine.query("jintiantianqizhenhao")
        val top2 = res2.candidates.take(5).map { it.text }
        assertTrue("Expected 今天天气真好 in $top2", top2.any { it == "今天天气真好" })

        val res3 = engine.query("buhaoyisi")
        assertEquals("不好意思", res3.candidates.first().text)
    }

    @Test
    fun initialsJianpinMatchingWorks() {
        val res = engine.query("nh")
        assertTrue(res.candidates.take(5).any { it.text == "你好" })

        val els = engine.query("els")
        assertTrue(els.candidates.take(8).any { it.text == "俄罗斯" })
    }

    @Test
    fun manualApostropheDisambiguatesXian() {
        val res = engine.query("xi'an")
        assertTrue(res.candidates.take(5).any { it.text == "西安" })
    }

    @Test
    fun userLearningBoostsSelectedWord() {
        engine.recordSelection("轻键")
        val boost = engine.exportUserBoost()
        assertEquals(1, boost["轻键"])
    }

    @Test
    fun fastTypingNeighborTypoCorrectionWorks() {
        // 'o' mistyped as neighbor 'p' -> nihap => 你好
        val r1 = engine.query("nihap").candidates.take(5).map { it.text }
        assertTrue("Expected 你好 for 'nihap', got $r1", r1.contains("你好"))

        // 'e' mistyped as QWERTY neighbor 'r' in long sentence -> woxiangqumosikr => 我想去莫斯科
        val r2 = engine.query("woxiangqumosikr").candidates.take(5).map { it.text }
        assertTrue("Expected 我想去莫斯科 for 'woxiangqumosikr', got $r2", r2.contains("我想去莫斯科"))

        // Vowel slip 'e' -> 'o' in long sentence -> woxiangqumosiko => 我想去莫斯科
        val r3 = engine.query("woxiangqumosiko").candidates.take(5).map { it.text }
        assertTrue("Expected 我想去莫斯科 for 'woxiangqumosiko', got $r3", r3.contains("我想去莫斯科"))
    }

    @Test
    fun adjacentLetterTranspositionRepairWorks() {
        // Swapped letters: nhiao => 你好, xeixie => 谢谢
        val r1 = engine.query("nhiao").candidates.take(5).map { it.text }
        assertTrue("Expected 你好 for 'nhiao', got $r1", r1.contains("你好"))

        val r2 = engine.query("xeixie").candidates.take(5).map { it.text }
        assertTrue("Expected 谢谢 for 'xeixie', got $r2", r2.contains("谢谢"))
    }

    @Test
    fun fuzzyPinyinMatchingWorks() {
        // z/zh and s/sh fuzzy matching
        val r1 = engine.query("zongguo").candidates.take(5).map { it.text }
        assertTrue("Expected 中国 for 'zongguo', got $r1", r1.contains("中国"))

        val r2 = engine.query("sijian").candidates.take(5).map { it.text }
        assertTrue("Expected 时间 for 'sijian', got $r2", r2.contains("时间"))
    }

    @Test
    fun nextWordPredictionWorks() {
        val p1 = engine.predictNext("你好")
        assertTrue("Expected 请问 in $p1", p1.contains("请问"))

        val p2 = engine.predictNext("俄罗斯")
        assertTrue("Expected 语 or 人 in $p2", p2.contains("语") || p2.contains("人"))
    }

    @Test
    fun directionalTouchBiasBoostsIntendedNeighbor() {
        // User aimed for 'o' in "nihao" but hit left edge of 'p' (bias = -1 -> left neighbor is 'o')
        val biases = intArrayOf(0, 0, 0, 0, -1)
        val res = engine.query("nihap", touchBiases = biases)
        assertEquals("你好", res.candidates.first().text)
    }
}
