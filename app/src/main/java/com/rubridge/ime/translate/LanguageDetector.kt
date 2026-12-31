package com.rubridge.ime.translate

object LanguageDetector {

    fun containsRussian(text: CharSequence): Boolean {
        for (i in 0 until text.length) {
            val c = text[i]
            if (c in '\u0400'..'\u04FF') return true
        }
        return false
    }

    fun containsChinese(text: CharSequence): Boolean {
        for (i in 0 until text.length) {
            val c = text[i]
            if (c in '\u4E00'..'\u9FFF') return true
        }
        return false
    }

    /**
     * Checks whether clipboard text is likely a Russian message worth auto-peeking into Chinese.
     */
    fun isLikelyRussianForPeek(text: String?): Boolean {
        val trimmed = text?.trim().orEmpty()
        if (trimmed.length < 2 || trimmed.length > 800) return false
        var cyrillicCount = 0
        var cjkCount = 0
        for (c in trimmed) {
            when {
                c in '\u0400'..'\u04FF' -> cyrillicCount++
                c in '\u4E00'..'\u9FFF' -> cjkCount++
            }
        }
        // Require at least 2 Cyrillic letters and mostly Russian (not an already-Chinese message with 1 Russian word)
        return cyrillicCount >= 2 && cyrillicCount >= cjkCount
    }

    /**
     * Extracts the active tail segment before the cursor to replace in-place.
     * Takes text after the last newline (so multi-line notes translate only the current line/paragraph,
     * while chat boxes like WeChat/Telegram translate the whole draft message).
     */
    fun extractTargetSegment(textBeforeCursor: String): String {
        if (textBeforeCursor.isEmpty()) return ""
        val lastNewline = textBeforeCursor.lastIndexOf('\n')
        return if (lastNewline >= 0 && lastNewline < textBeforeCursor.length - 1) {
            textBeforeCursor.substring(lastNewline + 1)
        } else {
            textBeforeCursor
        }
    }
}
