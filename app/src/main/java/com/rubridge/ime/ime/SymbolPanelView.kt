package com.rubridge.ime.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

enum class SymbolCategory(val label: String, val items: List<String>) {
    COMMON(
        label = "常用",
        items = listOf(
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "0",
            "，", "。", "？", "！", "、", "：", "；", "“", "”", "（", "）", "《", "》",
            ",", ".", "?", "!", ":", ";", "\"", "'", "(", ")", "«", "»", "—", "№",
            "-", "_", "/", "@", "#", "$", "₽", "¥", "%", "&", "*", "+", "=", "~", "……"
        )
    ),
    CHINESE(
        label = "中文",
        items = listOf(
            "，", "。", "？", "！", "、", "：", "；", "·", "……", "—", "～", "￥",
            "“", "”", "‘", "’", "（", "）", "【", "】", "《", "》", "〈", "〉", "「", "」", "『", "』", "〔", "〕",
            "①", "②", "③", "④", "⑤", "⑥", "⑦", "⑧", "⑨", "⑩",
            "Ⅰ", "Ⅱ", "Ⅲ", "Ⅳ", "Ⅴ", "Ⅵ", "Ⅶ", "Ⅷ", "Ⅸ", "Ⅹ",
            "※", "§", "°", "℃", "‰", "№"
        )
    ),
    RUSSIAN(
        label = "俄文",
        items = listOf(
            "«", "»", "„", "“", "—", "–", "№", "§", "₽", "€", "$", "¥", "£",
            "ё", "Ё", "ъ", "Ъ",
            "а́", "е́", "и́", "о́", "у́", "ы́", "э́", "ю́", "я́",
            "!", "?", ":", ";", ",", ".", "-", "(", ")", "[", "]", "{", "}", "/", "\\",
            "°", "±", "×", "÷", "%", "@", "#", "*"
        )
    ),
    MATH(
        label = "数学",
        items = listOf(
            "+", "-", "×", "÷", "=", "≠", "≈", "<", ">", "≤", "≥", "%", "‰", "^", "√", "∞",
            "∑", "∏", "π", "±", "°", "′", "″", "∝", "∈", "∉", "⊂", "∪", "∩",
            "→", "←", "↑", "↓", "↔", "⇒", "⇔", "↗", "↘",
            "✓", "✔", "✕", "✖", "★", "☆", "●", "○", "■", "□", "◆", "◇", "•", "·"
        )
    ),
    EMOJI(
        label = "Emoji",
        items = listOf(
            "😂", "🤣", "😊", "😄", "😁", "😍", "🥰", "😘", "😉", "😅", "🥲", "😌",
            "😭", "😤", "😠", "🤔", "🫡", "😮", "😱", "😴", "🤒", "🥳", "🤯", "😎",
            "👍", "👎", "👌", "✌️", "🤞", "🙏", "🤝", "👏", "🙌", "💪", "🫶", "👀",
            "❤️", "🧡", "💛", "💚", "💙", "💔", "🔥", "✨", "🎉", "💯", "⭐", "⚡",
            "☀️", "🌧️", "❄️", "🌙", "☕", "🍵", "🍺", "🍷", "🍜", "🍕", "🎂", "🍰",
            "✈️", "🚆", "🚇", "🚗", "📍", "🏠", "🏢", "⏰", "📅", "📄", "💼", "💻",
            "📱", "📞", "💰", "🎁", "🎵", "📸", "🇨🇳", "🇷🇺", "🇺🇿", "🇰🇿", "🌍", "✅"
        )
    )
}

interface SymbolPanelListener {
    fun onSymbolSelected(symbol: String)
    fun onSymbolBackspace()
    fun onSymbolOpenNumberPad()
    fun onSymbolClose()
}

/**
 * Scrollable categorized Symbol & Emoji panel tailored for OPPO Find N5 (folded & unfolded widths).
 */
class SymbolPanelView(context: Context) : LinearLayout(context) {

    var listener: SymbolPanelListener? = null
    var hapticEnabled: Boolean = true

    private var activeCategory: SymbolCategory = SymbolCategory.COMMON
    private var isWideScreen: Boolean = false
    private var palette: ImePalette = ImeTheme.Light
    private val density = resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())

    private val gridContainer: LinearLayout
    private val scrollView: ScrollView
    private val tabButtons = LinkedHashMap<SymbolCategory, TextView>()
    private lateinit var abcBtn: TextView
    private lateinit var numPadBtn: TextView
    private lateinit var delBtn: TextView

    init {
        orientation = VERTICAL
        setBackgroundColor(palette.keyboardBg)
        setPadding(dp(6), dp(6), dp(6), dp(6))

        scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(192))
        }

        gridContainer = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        scrollView.addView(gridContainer)
        addView(scrollView)

        addView(buildBottomTabBar())
        renderGrid()
    }

    fun configure(wide: Boolean, initialCategory: SymbolCategory? = null, theme: ImePalette = palette) {
        isWideScreen = wide
        palette = theme
        if (initialCategory != null) {
            activeCategory = initialCategory
        }
        setBackgroundColor(palette.keyboardBg)
        val heightDp = if (wide) 224 else 192
        scrollView.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(heightDp))
        updateTabStyles()
        renderGrid()
    }

    private fun buildBottomTabBar(): LinearLayout {
        val bar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply {
                topMargin = dp(6)
            }
        }

        abcBtn = TextView(context).apply {
            text = "ABC"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER
            background = makeRoundRect(palette.funcNormal, 8)
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1.15f).apply {
                rightMargin = dp(3)
            }
            setOnClickListener {
                tick(this)
                listener?.onSymbolClose()
            }
        }
        bar.addView(abcBtn)

        numPadBtn = TextView(context).apply {
            text = "123"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER
            background = makeRoundRect(palette.funcNormal, 8)
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1.05f).apply {
                rightMargin = dp(3)
            }
            setOnClickListener {
                tick(this)
                listener?.onSymbolOpenNumberPad()
            }
        }
        bar.addView(numPadBtn)

        SymbolCategory.entries.forEach { cat ->
            val tab = TextView(context).apply {
                text = cat.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                    leftMargin = dp(2)
                    rightMargin = dp(2)
                }
                setOnClickListener {
                    tick(this)
                    activeCategory = cat
                    updateTabStyles()
                    renderGrid()
                }
            }
            tabButtons[cat] = tab
            bar.addView(tab)
        }

        delBtn = buildRepeatBackspaceButton()
        bar.addView(delBtn)
        updateTabStyles()
        return bar
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildRepeatBackspaceButton(): TextView {
        val btn = TextView(context).apply {
            text = "⌫"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER
            background = makeRoundRect(palette.funcNormal, 8)
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1.25f).apply {
                leftMargin = dp(4)
            }
        }
        var repeatCount = 0
        val repeatRun = object : Runnable {
            override fun run() {
                tick(btn)
                listener?.onSymbolBackspace()
                repeatCount++
                val delay = if (repeatCount > 8) 38L else 75L
                handler.postDelayed(this, delay)
            }
        }
        btn.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    repeatCount = 0
                    v.background = makeRoundRect(palette.funcPressed, 8)
                    tick(v)
                    listener?.onSymbolBackspace()
                    handler.removeCallbacks(repeatRun)
                    handler.postDelayed(repeatRun, 360L)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.background = makeRoundRect(palette.funcNormal, 8)
                    handler.removeCallbacks(repeatRun)
                    true
                }
                else -> false
            }
        }
        return btn
    }

    private fun updateTabStyles() {
        if (::abcBtn.isInitialized) {
            abcBtn.setTextColor(palette.textPrimary)
            abcBtn.background = makeRoundRect(palette.funcNormal, 8)
        }
        if (::numPadBtn.isInitialized) {
            numPadBtn.setTextColor(palette.textPrimary)
            numPadBtn.background = makeRoundRect(palette.funcNormal, 8)
        }
        if (::delBtn.isInitialized) {
            delBtn.setTextColor(palette.textPrimary)
            delBtn.background = makeRoundRect(palette.funcNormal, 8)
        }
        tabButtons.forEach { (cat, tv) ->
            val selected = cat == activeCategory
            tv.setTextColor(if (selected) palette.accentText else palette.textPrimary)
            tv.background = makeRoundRect(if (selected) palette.accentNormal else palette.keyNormal, 8)
        }
    }

    private fun renderGrid() {
        gridContainer.removeAllViews()
        scrollView.scrollTo(0, 0)

        val cols = when {
            isWideScreen && activeCategory == SymbolCategory.EMOJI -> 10
            isWideScreen -> 12
            activeCategory == SymbolCategory.EMOJI -> 7
            else -> 8
        }
        val rowHeightPx = dp(if (activeCategory == SymbolCategory.EMOJI) 44 else 42)
        val textSp = if (activeCategory == SymbolCategory.EMOJI) 22f else 18f

        val items = activeCategory.items
        var idx = 0
        while (idx < items.size) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, rowHeightPx).apply {
                    bottomMargin = dp(4)
                }
            }
            for (c in 0 until cols) {
                if (idx < items.size) {
                    val sym = items[idx++]
                    val cell = TextView(context).apply {
                        text = sym
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                        setTextColor(palette.textPrimary)
                        gravity = Gravity.CENTER
                        background = makeRoundRect(palette.keyNormal, 7)
                        layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                            leftMargin = dp(2)
                            rightMargin = dp(2)
                        }
                        setOnClickListener {
                            tick(this)
                            listener?.onSymbolSelected(sym)
                        }
                    }
                    row.addView(cell)
                } else {
                    row.addView(View(context).apply {
                        layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                            leftMargin = dp(2)
                            rightMargin = dp(2)
                        }
                    })
                }
            }
            gridContainer.addView(row)
        }
    }

    private fun tick(view: View) {
        if (hapticEnabled) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    private fun makeRoundRect(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
        }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()
}
