package com.rubridge.ime.prefs

import android.content.Context
import android.content.SharedPreferences

enum class TranslationProvider(
    val id: String,
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val hint: String
) {
    DEEPSEEK(
        id = "deepseek",
        displayName = "DeepSeek（推荐·国内直连）",
        defaultBaseUrl = "https://api.deepseek.com/v1/chat/completions",
        defaultModel = "deepseek-chat",
        hint = "国内直连速度快、中俄互译准确且便宜"
    ),
    QWEN(
        id = "qwen",
        displayName = "通义千问 Qwen（国内直连）",
        defaultBaseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
        defaultModel = "qwen-plus",
        hint = "阿里云百炼，速度极快（也可用 qwen-turbo）"
    ),
    ZHIPU(
        id = "zhipu",
        displayName = "智谱 GLM（国内直连）",
        defaultBaseUrl = "https://open.bigmodel.cn/api/paas/v4/chat/completions",
        defaultModel = "glm-4-flash",
        hint = "glm-4-flash 极速低成本，也可用 glm-4-plus"
    ),
    GEMINI(
        id = "gemini",
        displayName = "Google Gemini（需代理）",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        defaultModel = "gemini-2.0-flash",
        hint = "无思考延迟、秒出且俄语极其地道（也可用 gemini-2.5-flash）"
    ),
    OPENAI(
        id = "openai",
        displayName = "OpenAI（需代理）",
        defaultBaseUrl = "https://api.openai.com/v1/chat/completions",
        defaultModel = "gpt-4o-mini",
        hint = "响应快、质量稳（也可用 gpt-4.1-mini）"
    ),
    CUSTOM(
        id = "custom",
        displayName = "自定义 OpenAI 兼容接口",
        defaultBaseUrl = "https://api.openai.com/v1/chat/completions",
        defaultModel = "gpt-4o-mini",
        hint = "支持任意中转站 / SiliconFlow / OpenRouter / 本地模型"
    );

    companion object {
        fun fromId(id: String?): TranslationProvider =
            entries.firstOrNull { it.id == id } ?: DEEPSEEK
    }
}

enum class TranslationTone(
    val id: String,
    val shortLabel: String,
    val fullLabel: String,
    val promptInstruction: String
) {
    CASUAL(
        id = "casual",
        shortLabel = "口语",
        fullLabel = "日常口语 (ты)",
        promptInstruction = "Use natural, idiomatic everyday conversational Russian (informal 'ты' when addressing a friend/peer). Sound like a native Russian speaker chatting, not a textbook."
    ),
    POLITE(
        id = "polite",
        shortLabel = "正式",
        fullLabel = "礼貌正式 (вы)",
        promptInstruction = "Use polite, respectful, natural Russian (formal 'вы' when addressing someone). Suitable for colleagues, teachers, elders, or polite daily communication."
    ),
    BUSINESS(
        id = "business",
        shortLabel = "商务",
        fullLabel = "学术商务",
        promptInstruction = "Use precise, formal, grammatically impeccable business/academic Russian with accurate terminology and formal phrasing."
    );

    fun next(): TranslationTone = when (this) {
        CASUAL -> POLITE
        POLITE -> BUSINESS
        BUSINESS -> CASUAL
    }

    companion object {
        fun fromId(id: String?): TranslationTone =
            entries.firstOrNull { it.id == id } ?: CASUAL
    }
}

enum class KeyboardLanguage(val id: String, val badge: String, val spaceLabel: String) {
    CN("cn", "中", "中文"),
    EN("en", "EN", "English"),
    RU("ru", "RU", "Русский");

    fun next(): KeyboardLanguage = when (this) {
        CN -> RU
        RU -> EN
        EN -> CN
    }

    companion object {
        fun fromId(id: String?): KeyboardLanguage =
            entries.firstOrNull { it.id == id } ?: CN
    }
}

enum class SpeakerGender(val id: String, val label: String, val promptRule: String) {
    MALE(
        id = "male",
        label = "男性（“我”默认用阳性）",
        promptRule = "The speaker ('I' / 我) is MALE: always use MASCULINE past-tense verb forms and adjectives for the speaker (e.g., Я приехал, Я отправил, Я рад, Я устал)."
    ),
    FEMALE(
        id = "female",
        label = "女性（“我”默认用阴性）",
        promptRule = "The speaker ('I' / 我) is FEMALE: always use FEMININE past-tense verb forms and adjectives for the speaker (e.g., Я приехала, Я отправила, Я рада, Я устала)."
    ),
    NEUTRAL(
        id = "neutral",
        label = "不指定（由模型自动判断）",
        promptRule = ""
    );

    companion object {
        fun fromId(id: String?): SpeakerGender =
            entries.firstOrNull { it.id == id } ?: MALE
    }
}

enum class ListenerGender(val id: String, val shortTag: String, val label: String, val promptRule: String) {
    AUTO(
        id = "auto",
        shortTag = "自动",
        label = "自动（根据聊天上下文推断）",
        promptRule = "For the listener ('you' / 你), infer grammatical gender from conversation context if available; otherwise use the most natural neutral or standard form."
    ),
    MALE(
        id = "male",
        shortTag = "对男",
        label = "男性（对方用阳性）",
        promptRule = "The listener ('you' / 你) is MALE: when using singular ты, use MASCULINE past-tense verb forms and adjectives (e.g., Ты приехал?, Ты занят?)."
    ),
    FEMALE(
        id = "female",
        shortTag = "对女",
        label = "女性（对方用阴性）",
        promptRule = "The listener ('you' / 你) is FEMALE: when using singular ты, use FEMININE past-tense verb forms and adjectives (e.g., Ты приехала?, Ты занята?)."
    );

    fun next(): ListenerGender = when (this) {
        AUTO -> MALE
        MALE -> FEMALE
        FEMALE -> AUTO
    }

    companion object {
        fun fromId(id: String?): ListenerGender =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class ThemeMode(val id: String, val label: String) {
    SYSTEM("system", "跟随系统自动切换（推荐·夜间自动深色）"),
    LIGHT("light", "始终浅色"),
    DARK("dark", "始终深色");

    companion object {
        fun fromId(id: String?): ThemeMode =
            entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

data class ApiConfig(
    val provider: TranslationProvider,
    val baseUrl: String,
    val model: String,
    val apiKey: String
)

class ImePrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var provider: TranslationProvider
        get() = TranslationProvider.fromId(prefs.getString(KEY_PROVIDER, TranslationProvider.DEEPSEEK.id))
        set(value) { prefs.edit().putString(KEY_PROVIDER, value.id).apply() }

    var tone: TranslationTone
        get() = TranslationTone.fromId(prefs.getString(KEY_TONE, TranslationTone.CASUAL.id))
        set(value) { prefs.edit().putString(KEY_TONE, value.id).apply() }

    var language: KeyboardLanguage
        get() = KeyboardLanguage.fromId(prefs.getString(KEY_LANGUAGE, KeyboardLanguage.CN.id))
        set(value) { prefs.edit().putString(KEY_LANGUAGE, value.id).apply() }

    var unfoldedSplitMode: Boolean
        get() = prefs.getBoolean(KEY_UNFOLDED_SPLIT, false)
        set(value) { prefs.edit().putBoolean(KEY_UNFOLDED_SPLIT, value).apply() }

    var hapticEnabled: Boolean
        get() = prefs.getBoolean(KEY_HAPTIC, true)
        set(value) { prefs.edit().putBoolean(KEY_HAPTIC, value).apply() }

    var showNumberRowOnWide: Boolean
        get() = prefs.getBoolean(KEY_WIDE_NUMBER_ROW, true)
        set(value) { prefs.edit().putBoolean(KEY_WIDE_NUMBER_ROW, value).apply() }

    var clipboardRuPeekEnabled: Boolean
        get() = prefs.getBoolean(KEY_CLIPBOARD_PEEK, true)
        set(value) { prefs.edit().putBoolean(KEY_CLIPBOARD_PEEK, value).apply() }

    var autoTranslateInBox: Boolean
        get() = prefs.getBoolean(KEY_AUTO_TRANSLATE_BOX, true)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_TRANSLATE_BOX, value).apply() }

    var contextMemoryEnabled: Boolean
        get() = prefs.getBoolean(KEY_CONTEXT_MEMORY, true)
        set(value) { prefs.edit().putBoolean(KEY_CONTEXT_MEMORY, value).apply() }

    var personalGlossary: String
        get() = prefs.getString(KEY_PERSONAL_GLOSSARY, "")?.trim().orEmpty()
        set(value) { prefs.edit().putString(KEY_PERSONAL_GLOSSARY, value.trim()).apply() }

    var speakerGender: SpeakerGender
        get() = SpeakerGender.fromId(prefs.getString(KEY_SPEAKER_GENDER, SpeakerGender.MALE.id))
        set(value) { prefs.edit().putString(KEY_SPEAKER_GENDER, value.id).apply() }

    var listenerGender: ListenerGender
        get() = ListenerGender.fromId(prefs.getString(KEY_LISTENER_GENDER, ListenerGender.AUTO.id))
        set(value) { prefs.edit().putString(KEY_LISTENER_GENDER, value.id).apply() }

    var fuzzyPinyinEnabled: Boolean
        get() = prefs.getBoolean(KEY_FUZZY_PINYIN, true)
        set(value) { prefs.edit().putBoolean(KEY_FUZZY_PINYIN, value).apply() }

    var typoCorrectionEnabled: Boolean
        get() = prefs.getBoolean(KEY_TYPO_CORRECTION, true)
        set(value) { prefs.edit().putBoolean(KEY_TYPO_CORRECTION, value).apply() }

    var themeMode: ThemeMode
        get() = ThemeMode.fromId(prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.id))
        set(value) { prefs.edit().putString(KEY_THEME_MODE, value.id).apply() }

    var clipboardHistoryJson: String
        get() = prefs.getString(KEY_CLIPBOARD_HISTORY, "").orEmpty()
        set(value) { prefs.edit().putString(KEY_CLIPBOARD_HISTORY, value).apply() }

    var otpAutoDetectEnabled: Boolean
        get() = prefs.getBoolean(KEY_OTP_AUTO_DETECT, true)
        set(value) { prefs.edit().putBoolean(KEY_OTP_AUTO_DETECT, value).apply() }

    var aiPinyinAssistEnabled: Boolean
        get() = prefs.getBoolean(KEY_AI_PINYIN_ASSIST, true)
        set(value) { prefs.edit().putBoolean(KEY_AI_PINYIN_ASSIST, value).apply() }

    var showTranslateBoxChip: Boolean
        get() = prefs.getBoolean(KEY_SHOW_TRANSLATE_BOX_CHIP, false)
        set(value) { prefs.edit().putBoolean(KEY_SHOW_TRANSLATE_BOX_CHIP, value).apply() }

    /** 0 = 紧凑, 1 = 标准, 2 = 舒适 */
    var keyboardHeightLevel: Int
        get() = prefs.getInt(KEY_HEIGHT_LEVEL, 1).coerceIn(0, 2)
        set(value) { prefs.edit().putInt(KEY_HEIGHT_LEVEL, value.coerceIn(0, 2)).apply() }

    fun getApiKey(p: TranslationProvider = provider): String =
        prefs.getString("api_key_${p.id}", "")?.trim().orEmpty()

    fun setApiKey(p: TranslationProvider, key: String) {
        prefs.edit().putString("api_key_${p.id}", key.trim()).apply()
    }

    fun getModel(p: TranslationProvider = provider): String {
        val saved = prefs.getString("model_${p.id}", "")?.trim().orEmpty()
        return saved.ifEmpty { p.defaultModel }
    }

    fun setModel(p: TranslationProvider, model: String) {
        prefs.edit().putString("model_${p.id}", model.trim()).apply()
    }

    fun getBaseUrl(p: TranslationProvider = provider): String {
        val saved = prefs.getString("base_url_${p.id}", "")?.trim().orEmpty()
        return saved.ifEmpty { p.defaultBaseUrl }
    }

    fun setBaseUrl(p: TranslationProvider, url: String) {
        prefs.edit().putString("base_url_${p.id}", url.trim()).apply()
    }

    fun getActiveApiConfig(): ApiConfig {
        val p = provider
        return ApiConfig(
            provider = p,
            baseUrl = getBaseUrl(p),
            model = getModel(p),
            apiKey = getApiKey(p)
        )
    }

    fun getUserWordBoostMap(): Map<String, Int> {
        val raw = prefs.getString(KEY_USER_FREQ, "").orEmpty()
        if (raw.isEmpty()) return emptyMap()
        val result = HashMap<String, Int>()
        raw.split('\n').forEach { line ->
            val idx = line.lastIndexOf('\t')
            if (idx > 0) {
                val word = line.substring(0, idx)
                val count = line.substring(idx + 1).toIntOrNull() ?: return@forEach
                result[word] = count
            }
        }
        return result
    }

    fun saveUserWordBoostMap(map: Map<String, Int>) {
        // Keep top 400 learned words so SharedPreferences stays tiny
        val serialized = map.entries
            .sortedByDescending { it.value }
            .take(400)
            .joinToString("\n") { "${it.key}\t${it.value}" }
        prefs.edit().putString(KEY_USER_FREQ, serialized).apply()
    }

    companion object {
        private const val PREFS_NAME = "rubridge_ime_prefs"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_TONE = "tone"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_UNFOLDED_SPLIT = "unfolded_split"
        private const val KEY_HAPTIC = "haptic_enabled"
        private const val KEY_WIDE_NUMBER_ROW = "wide_number_row"
        private const val KEY_CLIPBOARD_PEEK = "clipboard_peek"
        private const val KEY_AUTO_TRANSLATE_BOX = "auto_translate_box"
        private const val KEY_CONTEXT_MEMORY = "context_memory_enabled"
        private const val KEY_PERSONAL_GLOSSARY = "personal_glossary"
        private const val KEY_SPEAKER_GENDER = "speaker_gender"
        private const val KEY_LISTENER_GENDER = "listener_gender"
        private const val KEY_FUZZY_PINYIN = "fuzzy_pinyin"
        private const val KEY_TYPO_CORRECTION = "typo_correction"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_CLIPBOARD_HISTORY = "clipboard_history_json"
        private const val KEY_OTP_AUTO_DETECT = "otp_auto_detect"
        private const val KEY_AI_PINYIN_ASSIST = "ai_pinyin_assist"
        private const val KEY_SHOW_TRANSLATE_BOX_CHIP = "show_translate_box_chip"
        private const val KEY_HEIGHT_LEVEL = "height_level"
        private const val KEY_USER_FREQ = "user_word_freq"
    }
}
