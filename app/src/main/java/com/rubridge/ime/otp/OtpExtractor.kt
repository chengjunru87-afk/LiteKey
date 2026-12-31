package com.rubridge.ime.otp

/**
 * Pure-Kotlin trilingual (Chinese / Russian / English) verification code (OTP) extractor.
 * Designed to catch 4-8 digit codes while avoiding false positives on years, phone numbers, and prices.
 */
object OtpExtractor {

    private val OTP_KEYWORDS = Regex(
        pattern = "(验证码|校验码|动态码|确认码|登录码|安全码|动态密码|一次性密码|短信码|" +
            "код|парол|подтвержд|провероч|" +
            "verification\\s*code|security\\s*code|login\\s*code|passcode|one[- ]?time|\\botp\\b|\\bcode\\b|\\bpin\\b)",
        option = RegexOption.IGNORE_CASE
    )

    // Pattern 1: keyword closely followed by 4-8 digit code (allowing :, ：, 是, 为, -, G-, spaces)
    private val AFTER_KEYWORD = Regex(
        pattern = "(?:验证码|校验码|动态码|确认码|登录码|安全码|动态密码|一次性密码|短信码|" +
            "код(?:\\s+подтверждения|\\s+доступа|\\s+входа)?|пароль(?:\\s+для\\s+входа)?|" +
            "verification\\s*code|security\\s*code|login\\s*code|passcode|otp|code|pin)" +
            "\\s*(?:为|是|[:：=\\-—]|is|—)?\\s*(?:[A-Za-z]-)?(?<![0-9])([0-9]{4,8})(?![0-9])",
        option = RegexOption.IGNORE_CASE
    )

    // Pattern 2: 4-8 digit code closely followed by keyword (e.g. "482916是您的验证码" / "G-482916 is your Google verification code")
    private val BEFORE_KEYWORD = Regex(
        pattern = "(?<![0-9])(?:[A-Za-z]-)?([0-9]{4,8})(?![0-9])\\s*(?:为|是|为您的|是您的|is\\s+your|—\\s*ваш|ваш)?\\s*" +
            "(?:(?:您的|你的|本次|登录|注册|安全|动态|一次性|verification|security|login|google|telegram|one[- ]?time|ваш|одноразовый)\\s*){0,3}" +
            "(?:验证码|校验码|动态码|确认码|code|otp|код)",
        option = RegexOption.IGNORE_CASE
    )

    // Fallback when keyword exists anywhere in a short message: standalone 4-8 digit token (allowing G- prefix)
    private val STANDALONE_DIGITS = Regex("(?<![0-9.])(?:[A-Za-z]-)?([0-9]{4,8})(?![0-9.%元块₽$])")

    private val PURE_CODE = Regex("^\\s*(?:[A-Za-z]-)?([0-9]{4,8})\\s*$")

    fun hasOtpKeyword(text: String): Boolean = OTP_KEYWORDS.containsMatchIn(text)

    /**
     * Extracts OTP from an SMS or system notification message (requires OTP keyword to avoid noise).
     */
    fun extractFromMessage(rawText: String?): String? {
        val text = rawText?.trim().orEmpty()
        if (text.length < 4 || text.length > 500) return null
        if (!hasOtpKeyword(text)) return null

        AFTER_KEYWORD.find(text)?.groupValues?.getOrNull(1)?.let { code ->
            if (!isLikelyYear(code)) return code
        }
        BEFORE_KEYWORD.find(text)?.groupValues?.getOrNull(1)?.let { code ->
            if (!isLikelyYear(code)) return code
        }

        // Fallback: pick first 6-digit or 4-8 digit standalone token that is not a year
        val allDigits = STANDALONE_DIGITS.findAll(text)
            .map { it.groupValues[1] }
            .filter { !isLikelyYear(it) }
            .toList()
        return allDigits.firstOrNull { it.length == 6 } ?: allDigits.firstOrNull()
    }

    /**
     * Extracts OTP from clipboard (accepts either a keyworded SMS/message OR a pure 4-8 digit code).
     */
    fun extractFromClipboard(rawText: String?): String? {
        val text = rawText?.trim().orEmpty()
        if (text.isEmpty() || text.length > 400) return null
        PURE_CODE.matchEntire(text)?.groupValues?.getOrNull(1)?.let { code ->
            if (!isLikelyYear(code)) return code
        }
        return extractFromMessage(text)
    }

    /**
     * Identifies sensitive OTP text so we never store it in persistent clipboard history or send to AI APIs.
     */
    fun isSensitiveOtpText(rawText: String?): Boolean {
        val text = rawText?.trim().orEmpty()
        if (text.isEmpty()) return false
        return extractFromMessage(text) != null || (PURE_CODE.matches(text) && !isLikelyYear(text))
    }

    private fun isLikelyYear(digits: String): Boolean {
        if (digits.length != 4) return false
        val num = digits.toIntOrNull() ?: return false
        return num in 1900..2099
    }
}
