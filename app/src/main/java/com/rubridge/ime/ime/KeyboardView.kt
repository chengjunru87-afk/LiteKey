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
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

interface KeyboardListener {
    fun onKeyPress(key: KeySpec, touchBias: Int = 0)
    fun onKeyLongPress(key: KeySpec)
    fun onSpaceCursorMove(deltaSteps: Int)
}

/**
 * Tactile, low-latency custom keyboard renderer with OPPO Find N5 foldable support
 * (compact cover screen, wide unified inner screen, and thumb-friendly split inner screen).
 */
class KeyboardView(context: Context) : LinearLayout(context) {

    var listener: KeyboardListener? = null
    var hapticEnabled: Boolean = true

    private val handler = Handler(Looper.getMainLooper())
    private val density = resources.displayMetrics.density
    private val scaledTouchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var palette: ImePalette = ImeTheme.Light

    init {
        orientation = VERTICAL
        setBackgroundColor(palette.keyboardBg)
    }

    fun render(
        rows: List<KeyRowSpec>,
        isWideScreen: Boolean,
        isSplitMode: Boolean,
        heightLevel: Int,
        theme: ImePalette = ImeTheme.Light
    ) {
        palette = theme
        setBackgroundColor(palette.keyboardBg)
        removeAllViews()

        val rowHeightDp = when {
            isWideScreen && rows.size >= 5 -> when (heightLevel) {
                0 -> 46
                2 -> 56
                else -> 51
            }
            isWideScreen -> when (heightLevel) {
                0 -> 50
                2 -> 62
                else -> 56
            }
            else -> when (heightLevel) {
                0 -> 45
                2 -> 56
                else -> 50
            }
        }
        val rowHeightPx = dp(rowHeightDp)
        val rowGapPx = dp(if (isWideScreen) 6 else 5)
        val keyGapPx = dp(if (isWideScreen) 5 else 3)

        val outerHorizPad = when {
            isWideScreen && !isSplitMode -> dp(18)
            isWideScreen && isSplitMode -> dp(10)
            else -> dp(4)
        }
        setPadding(outerHorizPad, dp(5), outerHorizPad, dp(6))

        rows.forEachIndexed { rowIndex, rowSpec ->
            val rowLayout = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, rowHeightPx).apply {
                    if (rowIndex > 0) topMargin = rowGapPx
                }
            }

            if (isSplitMode && isWideScreen) {
                val leftKeys = rowSpec.keys.take(rowSpec.splitAfterCount)
                val rightKeys = rowSpec.keys.drop(rowSpec.splitAfterCount)

                val leftGroup = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                }
                val rightGroup = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                }

                leftKeys.forEach { key ->
                    leftGroup.addView(buildKeyView(key, keyGapPx, isWideScreen, rowSpec.keys.size))
                }
                rightKeys.forEach { key ->
                    rightGroup.addView(buildKeyView(key, keyGapPx, isWideScreen, rowSpec.keys.size))
                }

                val centerGap = View(context).apply {
                    layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 0.48f)
                }

                rowLayout.addView(leftGroup)
                rowLayout.addView(centerGap)
                rowLayout.addView(rightGroup)
            } else {
                if (rowSpec.sideSpacerWeight > 0f) {
                    rowLayout.addView(View(context).apply {
                        layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, rowSpec.sideSpacerWeight)
                    })
                }
                rowSpec.keys.forEach { key ->
                    rowLayout.addView(buildKeyView(key, keyGapPx, isWideScreen, rowSpec.keys.size))
                }
                if (rowSpec.sideSpacerWeight > 0f) {
                    rowLayout.addView(View(context).apply {
                        layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, rowSpec.sideSpacerWeight)
                    })
                }
            }

            addView(rowLayout)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildKeyView(
        key: KeySpec,
        keyGapPx: Int,
        isWideScreen: Boolean,
        rowKeyCount: Int
    ): View {
        val container = FrameLayout(context).apply {
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, key.weight).apply {
                leftMargin = keyGapPx / 2
                rightMargin = keyGapPx / 2
            }
            background = createKeyDrawable(key, pressed = false)
            elevation = dp(1).toFloat()
        }

        val labelTextSizeSp = when {
            key.action == KeyAction.SPACE -> if (isWideScreen) 14f else 13f
            key.action == KeyAction.ENTER -> if (isWideScreen) 15f else 14f
            key.isFunctional && key.label.length >= 3 -> if (isWideScreen) 13f else 11.5f
            key.isFunctional -> if (isWideScreen) 17f else 16f
            rowKeyCount >= 12 && !isWideScreen -> 16.5f
            rowKeyCount >= 11 && !isWideScreen -> 17.5f
            isWideScreen -> 20f
            else -> 19.5f
        }

        val mainLabel = TextView(context).apply {
            text = key.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, labelTextSizeSp)
            setTextColor(if (key.isAccent) palette.accentText else palette.textPrimary)
            typeface = if (key.isFunctional || key.isAccent) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        container.addView(mainLabel)

        if (!key.subLabel.isNullOrEmpty()) {
            val sub = TextView(context).apply {
                text = key.subLabel
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isWideScreen) 9.5f else 8.5f)
                setTextColor(if (key.isAccent) Color.parseColor("#CCFFFFFF") else palette.textSecondary)
                includeFontPadding = false
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.END
                ).apply {
                    topMargin = dp(2)
                    rightMargin = dp(4)
                }
            }
            container.addView(sub)
        }

        attachKeyTouchHandler(container, key)
        return container
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachKeyTouchHandler(view: View, key: KeySpec) {
        var longPressTriggered = false
        var downX = 0f
        var lastCursorX = 0f
        var isSwipingCursor = false
        var backspaceRepeatCount = 0
        val cursorStepPx = dp(18).toFloat()

        val repeatBackspaceRunnable = object : Runnable {
            override fun run() {
                performTick(view)
                listener?.onKeyPress(key)
                backspaceRepeatCount++
                // Accelerate continuous delete after 8 characters for wiping mistakes quickly
                val nextDelay = if (backspaceRepeatCount >= 8) 35L else 72L
                handler.postDelayed(this, nextDelay)
            }
        }

        val longPressRunnable = Runnable {
            if (key.action == KeyAction.BACKSPACE) {
                longPressTriggered = true
                backspaceRepeatCount = 0
                handler.post(repeatBackspaceRunnable)
            } else if (!key.longPressOutput.isNullOrEmpty() || key.action == KeyAction.SWITCH_LANG || key.action == KeyAction.TOGGLE_SYMBOLS) {
                longPressTriggered = true
                performTick(view)
                listener?.onKeyLongPress(key)
            }
        }

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    longPressTriggered = false
                    isSwipingCursor = false
                    downX = event.rawX
                    lastCursorX = event.rawX
                    v.background = createKeyDrawable(key, pressed = true)
                    performTick(v)
                    handler.removeCallbacks(longPressRunnable)
                    handler.removeCallbacks(repeatBackspaceRunnable)
                    if (key.action == KeyAction.BACKSPACE || !key.longPressOutput.isNullOrEmpty() || key.action == KeyAction.SWITCH_LANG || key.action == KeyAction.TOGGLE_SYMBOLS) {
                        handler.postDelayed(longPressRunnable, 360L)
                    }
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (key.action == KeyAction.SPACE) {
                        val dxTotal = event.rawX - downX
                        if (!isSwipingCursor && abs(dxTotal) > scaledTouchSlop * 1.4f) {
                            isSwipingCursor = true
                            lastCursorX = event.rawX
                        }
                        if (isSwipingCursor) {
                            val delta = event.rawX - lastCursorX
                            val steps = (delta / cursorStepPx).toInt()
                            if (steps != 0) {
                                lastCursorX += steps * cursorStepPx
                                listener?.onSpaceCursorMove(steps)
                            }
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    v.background = createKeyDrawable(key, pressed = false)
                    handler.removeCallbacks(longPressRunnable)
                    handler.removeCallbacks(repeatBackspaceRunnable)
                    if (!longPressTriggered && !isSwipingCursor) {
                        val width = v.width.coerceAtLeast(1).toFloat()
                        val relX = (event.x / width).coerceIn(0f, 1f)
                        val bias = when {
                            relX < 0.28f -> -1
                            relX > 0.72f -> 1
                            else -> 0
                        }
                        listener?.onKeyPress(key, bias)
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    v.background = createKeyDrawable(key, pressed = false)
                    handler.removeCallbacks(longPressRunnable)
                    handler.removeCallbacks(repeatBackspaceRunnable)
                    true
                }

                else -> false
            }
        }
    }

    private fun performTick(view: View) {
        if (hapticEnabled) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    private fun createKeyDrawable(key: KeySpec, pressed: Boolean): GradientDrawable {
        val fillColor = when {
            key.isAccent -> if (pressed) palette.accentPressed else palette.accentNormal
            key.isFunctional -> if (pressed) palette.funcPressed else palette.funcNormal
            else -> if (pressed) palette.keyPressed else palette.keyNormal
        }
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(7).toFloat()
            setColor(fillColor)
        }
    }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()
}
