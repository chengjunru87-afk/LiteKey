package com.rubridge.ime.ime

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.provider.Telephony
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.rubridge.ime.clipboard.ClipboardEntry
import com.rubridge.ime.clipboard.ClipboardHistoryStore
import com.rubridge.ime.otp.ActiveOtp
import com.rubridge.ime.otp.OtpExtractor
import com.rubridge.ime.otp.OtpRepository
import com.rubridge.ime.pinyin.PinyinCandidate
import com.rubridge.ime.pinyin.PinyinEngine
import com.rubridge.ime.prefs.ImePrefs
import com.rubridge.ime.prefs.KeyboardLanguage
import com.rubridge.ime.prefs.ListenerGender
import com.rubridge.ime.prefs.TranslationTone
import com.rubridge.ime.translate.ContextTurn
import com.rubridge.ime.translate.LanguageDetector
import com.rubridge.ime.translate.TranslationDirection
import com.rubridge.ime.translate.TranslationEngine
import com.rubridge.ime.translate.TranslationException
import com.rubridge.ime.ui.SettingsActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * RuBridge IME Service — tailored for OPPO Find N5 (folded cover screen & unfolded large screen).
 * Combines CN (offline Pinyin) / EN / RU keyboards with low-latency LLM CN->RU & RU->CN translation.
 */
class RuBridgeImeService : InputMethodService(), KeyboardListener, SymbolPanelListener, ClipboardPanelListener, NumberPadListener {

    private lateinit var prefs: ImePrefs
    private val pinyinEngine = PinyinEngine()
    private val translationEngine = TranslationEngine()
    private val clipboardStore = ClipboardHistoryStore(maxEntries = 20)
    private var currentPalette: ImePalette = ImeTheme.Light
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var clipboardManager: ClipboardManager? = null
    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        checkClipboardForRussianPeek()
    }

    // Core IME state
    private var currentLanguage: KeyboardLanguage = KeyboardLanguage.CN
    private var currentPage: KeyboardPage = KeyboardPage.LETTERS
    private var shiftState: ShiftState = ShiftState.OFF
    private var lastShiftTapTime: Long = 0L
    private var isPasswordField: Boolean = false
    private var currentEnterLabel: String = "换行"
    private var currentImeAction: Int = EditorInfo.IME_ACTION_NONE

    // Pinyin composing, touch-bias tracking, AI pinyin assist, candidate grid & next-word state
    private val composingPinyin = StringBuilder()
    private val composingBiases = ArrayList<Int>()
    private var currentCandidates: List<PinyinCandidate> = emptyList()
    private var aiPinyinJob: Job? = null
    private var candidateGridExpanded: Boolean = false
    private var currentNextPredictions: List<String> = emptyList()
    private var lastCommittedChineseTail: String = ""
    private var symbolPanelOpen: Boolean = false
    private var numberPadOpen: Boolean = false
    private var clipboardPanelOpen: Boolean = false

    // Translation Box state
    private var translateBoxOpen: Boolean = false
    private val boxChineseBuffer = StringBuilder()
    private var boxRussianPreview: String = ""
    private var boxTranslateJob: Job? = null

    // One-tap replace + Undo state
    private var replaceTranslateJob: Job? = null
    private var lastReplacedOriginal: String? = null
    private var lastReplacedRussianLen: Int = 0

    // Clipboard RU -> ZH quick peek state
    private var lastPeekedRussian: String = ""
    private var currentPeekRussian: String = ""
    private var currentPeekChinese: String = ""
    private var peekExpanded: Boolean = false
    private var peekJob: Job? = null

    // Conversation context sliding window (last 4 turns, auto-expires after 20 min idle)
    private val recentContext = ArrayDeque<ContextTurn>()
    private var lastContextTimestampMs: Long = 0L

    // Status message timer
    private var statusClearJob: Job? = null

    // UI references
    private lateinit var rootContainer: LinearLayout
    private lateinit var statusBarView: TextView
    private lateinit var otpBannerContainer: LinearLayout
    private lateinit var otpBannerTextView: TextView
    private lateinit var otpFillBtn: TextView
    private lateinit var otpCloseBtn: TextView
    private lateinit var peekContainer: LinearLayout
    private lateinit var peekTextView: TextView
    private lateinit var peekOrigView: TextView
    private lateinit var peekCopyBtn: TextView

    private lateinit var translateBoxContainer: LinearLayout
    private lateinit var boxDividerView: View
    private lateinit var boxSourceTextView: TextView
    private lateinit var boxTargetTextView: TextView
    private lateinit var boxMetaTextView: TextView
    private lateinit var boxClearBtn: TextView
    private lateinit var boxCloseBtn: TextView
    private lateinit var boxRetranslateBtn: TextView
    private lateinit var boxCommitBtn: TextView

    private lateinit var toolbarRow: LinearLayout
    private lateinit var btnTranslateBox: TextView
    private lateinit var btnQuickReplace: TextView
    private lateinit var btnTone: TextView
    private lateinit var btnClipboard: TextView
    private lateinit var btnContextClear: TextView
    private lateinit var btnUndo: TextView
    private lateinit var btnSplitToggle: TextView
    private lateinit var btnSettings: TextView
    private lateinit var btnHideKeyboard: TextView

    private lateinit var candidateContainer: LinearLayout
    private lateinit var pinyinStripView: TextView
    private lateinit var btnDirectPinyinRu: TextView
    private lateinit var btnClearPinyin: TextView
    private lateinit var candidateListLayout: LinearLayout
    private lateinit var candidateScroll: HorizontalScrollView
    private lateinit var btnExpandCandidates: TextView
    private lateinit var candidateGridScroll: ScrollView
    private lateinit var candidateGridLayout: LinearLayout

    private lateinit var predictionBar: LinearLayout
    private lateinit var predictionBadge: TextView
    private lateinit var predictionListLayout: LinearLayout
    private lateinit var predictionQuickTransBtn: TextView
    private lateinit var predictionCloseBtn: TextView

    private lateinit var keyboardView: KeyboardView
    private lateinit var numberPadView: NumberPadView
    private lateinit var symbolPanelView: SymbolPanelView
    private lateinit var clipboardPanelView: ClipboardPanelView

    private val density: Float
        get() = resources.displayMetrics.density

    override fun onCreate() {
        super.onCreate()
        prefs = ImePrefs(this)
        currentLanguage = prefs.language
        currentPalette = ImeTheme.resolve(this, prefs.themeMode)
        clipboardStore.loadFromJson(prefs.clipboardHistoryJson)

        // Load offline Chinese Pinyin dictionary + next-word association table off the main thread
        serviceScope.launch(Dispatchers.IO) {
            try {
                val userBoost = prefs.getUserWordBoostMap()
                assets.open("pinyin_chars.tsv").use { charsStream ->
                    assets.open("pinyin_words.tsv").use { wordsStream ->
                        val nextStream = runCatching { assets.open("pinyin_next.tsv") }.getOrNull()
                        nextStream.use { ns ->
                            pinyinEngine.load(charsStream, wordsStream, ns, userBoost)
                        }
                    }
                }
                withContext(Dispatchers.Main) {
                    if (composingPinyin.isNotEmpty()) {
                        refreshPinyinCandidates()
                    }
                }
            } catch (_: Exception) {
                // Keep service usable even if assets fail
            }
        }

        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboardManager?.addPrimaryClipChangedListener(clipboardListener)

        OtpRepository.onOtpUpdated = {
            serviceScope.launch(Dispatchers.Main) {
                refreshOtpBanner()
            }
        }
    }

    override fun onDestroy() {
        OtpRepository.onOtpUpdated = null
        clipboardManager?.removePrimaryClipChangedListener(clipboardListener)
        if (pinyinEngine.isReady) {
            prefs.saveUserWordBoostMap(pinyinEngine.exportUserBoost())
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#E7ECF3"))
        }

        // Apply bottom navigation-bar / gesture-bar inset for OPPO ColorOS 15 (Android 15)
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { v, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            v.setPadding(0, 0, 0, navBottom)
            insets
        }

        // 1. Inline Status Banner (hidden unless active)
        statusBarView = TextView(this).apply {
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#1E46A0"))
            setBackgroundColor(Color.parseColor("#DDE9FF"))
            setPadding(dp(12), dp(5), dp(12), dp(5))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        rootContainer.addView(statusBarView)

        // 1b. Verification Code (OTP) Auto-Fill Banner (RAM-only, 5-min TTL)
        otpBannerContainer = buildOtpBannerView()
        rootContainer.addView(otpBannerContainer)

        // 2. Clipboard Russian -> Chinese Quick Peek Banner
        peekContainer = buildClipboardPeekView()
        rootContainer.addView(peekContainer)

        // 3. Dedicated CN -> RU Translation Box Workspace
        translateBoxContainer = buildTranslateBoxView()
        rootContainer.addView(translateBoxContainer)

        // 4. Action Toolbar (shown when not composing pinyin)
        toolbarRow = buildToolbarView()
        rootContainer.addView(toolbarRow)

        // 5. Pinyin Composing + Candidate Bar (shown when composing pinyin)
        candidateContainer = buildCandidateBarView()
        rootContainer.addView(candidateContainer)

        // 5b. Next-Word Association Bar (shown right after committing a Chinese word)
        predictionBar = buildPredictionBarView()
        rootContainer.addView(predictionBar)

        // 5c. Expanded Candidate Grid Overlay (replaces keyboard area when user taps ∨)
        candidateGridScroll = buildCandidateGridView()
        rootContainer.addView(candidateGridScroll)

        // 6. Main Trilingual Foldable Keyboard
        keyboardView = KeyboardView(this).apply {
            listener = this@RuBridgeImeService
            hapticEnabled = prefs.hapticEnabled
        }
        rootContainer.addView(keyboardView)

        // 6b. 9-Grid Numeric Keypad (opened via 123 or automatically for number/phone fields)
        numberPadView = NumberPadView(this).apply {
            visibility = View.GONE
            listener = this@RuBridgeImeService
            hapticEnabled = prefs.hapticEnabled
        }
        rootContainer.addView(numberPadView)

        // 7. Categorized Symbol & Emoji Panel (shown when user taps 123 / long-presses 123 for Emoji)
        symbolPanelView = SymbolPanelView(this).apply {
            visibility = View.GONE
            listener = this@RuBridgeImeService
            hapticEnabled = prefs.hapticEnabled
        }
        rootContainer.addView(symbolPanelView)

        // 8. Clipboard History Panel (1-tap paste, pin, 1-tap translate, 2-col on Find N5 inner screen)
        clipboardPanelView = ClipboardPanelView(this).apply {
            visibility = View.GONE
            listener = this@RuBridgeImeService
            hapticEnabled = prefs.hapticEnabled
        }
        rootContainer.addView(clipboardPanelView)

        applyThemeToChrome()
        updateToolbarState()
        renderKeyboard()
        return rootContainer
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (!::keyboardView.isInitialized) return

        keyboardView.hapticEnabled = prefs.hapticEnabled
        numberPadView.hapticEnabled = prefs.hapticEnabled
        symbolPanelView.hapticEnabled = prefs.hapticEnabled
        clipboardPanelView.hapticEnabled = prefs.hapticEnabled
        currentPalette = ImeTheme.resolve(this, prefs.themeMode)
        clearComposingOnly()
        clearNextPredictions()
        closeSymbolPanel()
        closeNumberPad()
        closeClipboardPanel()
        lastReplacedOriginal = null
        lastReplacedRussianLen = 0
        currentPage = KeyboardPage.LETTERS

        val inputType = info?.inputType ?: 0
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val isNumericField = inputClass == InputType.TYPE_CLASS_NUMBER || inputClass == InputType.TYPE_CLASS_PHONE
        isPasswordField = variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD

        if (isPasswordField && currentLanguage == KeyboardLanguage.CN) {
            currentLanguage = KeyboardLanguage.EN
        } else {
            currentLanguage = prefs.language
        }

        val imeOptions = info?.imeOptions ?: EditorInfo.IME_ACTION_NONE
        currentImeAction = imeOptions and EditorInfo.IME_MASK_ACTION
        currentEnterLabel = when {
            translateBoxOpen -> "上屏"
            currentImeAction == EditorInfo.IME_ACTION_SEND -> "发送"
            currentImeAction == EditorInfo.IME_ACTION_SEARCH -> "搜索"
            currentImeAction == EditorInfo.IME_ACTION_DONE -> "完成"
            currentImeAction == EditorInfo.IME_ACTION_GO -> "前往"
            currentImeAction == EditorInfo.IME_ACTION_NEXT -> "下一项"
            else -> "换行"
        }

        applyThemeToChrome()
        updateToolbarState()
        renderKeyboard()
        if (isNumericField && !translateBoxOpen) {
            openNumberPad()
        }
        checkClipboardForRussianPeek()
        refreshOtpBanner()
        scanRecentSmsForOtp()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        clearComposingOnly()
        if (pinyinEngine.isReady) {
            prefs.saveUserWordBoostMap(pinyinEngine.exportUserBoost())
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Hot-adapt when OPPO Find N5 is folded/unfolded OR switches between Light/Dark mode!
        if (::keyboardView.isInitialized) {
            currentPalette = ImeTheme.resolve(this, prefs.themeMode)
            applyThemeToChrome()
            updateToolbarState()
            renderKeyboard()
            if (symbolPanelOpen) {
                symbolPanelView.configure(isWideScreen(), theme = currentPalette)
            }
            if (numberPadOpen) {
                renderNumberPad()
            }
            if (clipboardPanelOpen) {
                clipboardPanelView.render(clipboardStore.getAll(), isWideScreen(), currentPalette)
            }
            if (candidateGridExpanded) {
                renderCandidateGrid()
            }
        }
    }

    private fun applyThemeToChrome() {
        val p = currentPalette
        rootContainer.setBackgroundColor(p.keyboardBg)

        // Match Android system navigation bar to keyboard background so dark mode has zero white stripe
        window?.window?.let { win ->
            @Suppress("DEPRECATION")
            win.navigationBarColor = p.keyboardBg
            WindowInsetsControllerCompat(win, win.decorView).isAppearanceLightNavigationBars = !p.isDark
        }

        statusBarView.setBackgroundColor(p.statusBg)
        statusBarView.setTextColor(p.statusText)

        otpBannerContainer.setBackgroundColor(p.toneCasualBg)
        otpBannerTextView.setTextColor(p.toneCasualText)
        stylePill(otpFillBtn, p.accentNormal, p.accentText)
        otpCloseBtn.setTextColor(p.textSecondary)

        peekContainer.setBackgroundColor(p.peekBg)
        peekTextView.setTextColor(p.peekText)
        peekOrigView.setTextColor(p.peekOrigText)
        stylePill(peekCopyBtn, p.accentNormal, p.accentText)

        translateBoxContainer.setBackgroundColor(p.boxBg)
        boxDividerView.setBackgroundColor(p.divider)
        boxSourceTextView.setTextColor(p.textPrimary)
        boxSourceTextView.setHintTextColor(p.textSecondary)
        boxMetaTextView.setTextColor(p.textSecondary)
        if (boxRussianPreview.isNotEmpty()) {
            boxTargetTextView.setTextColor(p.accentNormal)
        } else {
            boxTargetTextView.setTextColor(p.textSecondary)
        }
        stylePill(boxClearBtn, p.funcNormal, p.textPrimary)
        stylePill(boxCloseBtn, p.funcNormal, p.textPrimary)
        stylePill(boxRetranslateBtn, p.chipAccentSoftBg, p.chipAccentSoftText)
        stylePill(boxCommitBtn, p.accentNormal, p.accentText)

        toolbarRow.setBackgroundColor(p.toolbarBg)
        btnSettings.setTextColor(p.textSecondary)
        btnHideKeyboard.setTextColor(p.textSecondary)

        candidateContainer.setBackgroundColor(p.candidateBg)
        pinyinStripView.setTextColor(p.accentNormal)
        stylePill(btnDirectPinyinRu, p.accentNormal, p.accentText)
        btnClearPinyin.setTextColor(p.textSecondary)
        btnExpandCandidates.setTextColor(p.textPrimary)
        candidateGridScroll.setBackgroundColor(p.keyboardBg)

        predictionBar.setBackgroundColor(p.candidateBg)
        predictionBadge.setTextColor(p.chipAccentSoftText)
        predictionBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(8).toFloat()
            setColor(p.chipAccentSoftBg)
        }
        stylePill(predictionQuickTransBtn, p.accentNormal, p.accentText)
        predictionCloseBtn.setTextColor(p.textSecondary)
    }

    private fun isWideScreen(): Boolean = resources.configuration.screenWidthDp >= 580

    private fun isSplitActive(): Boolean = isWideScreen() && prefs.unfoldedSplitMode

    private fun renderKeyboard() {
        val wide = isWideScreen()
        val split = isSplitActive()
        val showNumRow = wide && prefs.showNumberRowOnWide && currentPage == KeyboardPage.LETTERS
        val enterLbl = if (translateBoxOpen) "上屏" else currentEnterLabel

        val rows = KeyboardLayouts.buildRows(
            language = currentLanguage,
            page = currentPage,
            shiftState = shiftState,
            showNumberRow = showNumRow,
            isSplitMode = split,
            enterLabel = enterLbl
        )
        keyboardView.render(
            rows = rows,
            isWideScreen = wide,
            isSplitMode = split,
            heightLevel = prefs.keyboardHeightLevel,
            theme = currentPalette
        )
    }

    // ==================== UI Builders ====================

    private fun buildOtpBannerView(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(6), dp(8), dp(6))
        }

        otpBannerTextView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { fillActiveOtp() }
        }

        otpFillBtn = makePillButton("一键填入", "#1E5EFF", "#FFFFFF").apply {
            setOnClickListener { fillActiveOtp() }
        }

        otpCloseBtn = TextView(this).apply {
            text = "✕"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(10), dp(2), dp(4), dp(2))
            setOnClickListener {
                OtpRepository.getActive()?.let { OtpRepository.consumeOrDismiss(it.code) }
                refreshOtpBanner()
            }
        }

        bar.addView(otpBannerTextView)
        bar.addView(otpFillBtn)
        bar.addView(otpCloseBtn)
        return bar
    }

    private fun refreshOtpBanner() {
        if (!::otpBannerContainer.isInitialized) return
        if (!prefs.otpAutoDetectEnabled) {
            otpBannerContainer.visibility = View.GONE
            return
        }
        val active: ActiveOtp? = OtpRepository.getActive()
        if (active == null) {
            otpBannerContainer.visibility = View.GONE
        } else {
            otpBannerTextView.text = "🔑 ${active.sourceLabel}验证码：${active.code}"
            otpBannerContainer.visibility = View.VISIBLE
        }
    }

    private fun fillActiveOtp() {
        val active = OtpRepository.getActive() ?: return
        clearComposingOnly()
        currentInputConnection?.commitText(active.code, 1)
        OtpRepository.consumeOrDismiss(active.code)
        refreshOtpBanner()
        showStatus("已填入验证码 ${active.code}")
    }

    private fun scanRecentSmsForOtp() {
        if (!prefs.otpAutoDetectEnabled) return
        val hasPerm = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasPerm) return

        serviceScope.launch(Dispatchers.IO) {
            try {
                val cutoff = System.currentTimeMillis() - 3 * 60 * 1000L
                val cursor = contentResolver.query(
                    Telephony.Sms.Inbox.CONTENT_URI,
                    arrayOf(Telephony.Sms.BODY, Telephony.Sms.DATE),
                    "${Telephony.Sms.DATE} >= ?",
                    arrayOf(cutoff.toString()),
                    "${Telephony.Sms.DATE} DESC"
                )
                cursor?.use { c ->
                    val bodyIdx = c.getColumnIndex(Telephony.Sms.BODY)
                    var checked = 0
                    while (c.moveToNext() && checked < 3) {
                        checked++
                        if (bodyIdx < 0) continue
                        val body = c.getString(bodyIdx)
                        val code = OtpExtractor.extractFromMessage(body)
                        if (code != null) {
                            OtpRepository.offer(code, "短信")
                            break
                        }
                    }
                }
            } catch (_: Exception) {
                // Gracefully ignore OEM-restricted SMS content queries
            }
        }
    }

    private fun buildClipboardPeekView(): LinearLayout {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#EAF4FF"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }

        val topLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        peekTextView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#11346E"))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                peekExpanded = !peekExpanded
                peekOrigView.visibility = if (peekExpanded) View.VISIBLE else View.GONE
                maxLines = if (peekExpanded) 8 else 2
            }
        }

        peekCopyBtn = makePillButton("复制", "#1E5EFF", "#FFFFFF").apply {
            visibility = View.GONE
            setOnClickListener {
                if (currentPeekChinese.isNotEmpty()) {
                    clipboardManager?.setPrimaryClip(ClipData.newPlainText("LiteKey", currentPeekChinese))
                    showStatus("已复制中文译文")
                }
            }
        }

        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(Color.parseColor("#5B6B82"))
            setPadding(dp(10), dp(2), dp(4), dp(2))
            setOnClickListener {
                peekContainer.visibility = View.GONE
                peekExpanded = false
            }
        }

        topLine.addView(peekTextView)
        topLine.addView(peekCopyBtn)
        topLine.addView(closeBtn)

        peekOrigView = TextView(this).apply {
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.parseColor("#5A6C86"))
            setPadding(0, dp(4), 0, 0)
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
        }

        container.addView(topLine)
        container.addView(peekOrigView)
        return container
    }

    private fun buildTranslateBoxView(): LinearLayout {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#F7FAFF"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }

        // Row 1: Chinese input buffer + Clear + Close
        val srcRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        boxSourceTextView = TextView(this).apply {
            hint = "在这里打中文，实时翻译成地道俄语..."
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.parseColor("#111827"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.START
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        boxClearBtn = makePillButton("清空", "#E2E8F0", "#334155").apply {
            setOnClickListener {
                boxChineseBuffer.clear()
                composingPinyin.clear()
                boxRussianPreview = ""
                boxTranslateJob?.cancel()
                updateTranslateBoxUi()
                updateCandidateBarVisibility()
            }
        }

        boxCloseBtn = makePillButton("收起", "#E2E8F0", "#334155").apply {
            setOnClickListener { toggleTranslateBox(false) }
        }

        srcRow.addView(boxSourceTextView)
        srcRow.addView(boxClearBtn)
        srcRow.addView(boxCloseBtn)

        // Divider
        boxDividerView = View(this).apply {
            setBackgroundColor(Color.parseColor("#DCE5F2"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(5)
                bottomMargin = dp(5)
            }
        }

        // Row 2: Russian preview + Retranslate + Commit button
        val dstRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val previewCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        boxTargetTextView = TextView(this).apply {
            text = "俄语译文将显示在这里"
            setTextColor(Color.parseColor("#1E5EFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }

        boxMetaTextView = TextView(this).apply {
            text = "语气：${prefs.tone.fullLabel}"
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }

        previewCol.addView(boxTargetTextView)
        previewCol.addView(boxMetaTextView)

        boxRetranslateBtn = makePillButton("译", "#E0ECFF", "#1E5EFF").apply {
            setOnClickListener { triggerBoxTranslation(immediate = true, bypassCache = true) }
        }

        boxCommitBtn = makePillButton("上屏 ↵", "#1E5EFF", "#FFFFFF").apply {
            setOnClickListener { commitTranslationBoxResult() }
        }

        dstRow.addView(previewCol)
        dstRow.addView(boxRetranslateBtn)
        dstRow.addView(boxCommitBtn)

        wrapper.addView(srcRow)
        wrapper.addView(boxDividerView)
        wrapper.addView(dstRow)
        return wrapper
    }

    private fun buildToolbarView(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#EEF2F8"))
            setPadding(dp(6), dp(5), dp(6), dp(5))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42))
        }

        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }

        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        btnTranslateBox = makeToolbarChip("译框").apply {
            setOnClickListener { toggleTranslateBox(!translateBoxOpen) }
        }

        btnQuickReplace = makeToolbarChip("中→俄").apply {
            setOnClickListener { triggerInPlaceReplace() }
        }

        btnTone = makeToolbarChip(prefs.tone.shortLabel).apply {
            setOnClickListener {
                prefs.tone = prefs.tone.next()
                updateToolbarState()
                showStatus("语气已切换：${prefs.tone.fullLabel}（长按可切对方性别）")
                if (translateBoxOpen && boxChineseBuffer.isNotEmpty()) {
                    triggerBoxTranslation(immediate = true)
                }
            }
            setOnLongClickListener {
                prefs.listenerGender = prefs.listenerGender.next()
                updateToolbarState()
                showStatus("俄语对方性别已切为：${prefs.listenerGender.label}")
                if (translateBoxOpen && boxChineseBuffer.isNotEmpty()) {
                    triggerBoxTranslation(immediate = true)
                }
                true
            }
        }

        btnClipboard = makeToolbarChip("剪贴").apply {
            setOnClickListener {
                if (clipboardPanelOpen) {
                    closeClipboardPanel()
                } else {
                    openClipboardPanel()
                }
            }
        }

        btnUndo = makeToolbarChip("撤销").apply {
            visibility = View.GONE
            setOnClickListener { undoLastReplacement() }
        }

        btnContextClear = makeToolbarChip("忆").apply {
            visibility = View.GONE
            setOnClickListener {
                recentContext.clear()
                updateToolbarState()
                showStatus("已清空对话上下文（适合切换聊天对象）")
            }
        }

        btnSplitToggle = makeToolbarChip("分体").apply {
            setOnClickListener {
                prefs.unfoldedSplitMode = !prefs.unfoldedSplitMode
                updateToolbarState()
                renderKeyboard()
            }
        }

        inner.addView(btnTranslateBox)
        inner.addView(btnQuickReplace)
        inner.addView(btnTone)
        inner.addView(btnClipboard)
        inner.addView(btnContextClear)
        inner.addView(btnUndo)
        inner.addView(btnSplitToggle)
        scroll.addView(inner)

        btnSettings = TextView(this).apply {
            text = "⚙"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
            setTextColor(Color.parseColor("#3B475C"))
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(6), dp(4))
            setOnClickListener { openSettings() }
        }

        btnHideKeyboard = TextView(this).apply {
            text = "⌄"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#3B475C"))
            gravity = Gravity.CENTER
            setPadding(dp(7), dp(0), dp(8), dp(4))
            setOnClickListener {
                clearComposingOnly()
                clearNextPredictions()
                closeSymbolPanel()
                closeNumberPad()
                closeClipboardPanel()
                requestHideSelf(0)
            }
        }

        bar.addView(scroll)
        bar.addView(btnSettings)
        bar.addView(btnHideKeyboard)
        return bar
    }

    private fun buildCandidateBarView(): LinearLayout {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#F5F8FC"))
        }

        val topStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(2), dp(8), 0)
        }

        pinyinStripView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#1E5EFF"))
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        btnDirectPinyinRu = makePillButton("译俄", "#1E5EFF", "#FFFFFF").apply {
            setOnClickListener { triggerDirectPinyinToRussian() }
        }

        btnClearPinyin = TextView(this).apply {
            text = "✕"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#64748B"))
            setPadding(dp(8), dp(1), dp(4), dp(1))
            setOnClickListener {
                clearComposingOnly()
                updateTranslateBoxUi()
            }
        }

        topStrip.addView(pinyinStripView)
        topStrip.addView(btnDirectPinyinRu)
        topStrip.addView(btnClearPinyin)

        val candRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36))
        }

        candidateScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }

        candidateListLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), dp(2))
        }
        candidateScroll.addView(candidateListLayout)

        btnExpandCandidates = TextView(this).apply {
            text = "∨"
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#334155"))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(2), dp(12), dp(2))
            setOnClickListener { toggleCandidateGrid(!candidateGridExpanded) }
        }

        candRow.addView(candidateScroll)
        candRow.addView(btnExpandCandidates)

        container.addView(topStrip)
        container.addView(candRow)
        return container
    }

    private fun buildPredictionBarView(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#F1F5FB"))
            setPadding(dp(8), dp(4), dp(6), dp(4))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40))
        }

        predictionBadge = TextView(this).apply {
            text = "联想"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#1E5EFF"))
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#DCE8FF"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(6) }
        }

        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }

        predictionListLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        scroll.addView(predictionListLayout)

        predictionQuickTransBtn = makePillButton("中→俄", "#1E5EFF", "#FFFFFF").apply {
            setOnClickListener {
                clearNextPredictions()
                triggerInPlaceReplace()
            }
        }

        predictionCloseBtn = TextView(this).apply {
            text = "✕"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Color.parseColor("#64748B"))
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener { clearNextPredictions() }
        }

        bar.addView(predictionBadge)
        bar.addView(scroll)
        bar.addView(predictionQuickTransBtn)
        bar.addView(predictionCloseBtn)
        return bar
    }

    private fun buildCandidateGridView(): ScrollView {
        val scroll = ScrollView(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#EEF2F8"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220))
        }
        candidateGridLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        scroll.addView(candidateGridLayout)
        return scroll
    }

    private fun updateToolbarState() {
        if (!::btnTranslateBox.isInitialized) return
        val p = currentPalette

        btnTranslateBox.visibility = if (prefs.showTranslateBoxChip || translateBoxOpen) View.VISIBLE else View.GONE
        styleChipColor(
            btnTranslateBox,
            bgColor = if (translateBoxOpen) p.accentNormal else p.chipNeutralBg,
            textColor = if (translateBoxOpen) p.accentText else p.chipNeutralText
        )
        styleChipColor(btnQuickReplace, bgColor = p.chipAccentSoftBg, textColor = p.chipAccentSoftText)

        val (toneBg, toneFg) = when (prefs.tone) {
            TranslationTone.CASUAL -> p.toneCasualBg to p.toneCasualText
            TranslationTone.POLITE -> p.tonePoliteBg to p.tonePoliteText
            TranslationTone.BUSINESS -> p.toneBusinessBg to p.toneBusinessText
        }
        val genderSuffix = when (prefs.listenerGender) {
            ListenerGender.MALE -> "·男"
            ListenerGender.FEMALE -> "·女"
            ListenerGender.AUTO -> ""
        }
        btnTone.text = prefs.tone.shortLabel + genderSuffix
        styleChipColor(btnTone, bgColor = toneBg, textColor = toneFg)

        styleChipColor(
            btnClipboard,
            bgColor = if (clipboardPanelOpen) p.accentNormal else p.chipNeutralBg,
            textColor = if (clipboardPanelOpen) p.accentText else p.chipNeutralText
        )

        btnUndo.visibility = if (lastReplacedOriginal != null) View.VISIBLE else View.GONE
        styleChipColor(btnUndo, bgColor = p.chipDangerBg, textColor = p.chipDangerText)

        pruneStaleContext()
        if (prefs.contextMemoryEnabled && recentContext.isNotEmpty()) {
            btnContextClear.visibility = View.VISIBLE
            btnContextClear.text = "忆${recentContext.size}×"
            styleChipColor(btnContextClear, bgColor = p.chipInfoBg, textColor = p.chipInfoText)
        } else {
            btnContextClear.visibility = View.GONE
        }

        // Split toggle ONLY visible on unfolded OPPO Find N5 inner screen!
        if (isWideScreen()) {
            btnSplitToggle.visibility = View.VISIBLE
            btnSplitToggle.text = if (prefs.unfoldedSplitMode) "一体" else "分体"
            styleChipColor(
                btnSplitToggle,
                bgColor = if (prefs.unfoldedSplitMode) p.accentNormal else p.chipNeutralBg,
                textColor = if (prefs.unfoldedSplitMode) p.accentText else p.chipNeutralText
            )
        } else {
            btnSplitToggle.visibility = View.GONE
        }

        if (::boxMetaTextView.isInitialized) {
            boxMetaTextView.text = "语气：${prefs.tone.fullLabel}"
        }
    }

    // ==================== KeyboardListener ====================

    override fun onKeyPress(key: KeySpec, touchBias: Int) {
        when (key.action) {
            KeyAction.CHAR -> handleCharInput(key.output, touchBias)
            KeyAction.SHIFT -> handleShiftTap()
            KeyAction.BACKSPACE -> handleBackspace()
            KeyAction.SPACE -> handleSpace()
            KeyAction.ENTER -> handleEnter()
            KeyAction.SWITCH_LANG -> cycleLanguage()
            KeyAction.TOGGLE_SYMBOLS -> {
                commitPendingComposingRaw()
                clearNextPredictions()
                if (numberPadOpen) {
                    closeNumberPad()
                } else {
                    openNumberPad()
                }
            }
            KeyAction.TOGGLE_SYMBOLS_PAGE -> {
                currentPage = if (currentPage == KeyboardPage.SYMBOLS_1) KeyboardPage.SYMBOLS_2 else KeyboardPage.SYMBOLS_1
                renderKeyboard()
            }
        }
    }

    override fun onKeyLongPress(key: KeySpec) {
        when {
            key.action == KeyAction.SWITCH_LANG -> {
                // Long press language key opens system IME picker (handy to switch back anytime!)
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showInputMethodPicker()
            }
            key.action == KeyAction.TOGGLE_SYMBOLS -> {
                commitPendingComposingRaw()
                clearNextPredictions()
                openSymbolPanel(SymbolCategory.EMOJI)
            }
            !key.longPressOutput.isNullOrEmpty() -> {
                if (composingPinyin.isNotEmpty()) {
                    pickTopCandidateOrRaw()
                }
                emitCommittedText(key.longPressOutput)
            }
        }
    }

    // ==================== SymbolPanelListener ====================

    override fun onSymbolSelected(symbol: String) {
        emitCommittedText(symbol)
    }

    override fun onSymbolBackspace() {
        handleBackspace()
    }

    override fun onSymbolOpenNumberPad() {
        openNumberPad()
    }

    override fun onSymbolClose() {
        closeSymbolPanel()
    }

    private fun openSymbolPanel(category: SymbolCategory) {
        toggleCandidateGrid(false)
        closeClipboardPanel()
        closeNumberPad(restoreKeyboard = false)
        symbolPanelOpen = true
        symbolPanelView.configure(isWideScreen(), category, currentPalette)
        keyboardView.visibility = View.GONE
        symbolPanelView.visibility = View.VISIBLE
    }

    private fun closeSymbolPanel(restoreKeyboard: Boolean = true) {
        if (!::symbolPanelView.isInitialized) return
        symbolPanelOpen = false
        symbolPanelView.visibility = View.GONE
        if (restoreKeyboard && !candidateGridExpanded && !clipboardPanelOpen && !numberPadOpen) {
            keyboardView.visibility = View.VISIBLE
        }
    }

    // ==================== NumberPadListener ====================

    override fun onNumberPadText(text: String) {
        emitCommittedText(text)
    }

    override fun onNumberPadBackspace() {
        handleBackspace()
    }

    override fun onNumberPadEnter() {
        handleEnter()
    }

    override fun onNumberPadOpenSymbols() {
        openSymbolPanel(SymbolCategory.COMMON)
    }

    override fun onNumberPadClose() {
        closeNumberPad()
    }

    private fun openNumberPad() {
        toggleCandidateGrid(false)
        closeClipboardPanel(restoreKeyboard = false)
        closeSymbolPanel(restoreKeyboard = false)
        numberPadOpen = true
        renderNumberPad()
        keyboardView.visibility = View.GONE
        numberPadView.visibility = View.VISIBLE
    }

    private fun renderNumberPad() {
        if (!::numberPadView.isInitialized) return
        val enterLbl = if (translateBoxOpen) "上屏" else currentEnterLabel
        numberPadView.render(
            isWideScreen = isWideScreen(),
            heightLevel = prefs.keyboardHeightLevel,
            enterLabel = enterLbl,
            theme = currentPalette
        )
    }

    private fun closeNumberPad(restoreKeyboard: Boolean = true) {
        if (!::numberPadView.isInitialized) return
        numberPadOpen = false
        numberPadView.visibility = View.GONE
        if (restoreKeyboard && !candidateGridExpanded && !clipboardPanelOpen && !symbolPanelOpen) {
            keyboardView.visibility = View.VISIBLE
        }
    }

    // ==================== ClipboardPanelListener ====================

    private fun openClipboardPanel() {
        clearComposingOnly()
        clearNextPredictions()
        closeSymbolPanel(restoreKeyboard = false)
        closeNumberPad(restoreKeyboard = false)
        captureCurrentSystemClipboard()
        clipboardPanelOpen = true
        clipboardPanelView.render(clipboardStore.getAll(), isWideScreen(), currentPalette)
        keyboardView.visibility = View.GONE
        clipboardPanelView.visibility = View.VISIBLE
        updateToolbarState()
    }

    private fun closeClipboardPanel(restoreKeyboard: Boolean = true) {
        if (!::clipboardPanelView.isInitialized) return
        clipboardPanelOpen = false
        clipboardPanelView.visibility = View.GONE
        if (restoreKeyboard && !candidateGridExpanded && !symbolPanelOpen && !numberPadOpen) {
            keyboardView.visibility = View.VISIBLE
        }
        updateToolbarState()
    }

    override fun onClipboardPaste(entry: ClipboardEntry) {
        emitCommittedText(entry.text)
        closeClipboardPanel()
        showStatus("已粘贴")
    }

    override fun onClipboardTranslate(entry: ClipboardEntry) {
        val text = entry.text.trim()
        if (text.isEmpty()) return
        closeClipboardPanel()
        if (LanguageDetector.isLikelyRussianForPeek(text)) {
            // Russian clip -> translate to Chinese and show in peek banner
            translateRussianIntoPeekBanner(text)
        } else {
            // Chinese/other clip -> translate to Russian and commit directly!
            replaceTranslateJob?.cancel()
            replaceTranslateJob = serviceScope.launch {
                showStatus("正在将剪贴板内容译为俄语...", autoHideMs = 0L)
                try {
                    val res = translationEngine.translate(
                        sourceText = text,
                        direction = TranslationDirection.ZH_TO_RU,
                        tone = prefs.tone,
                        config = prefs.getActiveApiConfig(),
                        personalGlossary = prefs.personalGlossary,
                        contextHistory = getActiveContextSnapshot(),
                        speakerGender = prefs.speakerGender,
                        listenerGender = prefs.listenerGender
                    )
                    emitCommittedText(res.text)
                    rememberContextTurn("me", text, res.text)
                    showStatus("剪贴板已译为俄语上屏 · ${res.latencyMs}ms", autoHideMs = 3000L)
                } catch (e: TranslationException) {
                    showStatus(e.message ?: "翻译失败", autoHideMs = 3500L)
                }
            }
        }
    }

    override fun onClipboardTogglePin(entry: ClipboardEntry) {
        clipboardStore.togglePin(entry.id)
        prefs.clipboardHistoryJson = clipboardStore.toJson()
        clipboardPanelView.render(clipboardStore.getAll(), isWideScreen(), currentPalette)
    }

    override fun onClipboardDelete(entry: ClipboardEntry) {
        clipboardStore.remove(entry.id)
        prefs.clipboardHistoryJson = clipboardStore.toJson()
        clipboardPanelView.render(clipboardStore.getAll(), isWideScreen(), currentPalette)
    }

    override fun onClipboardClearUnpinned() {
        val removed = clipboardStore.clearUnpinned()
        prefs.clipboardHistoryJson = clipboardStore.toJson()
        clipboardPanelView.render(clipboardStore.getAll(), isWideScreen(), currentPalette)
        if (removed > 0) {
            showStatus("已清空 $removed 条未置顶记录")
        }
    }

    override fun onClipboardClose() {
        closeClipboardPanel()
    }

    private fun captureCurrentSystemClipboard(): String {
        val clip = clipboardManager?.primaryClip ?: return ""
        if (clip.itemCount == 0) return ""
        val text = clip.getItemAt(0).coerceToText(this)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return ""

        // Privacy guard: route OTP text to ephemeral RAM banner and NEVER persist to clipboard history or AI APIs
        if (prefs.otpAutoDetectEnabled && OtpExtractor.isSensitiveOtpText(text)) {
            OtpExtractor.extractFromClipboard(text)?.let { code ->
                OtpRepository.offer(code, "剪贴板")
            }
            return ""
        }

        if (clipboardStore.add(text)) {
            prefs.clipboardHistoryJson = clipboardStore.toJson()
            if (clipboardPanelOpen && ::clipboardPanelView.isInitialized) {
                clipboardPanelView.render(clipboardStore.getAll(), isWideScreen(), currentPalette)
            }
        }
        return text
    }

    override fun onSpaceCursorMove(deltaSteps: Int) {
        if (translateBoxOpen || composingPinyin.isNotEmpty()) return
        val ic = currentInputConnection ?: return
        val keyCode = if (deltaSteps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        repeat(kotlin.math.abs(deltaSteps).coerceAtMost(5)) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }

    // ==================== Input Handling ====================

    private fun handleCharInput(text: String, touchBias: Int = 0) {
        if (text.isEmpty()) return
        clearNextPredictions()

        // Chinese Pinyin mode for lowercase letters a-z
        if (currentLanguage == KeyboardLanguage.CN &&
            currentPage == KeyboardPage.LETTERS &&
            !isPasswordField &&
            text.length == 1 &&
            text[0] in 'a'..'z'
        ) {
            composingPinyin.append(text[0])
            composingBiases.add(touchBias)
            refreshPinyinCandidates()
            return
        }

        // If user taps punctuation while composing pinyin, commit top candidate first
        if (composingPinyin.isNotEmpty()) {
            pickTopCandidateOrRaw()
        }

        emitCommittedText(text)

        if (shiftState == ShiftState.ONCE) {
            shiftState = ShiftState.OFF
            renderKeyboard()
        }
    }

    private fun handleShiftTap() {
        if (currentLanguage == KeyboardLanguage.CN && currentPage == KeyboardPage.LETTERS) {
            // In Chinese mode, acts as syllable separator (') while composing
            if (composingPinyin.isNotEmpty() && composingPinyin.last() != '\'') {
                composingPinyin.append('\'')
                composingBiases.add(0)
                refreshPinyinCandidates()
            } else {
                emitCommittedText("'")
            }
            return
        }

        val now = System.currentTimeMillis()
        shiftState = when (shiftState) {
            ShiftState.OFF -> ShiftState.ONCE
            ShiftState.ONCE -> if (now - lastShiftTapTime < 350L) ShiftState.LOCKED else ShiftState.OFF
            ShiftState.LOCKED -> ShiftState.OFF
        }
        lastShiftTapTime = now
        renderKeyboard()
    }

    private fun handleBackspace() {
        clearNextPredictions()
        if (composingPinyin.isNotEmpty()) {
            composingPinyin.deleteCharAt(composingPinyin.length - 1)
            if (composingBiases.isNotEmpty()) {
                composingBiases.removeAt(composingBiases.lastIndex)
            }
            refreshPinyinCandidates()
            return
        }

        if (translateBoxOpen) {
            if (boxChineseBuffer.isNotEmpty()) {
                boxChineseBuffer.deleteCharAt(boxChineseBuffer.length - 1)
                updateTranslateBoxUi()
                if (boxChineseBuffer.isEmpty()) {
                    boxRussianPreview = ""
                    boxTranslateJob?.cancel()
                    updateTranslateBoxUi()
                } else if (prefs.autoTranslateInBox) {
                    triggerBoxTranslation(immediate = false)
                }
            }
            return
        }

        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
    }

    private fun handleSpace() {
        if (composingPinyin.isNotEmpty()) {
            val top = currentCandidates.firstOrNull()
            if (top != null) {
                applyCandidate(top)
            } else {
                commitPendingComposingRaw()
            }
            return
        }
        emitCommittedText(" ")
    }

    private fun handleEnter() {
        if (composingPinyin.isNotEmpty()) {
            // Pressing Enter while composing commits raw letters (e.g. English words inside CN mode)
            commitPendingComposingRaw()
            return
        }

        if (translateBoxOpen) {
            commitTranslationBoxResult()
            return
        }

        val ic = currentInputConnection ?: return
        if (currentImeAction != EditorInfo.IME_ACTION_NONE &&
            currentImeAction != EditorInfo.IME_ACTION_UNSPECIFIED
        ) {
            ic.performEditorAction(currentImeAction)
        } else {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
    }

    private fun cycleLanguage() {
        if (composingPinyin.isNotEmpty()) {
            pickTopCandidateOrRaw()
        }
        currentLanguage = currentLanguage.next()
        prefs.language = currentLanguage
        currentPage = KeyboardPage.LETTERS
        shiftState = ShiftState.OFF
        renderKeyboard()
        showStatus("已切换：${currentLanguage.spaceLabel}")
    }

    private fun emitCommittedText(text: String) {
        if (text.isEmpty()) return
        if (translateBoxOpen) {
            boxChineseBuffer.append(text)
            updateTranslateBoxUi()
            if (prefs.autoTranslateInBox) {
                triggerBoxTranslation(immediate = false)
            }
        } else {
            currentInputConnection?.commitText(text, 1)
            // Typing fresh text clears stale undo buffer
            if (lastReplacedOriginal != null) {
                lastReplacedOriginal = null
                updateToolbarState()
            }
        }
    }

    // ==================== Pinyin Composing ====================

    private fun refreshPinyinCandidates() {
        aiPinyinJob?.cancel()
        val raw = composingPinyin.toString()
        if (raw.isEmpty()) {
            currentCandidates = emptyList()
            if (!translateBoxOpen) {
                currentInputConnection?.setComposingText("", 1)
            }
            updateCandidateBarVisibility()
            updateTranslateBoxUi()
            return
        }

        // Build pure-letter bias array matching pureNoApos indices
        val pureBiases = ArrayList<Int>(raw.length)
        for (i in raw.indices) {
            if (raw[i] != '\'') {
                pureBiases.add(if (i < composingBiases.size) composingBiases[i] else 0)
            }
        }

        val result = pinyinEngine.query(
            rawInput = raw,
            maxCandidates = 48,
            fuzzyEnabled = prefs.fuzzyPinyinEnabled,
            typoCorrectionEnabled = prefs.typoCorrectionEnabled,
            touchBiases = pureBiases.toIntArray()
        )
        currentCandidates = result.candidates
        pinyinStripView.text = result.displayPinyin

        if (!translateBoxOpen) {
            currentInputConnection?.setComposingText(result.displayPinyin, 1)
        }

        renderCandidateStrip(currentCandidates)
        btnExpandCandidates.visibility = if (currentCandidates.size > 6) View.VISIBLE else View.GONE
        btnExpandCandidates.text = if (candidateGridExpanded) "∧" else "∨"
        candidateScroll.scrollTo(0, 0)
        if (candidateGridExpanded) {
            renderCandidateGrid()
        }
        updateCandidateBarVisibility()
        updateTranslateBoxUi()

        scheduleAiPinyinAssist(raw, result.displayPinyin)
    }

    private fun renderCandidateStrip(candidates: List<PinyinCandidate>) {
        candidateListLayout.removeAllViews()
        candidates.forEachIndexed { index, candidate ->
            val displayLabel = if (candidate.isAiGuess) "✨ ${candidate.text}" else candidate.text
            val chip = TextView(this).apply {
                text = displayLabel
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (index == 0) 16.5f else 15.5f)
                setTextColor(if (index == 0 || candidate.isAiGuess) currentPalette.accentNormal else currentPalette.textPrimary)
                typeface = if (index == 0 || candidate.isAiGuess) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setPadding(dp(11), dp(4), dp(11), dp(4))
                if (candidate.isAiGuess) {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(10).toFloat()
                        setColor(currentPalette.chipAccentSoftBg)
                    }
                }
                setOnClickListener { applyCandidate(candidate) }
            }
            candidateListLayout.addView(chip)
        }
    }

    private fun scheduleAiPinyinAssist(rawSnapshot: String, displayPinyin: String) {
        if (!prefs.aiPinyinAssistEnabled) return
        val pureLen = rawSnapshot.count { it in 'a'..'z' }
        if (pureLen < 5) return
        val config = prefs.getActiveApiConfig()
        if (config.apiKey.isBlank()) return

        aiPinyinJob = serviceScope.launch {
            delay(360L)
            if (composingPinyin.toString() != rawSnapshot) return@launch

            pinyinStripView.text = "$displayPinyin  ✨"
            val preceding = if (translateBoxOpen) {
                boxChineseBuffer.toString().takeLast(30)
            } else {
                val rawBefore = currentInputConnection?.getTextBeforeCursor(60, 0)?.toString().orEmpty()
                if (rawBefore.endsWith(displayPinyin)) {
                    rawBefore.dropLast(displayPinyin.length).takeLast(30)
                } else {
                    rawBefore.takeLast(30)
                }
            }

            try {
                val res = translationEngine.correctPinyinToChinese(
                    rawPinyin = rawSnapshot.replace("'", ""),
                    precedingText = preceding,
                    config = config,
                    personalGlossary = prefs.personalGlossary
                )
                if (composingPinyin.toString() != rawSnapshot) return@launch

                val aiText = res.text.trim()
                if (aiText.isNotEmpty()) {
                    val aiCandidate = PinyinCandidate(
                        text = aiText,
                        consumedChars = rawSnapshot.length,
                        score = 999.0,
                        isSentence = true,
                        isAiGuess = true
                    )
                    val merged = ArrayList<PinyinCandidate>(currentCandidates.size + 1)
                    merged.add(aiCandidate)
                    currentCandidates.forEach { old ->
                        if (old.text != aiText) merged.add(old)
                    }
                    currentCandidates = merged
                    pinyinStripView.text = "$displayPinyin  ✨${if (res.fromCache) "缓存" else "${res.latencyMs}ms"}"
                    renderCandidateStrip(currentCandidates)
                    if (candidateGridExpanded) {
                        renderCandidateGrid()
                    }
                }
            } catch (_: Exception) {
                if (composingPinyin.toString() == rawSnapshot) {
                    pinyinStripView.text = displayPinyin
                }
            }
        }
    }

    private fun triggerDirectPinyinToRussian() {
        val raw = composingPinyin.toString().replace("'", "").trim()
        if (raw.isEmpty()) return
        aiPinyinJob?.cancel()

        val displayPinyin = pinyinStripView.text?.toString().orEmpty().substringBefore("  ✨")

        if (translateBoxOpen) {
            val prefix = boxChineseBuffer.toString().trim()
            composingPinyin.clear()
            composingBiases.clear()
            currentCandidates = emptyList()
            updateCandidateBarVisibility()

            boxTranslateJob?.cancel()
            boxTranslateJob = serviceScope.launch {
                boxTargetTextView.text = "正在将拼音直译为俄语..."
                try {
                    val res = translationEngine.translatePinyinDirectToRussian(
                        rawPinyin = raw,
                        precedingChineseSegment = prefix,
                        tone = prefs.tone,
                        config = prefs.getActiveApiConfig(),
                        personalGlossary = prefs.personalGlossary,
                        contextHistory = getActiveContextSnapshot(),
                        speakerGender = prefs.speakerGender,
                        listenerGender = prefs.listenerGender
                    )
                    boxRussianPreview = res.text
                    boxTargetTextView.text = res.text
                    boxTargetTextView.setTextColor(currentPalette.accentNormal)
                    boxMetaTextView.text = "拼音直译 · ${prefs.tone.shortLabel} · ${res.latencyMs}ms"
                } catch (e: TranslationException) {
                    boxTargetTextView.text = e.message ?: "翻译失败"
                    boxTargetTextView.setTextColor(Color.parseColor("#DC2626"))
                }
            }
            return
        }

        val ic = currentInputConnection ?: return
        // Remove active composing text cleanly before reading preceding segment
        ic.setComposingText("", 1)
        ic.finishComposingText()
        composingPinyin.clear()
        composingBiases.clear()
        currentCandidates = emptyList()
        toggleCandidateGrid(false)
        updateCandidateBarVisibility()

        val before = ic.getTextBeforeCursor(400, 0)?.toString().orEmpty()
        val existingSegment = LanguageDetector.extractTargetSegment(before)

        replaceTranslateJob?.cancel()
        replaceTranslateJob = serviceScope.launch {
            showStatus("正在将拼音直译为俄语（${prefs.tone.shortLabel}）...", autoHideMs = 0L)
            try {
                val res = translationEngine.translatePinyinDirectToRussian(
                    rawPinyin = raw,
                    precedingChineseSegment = existingSegment,
                    tone = prefs.tone,
                    config = prefs.getActiveApiConfig(),
                    personalGlossary = prefs.personalGlossary,
                    contextHistory = getActiveContextSnapshot(),
                    speakerGender = prefs.speakerGender,
                    listenerGender = prefs.listenerGender
                )
                val conn = currentInputConnection ?: return@launch
                conn.beginBatchEdit()
                if (existingSegment.isNotEmpty()) {
                    conn.deleteSurroundingText(existingSegment.length, 0)
                }
                conn.commitText(res.text, 1)
                conn.endBatchEdit()

                val origForUndo = if (existingSegment.isNotEmpty()) "$existingSegment$displayPinyin" else displayPinyin
                rememberContextTurn("me", origForUndo, res.text)
                lastReplacedOriginal = existingSegment.ifEmpty { raw }
                lastReplacedRussianLen = res.text.length
                updateToolbarState()
                val speed = if (res.fromCache) "缓存" else "${res.latencyMs}ms"
                showStatus("拼音直译俄语已上屏 · $speed（可点「撤销」）", autoHideMs = 3500L)
            } catch (e: TranslationException) {
                showStatus(e.message ?: "拼音直译失败", autoHideMs = 4000L)
            }
        }
    }

    private fun toggleCandidateGrid(expand: Boolean) {
        candidateGridExpanded = expand && currentCandidates.isNotEmpty()
        if (!::candidateGridScroll.isInitialized) return
        if (candidateGridExpanded) {
            symbolPanelOpen = false
            numberPadOpen = false
            symbolPanelView.visibility = View.GONE
            numberPadView.visibility = View.GONE
            keyboardView.visibility = View.GONE
            candidateGridScroll.visibility = View.VISIBLE
            btnExpandCandidates.text = "∧"
            renderCandidateGrid()
        } else {
            candidateGridScroll.visibility = View.GONE
            if (!symbolPanelOpen && !numberPadOpen && !clipboardPanelOpen) {
                keyboardView.visibility = View.VISIBLE
            }
            btnExpandCandidates.text = "∨"
        }
    }

    private fun renderCandidateGrid() {
        candidateGridLayout.removeAllViews()
        val cols = if (isWideScreen()) 9 else 6
        val list = currentCandidates
        var i = 0
        while (i < list.size) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(42)
                ).apply { bottomMargin = dp(4) }
            }
            for (c in 0 until cols) {
                if (i < list.size) {
                    val cand = list[i++]
                    val cell = TextView(this).apply {
                        text = cand.text
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (cand.text.length >= 4) 13.5f else 16f)
                        setTextColor(currentPalette.textPrimary)
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(7).toFloat()
                            setColor(currentPalette.keyNormal)
                        }
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                            leftMargin = dp(2)
                            rightMargin = dp(2)
                        }
                        setOnClickListener {
                            toggleCandidateGrid(false)
                            applyCandidate(cand)
                        }
                    }
                    row.addView(cell)
                } else {
                    row.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                            leftMargin = dp(2)
                            rightMargin = dp(2)
                        }
                    })
                }
            }
            candidateGridLayout.addView(row)
        }
        candidateGridScroll.scrollTo(0, 0)
    }

    private fun applyCandidate(candidate: PinyinCandidate) {
        pinyinEngine.recordSelection(candidate.text)
        toggleCandidateGrid(false)

        val consume = candidate.consumedChars.coerceIn(0, composingPinyin.length)
        if (consume >= composingPinyin.length) {
            composingPinyin.clear()
            composingBiases.clear()
        } else {
            composingPinyin.delete(0, consume)
            repeat(minOf(consume, composingBiases.size)) { composingBiases.removeAt(0) }
            while (composingPinyin.isNotEmpty() && composingPinyin[0] == '\'') {
                composingPinyin.deleteCharAt(0)
                if (composingBiases.isNotEmpty()) composingBiases.removeAt(0)
            }
        }

        if (translateBoxOpen) {
            boxChineseBuffer.append(candidate.text)
            if (composingPinyin.isNotEmpty()) {
                refreshPinyinCandidates()
            } else {
                currentCandidates = emptyList()
                showNextWordPredictions(boxChineseBuffer.toString())
                updateCandidateBarVisibility()
                updateTranslateBoxUi()
                if (prefs.autoTranslateInBox) {
                    triggerBoxTranslation(immediate = false)
                }
            }
        } else {
            currentInputConnection?.commitText(candidate.text, 1)
            lastCommittedChineseTail = (lastCommittedChineseTail + candidate.text).takeLast(8)
            if (composingPinyin.isNotEmpty()) {
                refreshPinyinCandidates()
            } else {
                currentCandidates = emptyList()
                showNextWordPredictions(lastCommittedChineseTail)
                updateCandidateBarVisibility()
            }
        }
    }

    private fun showNextWordPredictions(recentText: String) {
        if (!::predictionBar.isInitialized || currentLanguage != KeyboardLanguage.CN || isPasswordField) return
        val preds = pinyinEngine.predictNext(recentText, maxItems = 10)
        currentNextPredictions = preds
        predictionListLayout.removeAllViews()
        if (preds.isEmpty()) {
            updateCandidateBarVisibility()
            return
        }
        preds.forEach { word ->
            val chip = TextView(this).apply {
                text = word
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(currentPalette.textPrimary)
                gravity = Gravity.CENTER
                setPadding(dp(11), dp(4), dp(11), dp(4))
                setOnClickListener {
                    pinyinEngine.recordSelection(word)
                    emitCommittedText(word)
                    if (translateBoxOpen) {
                        showNextWordPredictions(boxChineseBuffer.toString())
                    } else {
                        lastCommittedChineseTail = (lastCommittedChineseTail + word).takeLast(8)
                        showNextWordPredictions(lastCommittedChineseTail)
                    }
                    updateCandidateBarVisibility()
                }
            }
            predictionListLayout.addView(chip)
        }
        updateCandidateBarVisibility()
    }

    private fun clearNextPredictions() {
        if (currentNextPredictions.isEmpty()) return
        currentNextPredictions = emptyList()
        if (::predictionBar.isInitialized) {
            updateCandidateBarVisibility()
        }
    }

    private fun pickTopCandidateOrRaw() {
        val top = currentCandidates.firstOrNull()
        if (top != null && top.consumedChars >= composingPinyin.length) {
            applyCandidate(top)
        } else {
            commitPendingComposingRaw()
        }
    }

    private fun commitPendingComposingRaw() {
        if (composingPinyin.isEmpty()) return
        aiPinyinJob?.cancel()
        val raw = composingPinyin.toString().replace("'", "")
        composingPinyin.clear()
        composingBiases.clear()
        currentCandidates = emptyList()
        if (translateBoxOpen) {
            boxChineseBuffer.append(raw)
            updateTranslateBoxUi()
        } else {
            currentInputConnection?.commitText(raw, 1)
        }
        updateCandidateBarVisibility()
    }

    private fun clearComposingOnly() {
        aiPinyinJob?.cancel()
        composingPinyin.clear()
        composingBiases.clear()
        currentCandidates = emptyList()
        toggleCandidateGrid(false)
        currentInputConnection?.finishComposingText()
        if (::candidateContainer.isInitialized) {
            updateCandidateBarVisibility()
        }
    }

    private fun updateCandidateBarVisibility() {
        val hasComposing = composingPinyin.isNotEmpty()
        val hasPredictions = !hasComposing && currentNextPredictions.isNotEmpty()
        candidateContainer.visibility = if (hasComposing) View.VISIBLE else View.GONE
        if (::predictionBar.isInitialized) {
            predictionBar.visibility = if (hasPredictions) View.VISIBLE else View.GONE
        }
        toolbarRow.visibility = if (hasComposing || hasPredictions) View.GONE else View.VISIBLE
    }

    // ==================== Feature 1: Translation Box Mode ====================

    private fun toggleTranslateBox(open: Boolean) {
        if (composingPinyin.isNotEmpty()) {
            pickTopCandidateOrRaw()
        }
        translateBoxOpen = open
        translateBoxContainer.visibility = if (open) View.VISIBLE else View.GONE
        if (open) {
            // Switch to CN automatically so user can start typing Chinese immediately
            if (currentLanguage != KeyboardLanguage.CN && !isPasswordField) {
                currentLanguage = KeyboardLanguage.CN
            }
            updateTranslateBoxUi()
        } else {
            boxTranslateJob?.cancel()
        }
        updateToolbarState()
        renderKeyboard()
    }

    private fun updateTranslateBoxUi() {
        if (!::boxSourceTextView.isInitialized) return
        val composingPreview = if (composingPinyin.isNotEmpty()) " [${composingPinyin}]" else ""
        boxSourceTextView.text = boxChineseBuffer.toString() + composingPreview

        if (boxRussianPreview.isNotEmpty()) {
            boxTargetTextView.text = boxRussianPreview
            boxTargetTextView.setTextColor(currentPalette.accentNormal)
        } else if (boxChineseBuffer.isEmpty()) {
            boxTargetTextView.text = "俄语译文将显示在这里"
            boxTargetTextView.setTextColor(currentPalette.textSecondary)
        }
    }

    private fun triggerBoxTranslation(immediate: Boolean, bypassCache: Boolean = false) {
        val src = boxChineseBuffer.toString().trim()
        if (src.isEmpty()) return

        boxTranslateJob?.cancel()
        boxTranslateJob = serviceScope.launch {
            if (!immediate) {
                delay(650L)
            }
            boxTargetTextView.text = "正在翻译为俄语..."
            boxTargetTextView.setTextColor(Color.parseColor("#64748B"))
            try {
                val res = translationEngine.translate(
                    sourceText = src,
                    direction = TranslationDirection.ZH_TO_RU,
                    tone = prefs.tone,
                    config = prefs.getActiveApiConfig(),
                    personalGlossary = prefs.personalGlossary,
                    contextHistory = getActiveContextSnapshot(),
                    speakerGender = prefs.speakerGender,
                    listenerGender = prefs.listenerGender,
                    bypassCache = bypassCache
                )
                boxRussianPreview = res.text
                boxTargetTextView.text = res.text
                boxTargetTextView.setTextColor(Color.parseColor("#1E5EFF"))
                val speedStr = if (res.fromCache) "缓存" else "${res.latencyMs}ms"
                boxMetaTextView.text = "语气：${prefs.tone.shortLabel} · $speedStr"
            } catch (e: TranslationException) {
                boxTargetTextView.text = e.message ?: "翻译失败"
                boxTargetTextView.setTextColor(Color.parseColor("#DC2626"))
            }
        }
    }

    private fun commitTranslationBoxResult() {
        if (composingPinyin.isNotEmpty()) {
            pickTopCandidateOrRaw()
        }
        val src = boxChineseBuffer.toString().trim()
        if (src.isEmpty()) return

        if (boxRussianPreview.isNotEmpty()) {
            currentInputConnection?.commitText(boxRussianPreview, 1)
            rememberContextTurn("me", src, boxRussianPreview)
            boxChineseBuffer.clear()
            boxRussianPreview = ""
            updateTranslateBoxUi()
            showStatus("俄语译文已上屏")
            return
        }

        // Not translated yet -> translate immediately and commit once ready
        boxTranslateJob?.cancel()
        boxTranslateJob = serviceScope.launch {
            boxTargetTextView.text = "翻译并上屏中..."
            try {
                val res = translationEngine.translate(
                    sourceText = src,
                    direction = TranslationDirection.ZH_TO_RU,
                    tone = prefs.tone,
                    config = prefs.getActiveApiConfig(),
                    personalGlossary = prefs.personalGlossary,
                    contextHistory = getActiveContextSnapshot(),
                    speakerGender = prefs.speakerGender,
                    listenerGender = prefs.listenerGender
                )
                currentInputConnection?.commitText(res.text, 1)
                rememberContextTurn("me", src, res.text)
                boxChineseBuffer.clear()
                boxRussianPreview = ""
                updateTranslateBoxUi()
                showStatus("已上屏 · ${res.latencyMs}ms")
            } catch (e: TranslationException) {
                boxTargetTextView.text = e.message ?: "翻译失败"
                boxTargetTextView.setTextColor(Color.parseColor("#DC2626"))
            }
        }
    }

    // ==================== Feature 2: One-Tap In-Place Replace ====================

    private fun triggerInPlaceReplace() {
        if (composingPinyin.isNotEmpty()) {
            triggerDirectPinyinToRussian()
            return
        }
        if (translateBoxOpen) {
            triggerBoxTranslation(immediate = true)
            return
        }

        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(500, 0)?.toString().orEmpty()
        val targetSegment = LanguageDetector.extractTargetSegment(before)
        if (targetSegment.isBlank()) {
            showStatus("请先在输入框输入中文，再点「中→俄」")
            return
        }

        replaceTranslateJob?.cancel()
        replaceTranslateJob = serviceScope.launch {
            showStatus("正在翻译为俄语（${prefs.tone.shortLabel}）...", autoHideMs = 0L)
            try {
                val res = translationEngine.translate(
                    sourceText = targetSegment,
                    direction = TranslationDirection.ZH_TO_RU,
                    tone = prefs.tone,
                    config = prefs.getActiveApiConfig(),
                    personalGlossary = prefs.personalGlossary,
                    contextHistory = getActiveContextSnapshot(),
                    speakerGender = prefs.speakerGender,
                    listenerGender = prefs.listenerGender
                )
                val conn = currentInputConnection ?: return@launch
                conn.beginBatchEdit()
                conn.deleteSurroundingText(targetSegment.length, 0)
                conn.commitText(res.text, 1)
                conn.endBatchEdit()

                rememberContextTurn("me", targetSegment, res.text)
                lastReplacedOriginal = targetSegment
                lastReplacedRussianLen = res.text.length
                updateToolbarState()
                val speed = if (res.fromCache) "缓存" else "${res.latencyMs}ms"
                showStatus("已替换成俄语 · $speed（可点「撤销」还原）", autoHideMs = 3500L)
            } catch (e: TranslationException) {
                showStatus(e.message ?: "翻译失败", autoHideMs = 4000L)
            }
        }
    }

    private fun undoLastReplacement() {
        val original = lastReplacedOriginal ?: return
        val len = lastReplacedRussianLen
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        ic.deleteSurroundingText(len, 0)
        ic.commitText(original, 1)
        ic.endBatchEdit()
        lastReplacedOriginal = null
        lastReplacedRussianLen = 0
        updateToolbarState()
        showStatus("已还原中文原文")
    }

    // ==================== Feature 4: Clipboard RU -> ZH Quick Peek ====================

    private fun checkClipboardForRussianPeek() {
        if (!::prefs.isInitialized || !::peekContainer.isInitialized) return
        val text = captureCurrentSystemClipboard()
        if (!prefs.clipboardRuPeekEnabled) return
        if (text.isEmpty() || text == lastPeekedRussian) return
        if (!LanguageDetector.isLikelyRussianForPeek(text)) return

        lastPeekedRussian = text
        translateRussianIntoPeekBanner(text)
    }

    private fun translateRussianIntoPeekBanner(text: String) {
        currentPeekRussian = text
        currentPeekChinese = ""
        peekExpanded = false
        peekOrigView.text = "俄语原文：$text"
        peekOrigView.visibility = View.GONE
        peekCopyBtn.visibility = View.GONE
        peekTextView.maxLines = 2
        peekTextView.text = "🇷🇺→🇨🇳 正在速译俄语..."
        peekContainer.visibility = View.VISIBLE

        peekJob?.cancel()
        peekJob = serviceScope.launch {
            try {
                val res = translationEngine.translate(
                    sourceText = text,
                    direction = TranslationDirection.RU_TO_ZH,
                    tone = TranslationTone.CASUAL,
                    config = prefs.getActiveApiConfig(),
                    personalGlossary = prefs.personalGlossary,
                    contextHistory = getActiveContextSnapshot()
                )
                currentPeekChinese = res.text
                peekTextView.text = "🇷🇺→🇨🇳 ${res.text}"
                peekCopyBtn.visibility = View.VISIBLE
                // Save incoming Russian message as conversation context so your next CN->RU reply matches naturally!
                rememberContextTurn("other_ru", text, res.text)
            } catch (e: TranslationException) {
                peekTextView.text = "俄→中速看失败：${e.message}"
            }
        }
    }

    // ==================== Conversation Context Memory ====================

    private fun pruneStaleContext() {
        if (recentContext.isEmpty()) return
        val now = System.currentTimeMillis()
        if (now - lastContextTimestampMs > 20 * 60 * 1000L) {
            recentContext.clear()
        }
    }

    private fun getActiveContextSnapshot(): List<ContextTurn> {
        if (!prefs.contextMemoryEnabled) return emptyList()
        pruneStaleContext()
        return recentContext.toList()
    }

    private fun rememberContextTurn(speaker: String, source: String, translated: String) {
        if (!prefs.contextMemoryEnabled) return
        pruneStaleContext()
        if (recentContext.size >= 4) {
            recentContext.removeFirst()
        }
        recentContext.addLast(ContextTurn(speaker, source, translated))
        lastContextTimestampMs = System.currentTimeMillis()
        updateToolbarState()
    }

    // ==================== Helpers ====================

    private fun showStatus(message: String, autoHideMs: Long = 2200L) {
        if (!::statusBarView.isInitialized) return
        statusBarView.text = message
        statusBarView.visibility = View.VISIBLE
        statusClearJob?.cancel()
        if (autoHideMs > 0L) {
            statusClearJob = serviceScope.launch {
                delay(autoHideMs)
                statusBarView.visibility = View.GONE
            }
        }
    }

    private fun openSettings() {
        val intent = Intent(this, SettingsActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun makeToolbarChip(label: String): TextView {
        return TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(5), dp(11), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = dp(6)
            }
        }
    }

    private fun makePillButton(label: String, bgHex: String, textHex: String): TextView {
        return TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(textHex))
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor(bgHex))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = dp(6)
            }
        }
    }

    private fun stylePill(tv: TextView, bgColor: Int, textColor: Int) {
        tv.setTextColor(textColor)
        tv.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(bgColor)
        }
    }

    private fun styleChipColor(tv: TextView, bgColor: Int, textColor: Int) {
        tv.setTextColor(textColor)
        tv.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(bgColor)
        }
    }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()
}
