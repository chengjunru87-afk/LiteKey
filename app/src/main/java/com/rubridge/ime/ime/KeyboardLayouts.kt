package com.rubridge.ime.ime

import com.rubridge.ime.prefs.KeyboardLanguage

enum class KeyboardPage {
    LETTERS,
    SYMBOLS_1,
    SYMBOLS_2
}

enum class ShiftState {
    OFF,
    ONCE,
    LOCKED
}

enum class KeyAction {
    CHAR,
    SHIFT,
    BACKSPACE,
    SPACE,
    ENTER,
    SWITCH_LANG,
    TOGGLE_SYMBOLS,
    TOGGLE_SYMBOLS_PAGE
}

data class KeySpec(
    val label: String,
    val output: String = label,
    val subLabel: String? = null,
    val longPressOutput: String? = null,
    val action: KeyAction = KeyAction.CHAR,
    val weight: Float = 1f,
    val isFunctional: Boolean = false,
    val isAccent: Boolean = false
)

data class KeyRowSpec(
    val keys: List<KeySpec>,
    /** Number of keys placed on the LEFT half when split keyboard is active on unfolded Find N5 */
    val splitAfterCount: Int,
    /** Horizontal side padding weight (used for centered 9-key row in unified mode) */
    val sideSpacerWeight: Float = 0f
)

object KeyboardLayouts {

    private val numberRowKeys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        .map { KeySpec(label = it, output = it, weight = 1f) }

    fun buildRows(
        language: KeyboardLanguage,
        page: KeyboardPage,
        shiftState: ShiftState,
        showNumberRow: Boolean,
        isSplitMode: Boolean,
        enterLabel: String
    ): List<KeyRowSpec> {
        return when (page) {
            KeyboardPage.LETTERS -> buildLetterRows(language, shiftState, showNumberRow, isSplitMode, enterLabel)
            KeyboardPage.SYMBOLS_1 -> buildSymbolPage1(language, isSplitMode, enterLabel)
            KeyboardPage.SYMBOLS_2 -> buildSymbolPage2(language, isSplitMode, enterLabel)
        }
    }

    private fun buildLetterRows(
        language: KeyboardLanguage,
        shiftState: ShiftState,
        showNumberRow: Boolean,
        isSplitMode: Boolean,
        enterLabel: String
    ): List<KeyRowSpec> {
        val rows = ArrayList<KeyRowSpec>(5)
        if (showNumberRow) {
            rows.add(KeyRowSpec(keys = numberRowKeys, splitAfterCount = 5))
        }

        val upper = shiftState != ShiftState.OFF
        val shiftLabel = when (shiftState) {
            ShiftState.OFF -> "⇧"
            ShiftState.ONCE -> "⬆"
            ShiftState.LOCKED -> "⇪"
        }

        if (language == KeyboardLanguage.RU) {
            // Standard Russian ЙЦУКЕН (all 33 letters: ъ on row 1, ё on long-press of е)
            val r1Chars = listOf("й", "ц", "у", "к", "е", "н", "г", "ш", "щ", "з", "х", "ъ")
            val r1Sub = listOf("1", "2", "3", "4", "ё", "5", "6", "7", "8", "9", "0", "-")
            val r1 = r1Chars.mapIndexed { idx, ch ->
                val disp = if (upper) ch.uppercase() else ch
                val lp = if (ch == "е") (if (upper) "Ё" else "ё") else r1Sub[idx]
                KeySpec(label = disp, output = disp, subLabel = r1Sub[idx], longPressOutput = lp, weight = 1f)
            }
            rows.add(KeyRowSpec(keys = r1, splitAfterCount = 6))

            val r2Chars = listOf("ф", "ы", "в", "а", "п", "р", "о", "л", "д", "ж", "э")
            val r2Lp = listOf("@", "#", "₽", "%", "«", "»", "—", "№", "(", ")", "?")
            val r2 = r2Chars.mapIndexed { idx, ch ->
                val disp = if (upper) ch.uppercase() else ch
                KeySpec(label = disp, output = disp, longPressOutput = r2Lp[idx], weight = 1f)
            }
            rows.add(KeyRowSpec(keys = r2, splitAfterCount = 5))

            val r3Chars = listOf("я", "ч", "с", "м", "и", "т", "ь", "б", "ю")
            val r3 = ArrayList<KeySpec>(11).apply {
                add(KeySpec(label = shiftLabel, action = KeyAction.SHIFT, weight = 1.45f, isFunctional = true, isAccent = shiftState == ShiftState.LOCKED))
                r3Chars.forEach { ch ->
                    val disp = if (upper) ch.uppercase() else ch
                    val lp = if (ch == "ь") (if (upper) "Ъ" else "ъ") else null
                    add(KeySpec(label = disp, output = disp, longPressOutput = lp, weight = 1f))
                }
                add(KeySpec(label = "⌫", action = KeyAction.BACKSPACE, weight = 1.45f, isFunctional = true))
            }
            rows.add(KeyRowSpec(keys = r3, splitAfterCount = 5))
        } else {
            // QWERTY for CN (Pinyin) and EN
            val isEn = language == KeyboardLanguage.EN
            val useUpper = isEn && upper
            val r1Chars = listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p")
            val r1 = r1Chars.mapIndexed { idx, ch ->
                val digit = ((idx + 1) % 10).toString()
                val disp = if (useUpper) ch.uppercase() else ch
                KeySpec(label = disp, output = disp, subLabel = if (showNumberRow) null else digit, longPressOutput = digit, weight = 1f)
            }
            rows.add(KeyRowSpec(keys = r1, splitAfterCount = 5))

            val r2Chars = listOf("a", "s", "d", "f", "g", "h", "j", "k", "l")
            val r2Lp = if (language == KeyboardLanguage.CN) {
                listOf("，", "。", "？", "！", "：", "；", "“", "”", "、")
            } else {
                listOf("@", "#", "$", "%", "&", "-", "+", "(", ")")
            }
            val r2 = r2Chars.mapIndexed { idx, ch ->
                val disp = if (useUpper) ch.uppercase() else ch
                KeySpec(label = disp, output = disp, longPressOutput = r2Lp[idx], weight = 1f)
            }
            rows.add(KeyRowSpec(keys = r2, splitAfterCount = 5, sideSpacerWeight = if (isSplitMode) 0f else 0.45f))

            val r3Chars = listOf("z", "x", "c", "v", "b", "n", "m")
            val leftFunc = if (language == KeyboardLanguage.CN) {
                KeySpec(label = "分词'", output = "'", action = KeyAction.SHIFT, weight = 1.5f, isFunctional = true)
            } else {
                KeySpec(label = shiftLabel, action = KeyAction.SHIFT, weight = 1.5f, isFunctional = true, isAccent = shiftState == ShiftState.LOCKED)
            }
            val r3 = ArrayList<KeySpec>(9).apply {
                add(leftFunc)
                r3Chars.forEach { ch ->
                    val disp = if (useUpper) ch.uppercase() else ch
                    add(KeySpec(label = disp, output = disp, weight = 1f))
                }
                add(KeySpec(label = "⌫", action = KeyAction.BACKSPACE, weight = 1.5f, isFunctional = true))
            }
            rows.add(KeyRowSpec(keys = r3, splitAfterCount = 5))
        }

        rows.add(buildBottomRow(language, isSplitMode, enterLabel, symbolsToggleLabel = "123"))
        return rows
    }

    private fun buildSymbolPage1(
        language: KeyboardLanguage,
        isSplitMode: Boolean,
        enterLabel: String
    ): List<KeyRowSpec> {
        val r1 = numberRowKeys
        val r2Symbols = if (language == KeyboardLanguage.CN) {
            listOf("，", "。", "？", "！", "：", "；", "“", "”", "（", "）")
        } else if (language == KeyboardLanguage.RU) {
            listOf("@", "#", "₽", "_", "&", "-", "+", "(", ")", "/")
        } else {
            listOf("@", "#", "$", "_", "&", "-", "+", "(", ")", "/")
        }
        val r2 = r2Symbols.map { KeySpec(label = it, output = it, weight = 1f) }

        val r3Symbols = if (language == KeyboardLanguage.CN) {
            listOf("、", "《", "》", "……", "—", "~", "@")
        } else if (language == KeyboardLanguage.RU) {
            listOf("«", "»", "—", "№", ":", ";", "?")
        } else {
            listOf("*", "\"", "'", ":", ";", "!", "?")
        }
        val r3 = ArrayList<KeySpec>(9).apply {
            add(KeySpec(label = "=\\<", action = KeyAction.TOGGLE_SYMBOLS_PAGE, weight = 1.5f, isFunctional = true))
            r3Symbols.forEach { add(KeySpec(label = it, output = it, weight = 1f)) }
            add(KeySpec(label = "⌫", action = KeyAction.BACKSPACE, weight = 1.5f, isFunctional = true))
        }

        return listOf(
            KeyRowSpec(r1, splitAfterCount = 5),
            KeyRowSpec(r2, splitAfterCount = 5),
            KeyRowSpec(r3, splitAfterCount = 5),
            buildBottomRow(language, isSplitMode, enterLabel, symbolsToggleLabel = "ABC")
        )
    }

    private fun buildSymbolPage2(
        language: KeyboardLanguage,
        isSplitMode: Boolean,
        enterLabel: String
    ): List<KeyRowSpec> {
        val r1 = listOf("~", "`", "|", "•", "√", "π", "÷", "×", "§", "Δ").map { KeySpec(it, it) }
        val r2 = listOf("₽", "¥", "$", "€", "£", "^", "°", "=", "{", "}").map { KeySpec(it, it) }
        val r3 = ArrayList<KeySpec>(9).apply {
            add(KeySpec(label = "123", action = KeyAction.TOGGLE_SYMBOLS_PAGE, weight = 1.5f, isFunctional = true))
            listOf("\\", "%", "©", "®", "™", "[", "]").forEach { add(KeySpec(it, it)) }
            add(KeySpec(label = "⌫", action = KeyAction.BACKSPACE, weight = 1.5f, isFunctional = true))
        }
        return listOf(
            KeyRowSpec(r1, splitAfterCount = 5),
            KeyRowSpec(r2, splitAfterCount = 5),
            KeyRowSpec(r3, splitAfterCount = 5),
            buildBottomRow(language, isSplitMode, enterLabel, symbolsToggleLabel = "ABC")
        )
    }

    private fun buildBottomRow(
        language: KeyboardLanguage,
        isSplitMode: Boolean,
        enterLabel: String,
        symbolsToggleLabel: String
    ): KeyRowSpec {
        val comma = if (language == KeyboardLanguage.CN) "，" else ","
        val period = if (language == KeyboardLanguage.CN) "。" else "."
        val periodLp = if (language == KeyboardLanguage.CN) "？" else "?"

        return if (isSplitMode) {
            // Left half: [123] [Lang] [,] [Space] | GAP | Right half: [Space] [.] [Enter]
            KeyRowSpec(
                keys = listOf(
                    KeySpec(label = symbolsToggleLabel, subLabel = "☺", action = KeyAction.TOGGLE_SYMBOLS, weight = 1.25f, isFunctional = true),
                    KeySpec(label = language.badge, subLabel = "🌐", action = KeyAction.SWITCH_LANG, weight = 1.2f, isFunctional = true),
                    KeySpec(label = comma, output = comma, weight = 0.9f, isFunctional = true),
                    KeySpec(label = language.spaceLabel, action = KeyAction.SPACE, weight = 2.0f),
                    KeySpec(label = "空格", action = KeyAction.SPACE, weight = 2.2f),
                    KeySpec(label = period, output = period, longPressOutput = periodLp, weight = 0.95f, isFunctional = true),
                    KeySpec(label = enterLabel, action = KeyAction.ENTER, weight = 1.75f, isFunctional = true, isAccent = true)
                ),
                splitAfterCount = 4
            )
        } else {
            KeyRowSpec(
                keys = listOf(
                    KeySpec(label = symbolsToggleLabel, subLabel = "☺", action = KeyAction.TOGGLE_SYMBOLS, weight = 1.35f, isFunctional = true),
                    KeySpec(label = language.badge, subLabel = "切", action = KeyAction.SWITCH_LANG, weight = 1.2f, isFunctional = true),
                    KeySpec(label = comma, output = comma, weight = 0.9f, isFunctional = true),
                    KeySpec(label = language.spaceLabel, action = KeyAction.SPACE, weight = 3.8f),
                    KeySpec(label = period, output = period, longPressOutput = periodLp, weight = 0.9f, isFunctional = true),
                    KeySpec(label = enterLabel, action = KeyAction.ENTER, weight = 1.75f, isFunctional = true, isAccent = true)
                ),
                splitAfterCount = 3
            )
        }
    }
}
