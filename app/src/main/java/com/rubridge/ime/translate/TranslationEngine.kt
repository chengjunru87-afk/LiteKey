package com.rubridge.ime.translate

import com.rubridge.ime.prefs.ApiConfig
import com.rubridge.ime.prefs.ListenerGender
import com.rubridge.ime.prefs.SpeakerGender
import com.rubridge.ime.prefs.TranslationTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class TranslationDirection {
    ZH_TO_RU,
    RU_TO_ZH
}

data class ContextTurn(
    val speaker: String, // "other_ru" or "me"
    val source: String,
    val translated: String
)

data class TranslationResult(
    val text: String,
    val latencyMs: Long,
    val fromCache: Boolean,
    val providerName: String
)

class TranslationException(message: String) : Exception(message)

/**
 * High-speed LLM translation engine supporting OpenAI-compatible endpoints
 * (DeepSeek, Qwen, Zhipu GLM, Gemini OpenAI endpoint, OpenAI, Custom relays)
 * as well as native Gemini generateContent endpoints.
 */
class TranslationEngine {

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .connectionPool(ConnectionPool(4, 3, TimeUnit.MINUTES))
        .retryOnConnectionFailure(true)
        .build()

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > 120
        }
    }

    suspend fun translate(
        sourceText: String,
        direction: TranslationDirection,
        tone: TranslationTone,
        config: ApiConfig,
        personalGlossary: String = "",
        contextHistory: List<ContextTurn> = emptyList(),
        speakerGender: SpeakerGender = SpeakerGender.MALE,
        listenerGender: ListenerGender = ListenerGender.AUTO,
        bypassCache: Boolean = false
    ): TranslationResult = withContext(Dispatchers.IO) {
        val trimmed = sourceText.trim()
        if (trimmed.isEmpty()) {
            throw TranslationException("没有可翻译的内容")
        }
        if (config.apiKey.isBlank()) {
            throw TranslationException("请先点击「设置」填写 API Key")
        }

        val ctxSig = if (contextHistory.isEmpty()) "" else contextHistory.hashCode().toString()
        val glossarySig = if (personalGlossary.isBlank()) "" else personalGlossary.hashCode().toString()
        val genderSig = "${speakerGender.id}:${listenerGender.id}"
        val cacheKey = "${config.provider.id}|${config.model}|${direction.name}|${tone.id}|$genderSig|$glossarySig|$ctxSig|$trimmed"
        if (!bypassCache) {
            val cached = synchronized(cacheLock) { cache[cacheKey] }
            if (cached != null) {
                return@withContext TranslationResult(
                    text = cached,
                    latencyMs = 0L,
                    fromCache = true,
                    providerName = config.provider.displayName
                )
            }
        }

        val systemPrompt = buildSystemPrompt(
            direction = direction,
            tone = tone,
            personalGlossary = personalGlossary,
            contextHistory = contextHistory,
            speakerGender = speakerGender,
            listenerGender = listenerGender
        )
        val startMs = System.currentTimeMillis()
        val translated = if (config.baseUrl.contains(":generateContent")) {
            callGeminiNative(config, systemPrompt, trimmed)
        } else {
            callOpenAiCompatible(config, systemPrompt, trimmed)
        }
        val elapsed = System.currentTimeMillis() - startMs
        val cleaned = cleanModelOutput(translated)
        if (cleaned.isEmpty()) {
            throw TranslationException("模型返回为空，请检查模型名称")
        }

        synchronized(cacheLock) {
            cache[cacheKey] = cleaned
        }

        TranslationResult(
            text = cleaned,
            latencyMs = elapsed,
            fromCache = false,
            providerName = config.provider.displayName
        )
    }

    suspend fun correctPinyinToChinese(
        rawPinyin: String,
        precedingText: String,
        config: ApiConfig,
        personalGlossary: String = ""
    ): TranslationResult = withContext(Dispatchers.IO) {
        val cleaned = rawPinyin.trim().lowercase()
        if (cleaned.length < 3) {
            throw TranslationException("拼音过短")
        }
        if (config.apiKey.isBlank()) {
            throw TranslationException("未配置 API Key")
        }

        val ctxTail = precedingText.trim().takeLast(30)
        val cacheKey = "AI_PY|${config.provider.id}|${config.model}|${ctxTail.hashCode()}|$cleaned"
        val cached = synchronized(cacheLock) { cache[cacheKey] }
        if (cached != null) {
            return@withContext TranslationResult(cached, 0L, true, config.provider.displayName)
        }

        val systemPrompt = buildPinyinCorrectionPrompt(personalGlossary)
        val userPayload = if (ctxTail.isNotEmpty()) {
            "Context before cursor: $ctxTail\nSpaceless pinyin: $cleaned"
        } else {
            "Spaceless pinyin: $cleaned"
        }

        val startMs = System.currentTimeMillis()
        val rawOut = if (config.baseUrl.contains(":generateContent")) {
            callGeminiNative(config, systemPrompt, userPayload)
        } else {
            callOpenAiCompatible(config, systemPrompt, userPayload, maxTokens = 64, temperature = 0.1)
        }
        val elapsed = System.currentTimeMillis() - startMs
        val resultText = cleanModelOutput(rawOut).replace("\n", "").trim()
        if (resultText.isEmpty()) {
            throw TranslationException("AI 拼音纠错返回为空")
        }

        synchronized(cacheLock) { cache[cacheKey] = resultText }
        TranslationResult(resultText, elapsed, false, config.provider.displayName)
    }

    suspend fun translatePinyinDirectToRussian(
        rawPinyin: String,
        precedingChineseSegment: String,
        tone: TranslationTone,
        config: ApiConfig,
        personalGlossary: String = "",
        contextHistory: List<ContextTurn> = emptyList(),
        speakerGender: SpeakerGender = SpeakerGender.MALE,
        listenerGender: ListenerGender = ListenerGender.AUTO
    ): TranslationResult = withContext(Dispatchers.IO) {
        val cleaned = rawPinyin.trim().lowercase()
        val prefix = precedingChineseSegment.trim()
        if (cleaned.isEmpty() && prefix.isEmpty()) {
            throw TranslationException("没有可翻译的内容")
        }
        if (config.apiKey.isBlank()) {
            throw TranslationException("请先点击「设置」填写 API Key")
        }

        val combinedPayload = if (prefix.isNotEmpty()) "$prefix + $cleaned" else cleaned
        val cacheKey = "PY2RU|${config.provider.id}|${config.model}|${tone.id}|${speakerGender.id}:${listenerGender.id}|${contextHistory.hashCode()}|$combinedPayload"
        val cached = synchronized(cacheLock) { cache[cacheKey] }
        if (cached != null) {
            return@withContext TranslationResult(cached, 0L, true, config.provider.displayName)
        }

        val systemPrompt = buildPinyinToRussianPrompt(
            tone = tone,
            personalGlossary = personalGlossary,
            contextHistory = contextHistory,
            speakerGender = speakerGender,
            listenerGender = listenerGender
        )
        val userPayload = if (prefix.isNotEmpty()) {
            "Existing Chinese prefix: $prefix\nContinuing spaceless Chinese pinyin (may contain minor QWERTY typos): $cleaned\nTranslate the ENTIRE combined intended sentence into Russian."
        } else {
            "Spaceless Chinese pinyin (may contain minor QWERTY typos): $cleaned"
        }

        val startMs = System.currentTimeMillis()
        val rawOut = if (config.baseUrl.contains(":generateContent")) {
            callGeminiNative(config, systemPrompt, userPayload)
        } else {
            callOpenAiCompatible(config, systemPrompt, userPayload, maxTokens = 200, temperature = 0.2)
        }
        val elapsed = System.currentTimeMillis() - startMs
        val resultText = cleanModelOutput(rawOut)
        if (resultText.isEmpty()) {
            throw TranslationException("模型返回为空")
        }

        synchronized(cacheLock) { cache[cacheKey] = resultText }
        TranslationResult(resultText, elapsed, false, config.provider.displayName)
    }

    private fun callOpenAiCompatible(
        config: ApiConfig,
        systemPrompt: String,
        userText: String,
        maxTokens: Int? = null,
        temperature: Double = 0.2
    ): String {
        val url = normalizeOpenAiUrl(config.baseUrl)
        val bodyJson = JSONObject().apply {
            put("model", config.model)
            put("temperature", temperature)
            put("stream", false)
            if (maxTokens != null) {
                put("max_tokens", maxTokens)
            }
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
                put(JSONObject().put("role", "user").put("content", userText))
            })
        }

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Content-Type", "application/json")
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        executeRequest(request) { responseBody ->
            parseOpenAiResponse(responseBody)
        }
            .let { return it }
    }

    private fun callGeminiNative(
        config: ApiConfig,
        systemPrompt: String,
        userText: String
    ): String {
        val sep = if (config.baseUrl.contains("?")) "&" else "?"
        val url = "${config.baseUrl}${sep}key=${config.apiKey}"
        val bodyJson = JSONObject().apply {
            put("systemInstruction", JSONObject().put(
                "parts", JSONArray().put(JSONObject().put("text", systemPrompt))
            ))
            put("contents", JSONArray().put(
                JSONObject().put("role", "user").put(
                    "parts", JSONArray().put(JSONObject().put("text", userText))
                )
            ))
            put("generationConfig", JSONObject().put("temperature", 0.2))
        }

        val request = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return executeRequest(request) { responseBody ->
            parseGeminiNativeResponse(responseBody)
        }
    }

    private fun executeRequest(request: Request, parser: (String) -> String): String {
        try {
            client.newCall(request).execute().use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val hint = when (resp.code) {
                        401 -> "API Key 无效或已过期 (401)"
                        402 -> "账户余额不足 (402)"
                        403 -> "无权限访问该模型或地区受限 (403)"
                        404 -> "接口地址或模型名称不存在 (404)"
                        429 -> "请求过于频繁或额度超限 (429)"
                        in 500..599 -> "服务商服务器繁忙 (${resp.code})"
                        else -> "请求失败 (${resp.code})"
                    }
                    throw TranslationException(hint)
                }
                return parser(rawBody)
            }
        } catch (e: TranslationException) {
            throw e
        } catch (e: IOException) {
            throw TranslationException("网络连接超时或无法访问接口：${e.message ?: "请检查网络/代理"}")
        } catch (e: Exception) {
            throw TranslationException("解析翻译结果失败：${e.message ?: "未知错误"}")
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun buildPinyinCorrectionPrompt(personalGlossary: String = ""): String {
            val sb = StringBuilder(
                "You are an ultra-accurate Simplified Chinese IME decoder. " +
                    "Convert the user's continuous spaceless Chinese Pinyin (which may contain QWERTY adjacent-key typos, letter transpositions, missing letters, or fuzzy pinyin like z/zh, c/ch, s/sh, n/l, in/ing) into the single most likely natural Simplified Chinese phrase or sentence. " +
                    "Use the preceding context before the cursor if provided to choose the most coherent words. " +
                    "Output ONLY the decoded Simplified Chinese text with zero explanations, zero quotes, and zero extra symbols."
            )
            if (personalGlossary.isNotBlank()) {
                sb.append("\nUser glossary/names for reference:\n").append(personalGlossary.trim().take(300))
            }
            return sb.toString()
        }

        fun buildPinyinToRussianPrompt(
            tone: TranslationTone,
            personalGlossary: String = "",
            contextHistory: List<ContextTurn> = emptyList(),
            speakerGender: SpeakerGender = SpeakerGender.MALE,
            listenerGender: ListenerGender = ListenerGender.AUTO
        ): String {
            val sb = StringBuilder(
                "You are an expert Chinese Pinyin decoder and Chinese-to-Russian translator. " +
                    "The user typed continuous spaceless Simplified Chinese Pinyin (possibly with QWERTY finger-slip typos, transposed letters, or fuzzy pinyin) instead of selecting Hanzi. " +
                    "Mentally decode the intended natural Chinese sentence accurately, then translate it directly into idiomatic, natural Russian. " +
                    "${tone.promptInstruction} " +
                    "Ensure strict Russian grammatical accuracy (6-case declensions, gender/number/case agreement, proper verb aspect). " +
                    "Output ONLY the final Russian translation with zero Chinese text, zero explanations, zero quotes, and zero markdown."
            )
            if (speakerGender.promptRule.isNotEmpty()) {
                sb.append("\n\n").append(speakerGender.promptRule)
            }
            if (listenerGender.promptRule.isNotEmpty()) {
                sb.append("\n").append(listenerGender.promptRule)
            }
            if (personalGlossary.isNotBlank()) {
                sb.append("\n\nUser preferences & custom glossary:\n").append(personalGlossary.trim().take(600))
            }
            if (contextHistory.isNotEmpty()) {
                sb.append("\n\nRecent conversation context (use ONLY for pronouns/gender/topic; translate ONLY the new message):\n")
                contextHistory.takeLast(4).forEach { turn ->
                    val roleTag = if (turn.speaker == "other_ru") "Other person" else "User"
                    sb.append("- ").append(roleTag).append(": ")
                        .append(turn.source.take(120))
                        .append(" => ")
                        .append(turn.translated.take(120))
                        .append('\n')
                }
            }
            return sb.toString()
        }

        fun buildSystemPrompt(
            direction: TranslationDirection,
            tone: TranslationTone,
            personalGlossary: String = "",
            contextHistory: List<ContextTurn> = emptyList(),
            speakerGender: SpeakerGender = SpeakerGender.MALE,
            listenerGender: ListenerGender = ListenerGender.AUTO
        ): String {
            val base = when (direction) {
                TranslationDirection.ZH_TO_RU ->
                    "You are an expert Chinese-to-Russian translator. Translate the user's text into accurate, natural Russian. " +
                        "${tone.promptInstruction} " +
                        "Ensure strict Russian grammatical accuracy: exact 6-case declensions (падежи), noun-adjective gender/number/case agreement, proper verb aspect (совершенный/несовершенный вид), and natural declension of names. " +
                        "Preserve emojis, numbers, names, and punctuation intent. " +
                        "Output ONLY the final Russian translation text with zero explanations, zero quotes, and zero markdown."

                TranslationDirection.RU_TO_ZH ->
                    "You are an expert Russian-to-Chinese translator. Translate the user's Russian text into accurate, clear, idiomatic Simplified Chinese. " +
                        "Output ONLY the Chinese translation with zero explanations, zero quotes, and zero markdown."
            }

            val sb = StringBuilder(base)
            if (direction == TranslationDirection.ZH_TO_RU) {
                if (speakerGender.promptRule.isNotEmpty()) {
                    sb.append("\n\n").append(speakerGender.promptRule)
                }
                if (listenerGender.promptRule.isNotEmpty()) {
                    sb.append("\n").append(listenerGender.promptRule)
                }
            }
            if (personalGlossary.isNotBlank()) {
                sb.append("\n\nUser preferences & custom glossary (follow strictly when relevant):\n")
                sb.append(personalGlossary.trim().take(600))
            }
            if (contextHistory.isNotEmpty()) {
                sb.append("\n\nRecent conversation context (use ONLY to disambiguate pronouns, grammatical gender, tense, and topic; translate ONLY the new user message):\n")
                contextHistory.takeLast(4).forEach { turn ->
                    val roleTag = if (turn.speaker == "other_ru") "Other person" else "User"
                    sb.append("- ").append(roleTag).append(": ")
                        .append(turn.source.take(120))
                        .append(" => ")
                        .append(turn.translated.take(120))
                        .append('\n')
                }
            }
            return sb.toString()
        }

        fun normalizeOpenAiUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim().trimEnd('/')
            return when {
                trimmed.endsWith("/chat/completions") -> trimmed
                trimmed.endsWith("/v1") -> "$trimmed/chat/completions"
                else -> trimmed
            }
        }

        fun parseOpenAiResponse(rawJson: String): String {
            val root = JSONObject(rawJson)
            val choices = root.optJSONArray("choices")
                ?: throw TranslationException("响应中缺少 choices 字段")
            if (choices.length() == 0) {
                throw TranslationException("响应 choices 为空")
            }
            val msg = choices.getJSONObject(0).optJSONObject("message")
                ?: throw TranslationException("响应中缺少 message 字段")
            return msg.optString("content", "")
        }

        fun parseGeminiNativeResponse(rawJson: String): String {
            val root = JSONObject(rawJson)
            val candidates = root.optJSONArray("candidates")
                ?: throw TranslationException("Gemini 响应缺少 candidates")
            val content = candidates.getJSONObject(0).optJSONObject("content")
            val parts = content?.optJSONArray("parts")
            return parts?.optJSONObject(0)?.optString("text", "").orEmpty()
        }

        fun cleanModelOutput(raw: String): String {
            var s = raw.trim()
            // Strip accidental markdown fences or surrounding quotes
            if (s.startsWith("```")) {
                s = s.removePrefix("```").substringAfter('\n', s).removeSuffix("```").trim()
            }
            if ((s.startsWith("\"") && s.endsWith("\"") && s.length >= 2) ||
                (s.startsWith("«") && s.endsWith("»") && s.length >= 2 && !s.substring(1, s.length - 1).contains('»'))
            ) {
                s = s.substring(1, s.length - 1).trim()
            }
            return s
        }
    }
}
