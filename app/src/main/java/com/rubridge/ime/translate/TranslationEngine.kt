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

    private fun callOpenAiCompatible(
        config: ApiConfig,
        systemPrompt: String,
        userText: String
    ): String {
        val url = normalizeOpenAiUrl(config.baseUrl)
        val bodyJson = JSONObject().apply {
            put("model", config.model)
            put("temperature", 0.2)
            put("stream", false)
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
