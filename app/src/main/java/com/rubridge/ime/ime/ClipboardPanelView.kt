package com.rubridge.ime.ime

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.rubridge.ime.clipboard.ClipboardEntry

interface ClipboardPanelListener {
    fun onClipboardPaste(entry: ClipboardEntry)
    fun onClipboardTranslate(entry: ClipboardEntry)
    fun onClipboardTogglePin(entry: ClipboardEntry)
    fun onClipboardDelete(entry: ClipboardEntry)
    fun onClipboardClearUnpinned()
    fun onClipboardClose()
}

/**
 * Clipboard history panel supporting 1-tap paste, pin-to-top, 1-tap CN<->RU translate,
 * delete, clear unpinned, Light/Dark system theme, and 2-column grid on Find N5 unfolded inner screen.
 */
class ClipboardPanelView(context: Context) : LinearLayout(context) {

    var listener: ClipboardPanelListener? = null
    var hapticEnabled: Boolean = true

    private val density = resources.displayMetrics.density
    private var palette: ImePalette = ImeTheme.Light
    private var isWideScreen: Boolean = false
    private var currentEntries: List<ClipboardEntry> = emptyList()

    private val headerTitle: TextView
    private val clearBtn: TextView
    private val closeBtn: TextView
    private val scrollView: ScrollView
    private val listContainer: LinearLayout

    init {
        orientation = VERTICAL
        setPadding(dp(8), dp(6), dp(8), dp(6))

        // Header bar
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(36)).apply {
                bottomMargin = dp(6)
            }
        }

        headerTitle = TextView(context).apply {
            text = "剪贴板历史"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }

        clearBtn = TextView(context).apply {
            text = "清空未置顶"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(5), dp(10), dp(5))
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(6)
            }
            setOnClickListener {
                tick(this)
                listener?.onClipboardClearUnpinned()
            }
        }

        closeBtn = TextView(context).apply {
            text = "返回键盘"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener {
                tick(this)
                listener?.onClipboardClose()
            }
        }

        header.addView(headerTitle)
        header.addView(clearBtn)
        header.addView(closeBtn)
        addView(header)

        scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(198))
        }
        listContainer = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        scrollView.addView(listContainer)
        addView(scrollView)
    }

    fun render(entries: List<ClipboardEntry>, wide: Boolean, theme: ImePalette) {
        currentEntries = entries
        isWideScreen = wide
        palette = theme

        setBackgroundColor(palette.keyboardBg)
        headerTitle.text = "剪贴板历史（${entries.size}/20）"
        headerTitle.setTextColor(palette.textPrimary)

        clearBtn.setTextColor(palette.chipDangerText)
        clearBtn.background = makeRoundRect(palette.chipDangerBg, 10)
        clearBtn.visibility = if (entries.any { !it.pinned }) View.VISIBLE else View.GONE

        closeBtn.setTextColor(palette.accentText)
        closeBtn.background = makeRoundRect(palette.accentNormal, 10)

        val heightDp = if (wide) 228 else 198
        scrollView.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(heightDp))

        listContainer.removeAllViews()
        if (entries.isEmpty()) {
            val emptyView = TextView(context).apply {
                text = "暂无剪贴板记录\n复制任意中文、俄语或常用短语后会自动保存在这里，支持一键粘贴与置顶。"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(palette.textSecondary)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(36), dp(16), dp(36))
            }
            listContainer.addView(emptyView)
            return
        }

        val cols = if (wide) 2 else 1
        var idx = 0
        while (idx < entries.size) {
            if (cols == 1) {
                listContainer.addView(buildEntryCard(entries[idx++], inGrid = false))
            } else {
                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(6)
                    }
                }
                for (c in 0 until cols) {
                    if (idx < entries.size) {
                        val card = buildEntryCard(entries[idx++], inGrid = true).apply {
                            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                                if (c == 0) rightMargin = dp(3) else leftMargin = dp(3)
                            }
                        }
                        row.addView(card)
                    } else {
                        row.addView(View(context).apply {
                            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                                leftMargin = dp(3)
                            }
                        })
                    }
                }
                listContainer.addView(row)
            }
        }
    }

    private fun buildEntryCard(entry: ClipboardEntry, inGrid: Boolean): View {
        val card = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(6), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(9).toFloat()
                setColor(palette.keyNormal)
                if (entry.pinned) {
                    setStroke(dp(1), palette.accentNormal)
                }
            }
            if (!inGrid) {
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
            }
            setOnClickListener {
                tick(this)
                listener?.onClipboardPaste(entry)
            }
        }

        val textPreview = TextView(context).apply {
            val pinMark = if (entry.pinned) "📌 " else ""
            text = pinMark + entry.text.replace('\n', ' ')
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(palette.textPrimary)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(6)
            }
        }

        val transBtn = makeActionChip("译", palette.chipAccentSoftBg, palette.chipAccentSoftText).apply {
            setOnClickListener {
                tick(this)
                listener?.onClipboardTranslate(entry)
            }
        }

        val pinBtn = makeActionChip(
            label = if (entry.pinned) "取消" else "顶",
            bg = if (entry.pinned) palette.accentNormal else palette.funcNormal,
            fg = if (entry.pinned) palette.accentText else palette.textPrimary
        ).apply {
            setOnClickListener {
                tick(this)
                listener?.onClipboardTogglePin(entry)
            }
        }

        val delBtn = makeActionChip("✕", palette.funcNormal, palette.textSecondary).apply {
            setOnClickListener {
                tick(this)
                listener?.onClipboardDelete(entry)
            }
        }

        card.addView(textPreview)
        card.addView(transBtn)
        card.addView(pinBtn)
        card.addView(delBtn)
        return card
    }

    private fun makeActionChip(label: String, bg: Int, fg: Int): TextView = TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(fg)
        gravity = Gravity.CENTER
        setPadding(dp(7), dp(5), dp(7), dp(5))
        background = makeRoundRect(bg, 7)
        layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(4)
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
