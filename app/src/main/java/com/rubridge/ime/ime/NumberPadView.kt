package com.rubridge.ime.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

interface NumberPadListener {
    fun onNumberPadText(text: String)
    fun onNumberPadBackspace()
    fun onNumberPadEnter()
    fun onNumberPadOpenSymbols()
    fun onNumberPadClose()
}

private enum class PadKeyKind {
    DIGIT,
    FUNC,
    ACCENT
}

private data class PadKeySpec(
    val label: String,
    val output: String = label,
    val subLabel: String? = null,
    val longPressOutput: String? = null,
    val kind: PadKeyKind = PadKeyKind.DIGIT,
    val weight: Float = 1f,
    val onTap: (() -> Unit)? = null
)

/**
 * Intuitive T9 9-grid numeric keypad tailored for mobile phones and foldables:
 * Row 1:  [+]   [1]   [2]   [3]   [⌫]
 * Row 2:  [-]   [4]   [5]   [6]   [空格]
 * Row 3:  [*]   [7]   [8]   [9]   [符号]
 * Row 4: [ABC]  [,]   [0]   [.]   [换行/发送]
 */
class NumberPadView(context: Context) : LinearLayout(context) {

    var listener: NumberPadListener? = null
    var hapticEnabled: Boolean = true

    private val density = resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())
    private var palette: ImePalette = ImeTheme.Light

    private val innerGrid: LinearLayout

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setBackgroundColor(palette.keyboardBg)

        innerGrid = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        addView(innerGrid)
    }

    fun render(
        isWideScreen: Boolean,
        heightLevel: Int,
        enterLabel: String,
        theme: ImePalette
    ) {
        palette = theme
        setBackgroundColor(palette.keyboardBg)
        innerGrid.removeAllViews()

        // On unfolded foldable / tablet screens, constrain width so 9-grid digits stay crisp and easy to tap
        val gridWidth = if (isWideScreen) dp(520) else LayoutParams.MATCH_PARENT
        innerGrid.layoutParams = LayoutParams(gridWidth, LayoutParams.WRAP_CONTENT)

        val horizPad = if (isWideScreen) dp(12) else dp(5)
        setPadding(horizPad, dp(6), horizPad, dp(6))

        val rowHeightDp = when {
            isWideScreen -> when (heightLevel) {
                0 -> 54
                2 -> 64
                else -> 58
            }
            else -> when (heightLevel) {
                0 -> 49
                2 -> 60
                else -> 54
            }
        }
        val rowHeightPx = dp(rowHeightDp)
        val rowGapPx = dp(6)
        val keyGapPx = dp(if (isWideScreen) 6 else 5)

        val rows: List<List<PadKeySpec>> = listOf(
            listOf(
                PadKeySpec("+", "+", subLabel = "=", longPressOutput = "=", kind = PadKeyKind.FUNC, weight = 0.95f),
                PadKeySpec("1", "1", kind = PadKeyKind.DIGIT, weight = 1.35f),
                PadKeySpec("2", "2", kind = PadKeyKind.DIGIT, weight = 1.35f),
                PadKeySpec("3", "3", kind = PadKeyKind.DIGIT, weight = 1.35f),
                PadKeySpec("⌫", "", kind = PadKeyKind.FUNC, weight = 1.15f, onTap = { listener?.onNumberPadBackspace() })
            ),
            listOf(
                PadKeySpec("-", "-", subLabel = "_", longPressOutput = "_", kind = PadKeyKind.FUNC, weight = 0.95f),
                PadKeySpec("4", "4", kind = PadKeyKind.DIGIT, weight = 1.35f),
                PadKeySpec("5", "5", kind = PadKeyKind.DIGIT, weight = 1.35f),
                PadKeySpec("6", "6", kind = PadKeyKind.DIGIT, weight = 1.35f),
                PadKeySpec("空格", " ", kind = PadKeyKind.FUNC, weight = 1.15f)
            ),
            listOf(
                PadKeySpec("*", "*", subLabel = "/", longPressOutput = "/", kind = PadKeyKind.FUNC, weight = 0.95f),
                PadKeySpec("7", "7", kind = PadKeyKind.DIGIT, weight = 1.35f),
                PadKeySpec("8", "8", kind = PadKeyKind.DIGIT, weight = 1.35f),
                PadKeySpec("9", "9", kind = PadKeyKind.DIGIT, weight = 1.35f),
                PadKeySpec("符号", "", subLabel = "☺", kind = PadKeyKind.FUNC, weight = 1.15f, onTap = { listener?.onNumberPadOpenSymbols() })
            ),
            listOf(
                PadKeySpec("ABC", "", kind = PadKeyKind.FUNC, weight = 0.95f, onTap = { listener?.onNumberPadClose() }),
                PadKeySpec(",", ",", subLabel = "%", longPressOutput = "%", kind = PadKeyKind.FUNC, weight = 1.35f),
                PadKeySpec("0", "0", subLabel = "00", longPressOutput = "00", kind = PadKeyKind.DIGIT, weight = 1.35f),
                PadKeySpec(".", ".", subLabel = ":", longPressOutput = ":", kind = PadKeyKind.FUNC, weight = 1.35f),
                PadKeySpec(enterLabel, "", kind = PadKeyKind.ACCENT, weight = 1.15f, onTap = { listener?.onNumberPadEnter() })
            )
        )

        rows.forEachIndexed { idx, rowKeys ->
            val rowLayout = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, rowHeightPx).apply {
                    if (idx > 0) topMargin = rowGapPx
                }
            }
            rowKeys.forEach { spec ->
                rowLayout.addView(buildKeyView(spec, keyGapPx, isWideScreen))
            }
            innerGrid.addView(rowLayout)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildKeyView(spec: PadKeySpec, keyGapPx: Int, isWideScreen: Boolean): View {
        val container = FrameLayout(context).apply {
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, spec.weight).apply {
                leftMargin = keyGapPx / 2
                rightMargin = keyGapPx / 2
            }
            background = createDrawable(spec.kind, pressed = false)
            elevation = dp(1).toFloat()
        }

        val textSizeSp = when {
            spec.kind == PadKeyKind.DIGIT -> if (isWideScreen) 24f else 23f
            spec.label == "⌫" -> 19f
            spec.label.length >= 2 -> if (isWideScreen) 14.5f else 13.5f
            else -> 19f
        }

        val labelView = TextView(context).apply {
            text = spec.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
            setTextColor(if (spec.kind == PadKeyKind.ACCENT) palette.accentText else palette.textPrimary)
            typeface = if (spec.kind == PadKeyKind.DIGIT || spec.kind == PadKeyKind.ACCENT || spec.label == "ABC") {
                Typeface.DEFAULT_BOLD
            } else {
                Typeface.DEFAULT
            }
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        container.addView(labelView)

        if (!spec.subLabel.isNullOrEmpty()) {
            val sub = TextView(context).apply {
                text = spec.subLabel
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(palette.textSecondary)
                includeFontPadding = false
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.END
                ).apply {
                    topMargin = dp(3)
                    rightMargin = dp(5)
                }
            }
            container.addView(sub)
        }

        val isBackspace = spec.label == "⌫"
        var longTriggered = false
        var repeatCount = 0

        val repeatBackspace = object : Runnable {
            override fun run() {
                tick(container)
                listener?.onNumberPadBackspace()
                repeatCount++
                val nextDelay = if (repeatCount >= 8) 35L else 72L
                handler.postDelayed(this, nextDelay)
            }
        }

        val longPressRun = Runnable {
            if (isBackspace) {
                longTriggered = true
                repeatCount = 0
                handler.post(repeatBackspace)
            } else if (!spec.longPressOutput.isNullOrEmpty()) {
                longTriggered = true
                tick(container)
                listener?.onNumberPadText(spec.longPressOutput)
            }
        }

        container.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    longTriggered = false
                    v.background = createDrawable(spec.kind, pressed = true)
                    tick(v)
                    handler.removeCallbacks(longPressRun)
                    handler.removeCallbacks(repeatBackspace)
                    if (isBackspace || !spec.longPressOutput.isNullOrEmpty()) {
                        handler.postDelayed(longPressRun, 360L)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    v.background = createDrawable(spec.kind, pressed = false)
                    handler.removeCallbacks(longPressRun)
                    handler.removeCallbacks(repeatBackspace)
                    if (!longTriggered) {
                        if (spec.onTap != null) {
                            spec.onTap.invoke()
                        } else if (spec.output.isNotEmpty()) {
                            listener?.onNumberPadText(spec.output)
                        }
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    v.background = createDrawable(spec.kind, pressed = false)
                    handler.removeCallbacks(longPressRun)
                    handler.removeCallbacks(repeatBackspace)
                    true
                }

                else -> false
            }
        }

        return container
    }

    private fun createDrawable(kind: PadKeyKind, pressed: Boolean): GradientDrawable {
        val color = when (kind) {
            PadKeyKind.ACCENT -> if (pressed) palette.accentPressed else palette.accentNormal
            PadKeyKind.FUNC -> if (pressed) palette.funcPressed else palette.funcNormal
            PadKeyKind.DIGIT -> if (pressed) palette.keyPressed else palette.keyNormal
        }
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(8).toFloat()
            setColor(color)
        }
    }

    private fun tick(view: View) {
        if (hapticEnabled) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()
}
