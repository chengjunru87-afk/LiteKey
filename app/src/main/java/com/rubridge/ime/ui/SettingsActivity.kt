package com.rubridge.ime.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.rubridge.ime.R
import com.rubridge.ime.ime.ImePalette
import com.rubridge.ime.ime.ImeTheme
import com.rubridge.ime.prefs.ApiConfig
import com.rubridge.ime.prefs.ImePrefs
import com.rubridge.ime.prefs.ListenerGender
import com.rubridge.ime.prefs.SpeakerGender
import com.rubridge.ime.prefs.ThemeMode
import com.rubridge.ime.prefs.TranslationProvider
import com.rubridge.ime.prefs.TranslationTone
import com.rubridge.ime.translate.TranslationDirection
import com.rubridge.ime.translate.TranslationEngine
import com.rubridge.ime.translate.TranslationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: ImePrefs
    private val translationEngine = TranslationEngine()
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var statusBadgeView: TextView
    private lateinit var otpStatusView: TextView
    private lateinit var providerSpinner: Spinner
    private lateinit var providerHintView: TextView
    private lateinit var apiKeyInput: EditText
    private lateinit var modelInput: EditText
    private lateinit var baseUrlInput: EditText
    private lateinit var glossaryInput: EditText
    private lateinit var testResultView: TextView
    private lateinit var testBtn: Button

    private var selectedProvider: TranslationProvider = TranslationProvider.DEEPSEEK
    private var suppressSpinnerCallback = false
    private var suppressThemeSpinnerCallback = true
    private var palette: ImePalette = ImeTheme.Light

    private val density: Float
        get() = resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = ImePrefs(this)
        AppCompatDelegate.setDefaultNightMode(
            when (prefs.themeMode) {
                ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
            }
        )
        super.onCreate(savedInstanceState)
        selectedProvider = prefs.provider
        palette = ImeTheme.resolve(this, prefs.themeMode)

        @Suppress("DEPRECATION")
        window.statusBarColor = palette.settingsBg
        @Suppress("DEPRECATION")
        window.navigationBarColor = palette.settingsBg
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !palette.isDark
            isAppearanceLightNavigationBars = !palette.isDark
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(palette.settingsBg)
            isFillViewport = true
        }

        val outerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(16), dp(16), dp(28))
        }

        ViewCompat.setOnApplyWindowInsetsListener(outerContainer) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(dp(16), sys.top + dp(14), dp(16), sys.bottom + dp(28))
            insets
        }

        // Constrain max content width nicely on Find N5 unfolded inner screen
        val contentWidth = if (resources.configuration.screenWidthDp >= 640) dp(580) else LinearLayout.LayoutParams.MATCH_PARENT
        val contentColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(contentWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        contentColumn.addView(buildHeader())
        contentColumn.addView(buildSetupCard())
        contentColumn.addView(buildApiCard())
        contentColumn.addView(buildPersonalContextCard())
        contentColumn.addView(buildOtpCard())
        contentColumn.addView(buildPreferencesCard())
        contentColumn.addView(buildSandboxCard())
        contentColumn.addView(buildDonateCard())
        contentColumn.addView(buildVersionFooter())

        outerContainer.addView(contentColumn)
        scroll.addView(outerContainer)
        setContentView(scroll)

        loadProviderFields(selectedProvider)
    }

    override fun onResume() {
        super.onResume()
        refreshImeEnableStatus()
        refreshOtpPermissionStatus()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_SMS_PERMISSION) {
            refreshOtpPermissionStatus()
            val granted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            val msg = if (granted) "已授权短信验证码自动识别" else "未授予短信权限，你仍可使用剪贴板或通知栏抓码"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun buildHeader(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(14))
        }
        val logo = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                rightMargin = dp(12)
            }
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "轻键 · LiteKey"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.textPrimary)
        }
        val versionPill = TextView(this).apply {
            text = "v${getVersionName()}"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.chipAccentSoftText)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(palette.chipAccentSoftBg)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(8) }
        }
        titleRow.addView(title)
        titleRow.addView(versionPill)

        val subtitle = TextView(this).apply {
            text = "中 / 英 / 俄三语键盘 · AI 实时精准中译俄 · 阿拉套工作室设计"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(palette.textSecondary)
            setPadding(0, dp(3), 0, 0)
        }
        textCol.addView(titleRow)
        textCol.addView(subtitle)
        row.addView(logo)
        row.addView(textCol)
        return row
    }

    private fun buildVersionFooter(): View {
        return TextView(this).apply {
            text = "轻键 LiteKey ${getAppVersionDisplay()} · 阿拉套工作室设计 · 数据仅存于本机"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(palette.textSecondary)
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(12))
        }
    }

    private fun getVersionName(): String {
        return try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "1.3.0"
        } catch (_: Exception) {
            "1.3.0"
        }
    }

    private fun getAppVersionDisplay(): String {
        return try {
            val info = packageManager.getPackageInfo(packageName, 0)
            val code = info.longVersionCode
            "v${info.versionName ?: "1.3.0"} (Build $code)"
        } catch (_: Exception) {
            "v1.3.0"
        }
    }

    private fun buildSetupCard(): View {
        val card = makeCard("1. 启用与切换轻键")

        statusBadgeView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        card.addView(statusBadgeView)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val enableBtn = makeActionButton("① 系统设置中启用", primary = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(8) }
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        }

        val switchBtn = makeActionButton("② 切换为轻键", primary = false).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            setOnClickListener {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showInputMethodPicker()
            }
        }

        btnRow.addView(enableBtn)
        btnRow.addView(switchBtn)
        card.addView(btnRow)
        return card
    }

    private fun buildApiCard(): View {
        val card = makeCard("2. 中俄 AI 翻译引擎（选最快的填 Key）")

        card.addView(makeFieldLabel("选择翻译服务商"))
        val providers = TranslationProvider.entries
        providerSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                providers.map { it.displayName }
            )
            setSelection(providers.indexOf(selectedProvider).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    if (suppressSpinnerCallback) return
                    // Save edits of previous provider before switching
                    saveCurrentProviderFields(silent = true)
                    selectedProvider = providers[pos]
                    prefs.provider = selectedProvider
                    loadProviderFields(selectedProvider)
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        card.addView(providerSpinner)

        providerHintView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(palette.textSecondary)
            setPadding(0, dp(4), 0, dp(10))
        }
        card.addView(providerHintView)

        card.addView(makeFieldLabel("API Key"))
        apiKeyInput = makeEditText("粘贴你的 API Key (sk-... / AIza...)", isPassword = true)
        card.addView(apiKeyInput)

        val togglePwd = TextView(this).apply {
            text = "显示 / 隐藏 Key"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#1E5EFF"))
            setPadding(0, dp(4), 0, dp(8))
            setOnClickListener {
                val isHidden = (apiKeyInput.inputType and InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0
                apiKeyInput.inputType = if (isHidden) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                apiKeyInput.setSelection(apiKeyInput.text?.length ?: 0)
            }
        }
        card.addView(togglePwd)

        card.addView(makeFieldLabel("模型名称（可自由修改）"))
        modelInput = makeEditText("例如 deepseek-chat / qwen-plus / gemini-2.0-flash")
        card.addView(modelInput)

        card.addView(makeFieldLabel("接口地址（OpenAI 兼容端点）"))
        baseUrlInput = makeEditText("https://api.deepseek.com/v1/chat/completions")
        card.addView(baseUrlInput)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }

        val saveBtn = makeActionButton("保存配置", primary = false).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 0.85f).apply { rightMargin = dp(8) }
            setOnClickListener { saveCurrentProviderFields(silent = false) }
        }

        testBtn = makeActionButton("测试中→俄 & 测速", primary = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1.15f)
            setOnClickListener { runApiLatencyTest() }
        }

        actionRow.addView(saveBtn)
        actionRow.addView(testBtn)
        card.addView(actionRow)

        testResultView = TextView(this).apply {
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        card.addView(testResultView)

        return card
    }

    private fun buildPersonalContextCard(): View {
        val card = makeCard("3. 俄语阴/阳性、上下文记忆与专属词表（仅存本机）")

        card.addView(makeFieldLabel("我的性别（决定俄语“我”的过去时与形容词阴/阳性）"))
        val speakerGenders = SpeakerGender.entries
        val speakerSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                speakerGenders.map { it.label }
            )
            setSelection(speakerGenders.indexOf(prefs.speakerGender).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    prefs.speakerGender = speakerGenders[pos]
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        card.addView(speakerSpinner)

        card.addView(makeFieldLabel("对方性别（键盘顶部「长按语气按钮」也可随时秒切）"))
        val listenerGenders = ListenerGender.entries
        val listenerSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listenerGenders.map { it.label }
            )
            setSelection(listenerGenders.indexOf(prefs.listenerGender).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    prefs.listenerGender = listenerGenders[pos]
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        card.addView(listenerSpinner)

        card.addView(makeSwitchRow("开启对话上下文记忆（关联最近 4 句及刚复制的俄语）", prefs.contextMemoryEnabled) {
            prefs.contextMemoryEnabled = it
        })

        val ctxHint = TextView(this).apply {
            text = "开启后，翻译会结合刚才聊过的内容自动判断“他/她/它”和动词体；键盘顶部会出现「忆N×」，换人聊天时点一下即可清空。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(palette.textSecondary)
            setPadding(0, 0, 0, dp(8))
        }
        card.addView(ctxHint)

        card.addView(makeFieldLabel("个人背景 / 常用人名、术语与表达风格（选填）"))
        glossaryInput = EditText(this).apply {
            setText(prefs.personalGlossary)
            hint = "例如：\n常用场景：日常聊天与科研交流，回复简短自然\n专词：论文=диссертация，导师=научный руководитель"
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(9).toFloat()
                setColor(palette.inputBg)
                setStroke(dp(1), palette.inputBorder)
            }
        }
        card.addView(glossaryInput)

        val saveGlossaryBtn = makeActionButton("保存专属词表", primary = false).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            ).apply { topMargin = dp(10) }
            setOnClickListener {
                prefs.personalGlossary = glossaryInput.text?.toString().orEmpty()
                Toast.makeText(this@SettingsActivity, "已保存专属词表（仅存于本机）", Toast.LENGTH_SHORT).show()
            }
        }
        card.addView(saveGlossaryBtn)
        return card
    }

    private fun buildOtpCard(): View {
        val card = makeCard("4. 验证码自动识别（中 / 英 / 俄）")

        card.addView(makeSwitchRow("启用验证码一键填入（支持短信 / 通知栏 / 剪贴板）", prefs.otpAutoDetectEnabled) {
            prefs.otpAutoDetectEnabled = it
            refreshOtpPermissionStatus()
        })

        otpStatusView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(10)
            }
        }
        card.addView(otpStatusView)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val smsPermBtn = makeActionButton("授权短信验证码", primary = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(8) }
            setOnClickListener {
                ActivityCompat.requestPermissions(
                    this@SettingsActivity,
                    arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS),
                    REQ_SMS_PERMISSION
                )
            }
        }

        val notifPermBtn = makeActionButton("开启通知栏抓码", primary = false).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }

        btnRow.addView(smsPermBtn)
        btnRow.addView(notifPermBtn)
        card.addView(btnRow)

        val privacyNote = TextView(this).apply {
            text = "隐私保护：验证码仅在内存暂存 5 分钟，用完即焚，绝不写入本地、不进剪贴板历史、不发给任何 AI 接口。开启「通知栏抓码」还能自动识别邮箱、Telegram 与银行 App 验证码。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(palette.textSecondary)
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(privacyNote)
        return card
    }

    private fun refreshOtpPermissionStatus() {
        if (!::otpStatusView.isInitialized) return
        val smsOk = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
        val enabledListeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        val notifOk = enabledListeners.contains(packageName)

        if (!prefs.otpAutoDetectEnabled) {
            styleBanner(otpStatusView, "#FEF2F2", "#991B1B")
            otpStatusView.text = "当前已关闭验证码自动识别"
            return
        }
        val smsTag = if (smsOk) "✅ 已授权" else "未授权"
        val notifTag = if (notifOk) "✅ 已开启" else "未开启"
        styleBanner(otpStatusView, "#ECFDF5", "#065F46")
        otpStatusView.text = "剪贴板抠码：✅ 生效中  |  短信：$smsTag  |  通知栏：$notifTag"
    }

    private fun buildPreferencesCard(): View {
        val card = makeCard("5. 主题、折叠屏与键盘偏好设置")

        card.addView(makeFieldLabel("外观主题（默认跟随系统日夜自动切换）"))
        val themeModes = ThemeMode.entries
        val themeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                themeModes.map { it.label }
            )
            setSelection(themeModes.indexOf(prefs.themeMode).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    if (suppressThemeSpinnerCallback) {
                        suppressThemeSpinnerCallback = false
                        return
                    }
                    val chosen = themeModes[pos]
                    if (chosen != prefs.themeMode) {
                        prefs.themeMode = chosen
                        recreate()
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        card.addView(themeSpinner)

        // Default tone
        card.addView(makeFieldLabel("默认俄语翻译语气（键盘顶部也可一键切换）"))
        val tones = TranslationTone.entries
        val toneSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                tones.map { it.fullLabel }
            )
            setSelection(tones.indexOf(prefs.tone).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    prefs.tone = tones[pos]
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        card.addView(toneSpinner)

        // Height level
        card.addView(makeFieldLabel("按键高度"))
        val heights = listOf("紧凑", "标准（推荐）", "舒适偏高")
        val heightSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                heights
            )
            setSelection(prefs.keyboardHeightLevel)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    prefs.keyboardHeightLevel = pos
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        card.addView(heightSpinner)

        card.addView(makeSwitchRow("✨ AI 拼音整句纠错（无空格连打 ≥5 字母停顿自动猜词）", prefs.aiPinyinAssistEnabled) {
            prefs.aiPinyinAssistEnabled = it
        })
        card.addView(makeSwitchRow("26 键连打智能纠错（邻键误触 + 落点方向 + 字母按反）", prefs.typoCorrectionEnabled) {
            prefs.typoCorrectionEnabled = it
        })
        card.addView(makeSwitchRow("中文模糊音容错（z/zh, c/ch, s/sh, n/l, in/ing）", prefs.fuzzyPinyinEnabled) {
            prefs.fuzzyPinyinEnabled = it
        })
        card.addView(makeSwitchRow("工具栏显示「译框」按钮（默认精简隐藏）", prefs.showTranslateBoxChip) {
            prefs.showTranslateBoxChip = it
        })
        card.addView(makeSwitchRow("大屏 / 折叠屏展开时默认「左右分体键盘」", prefs.unfoldedSplitMode) {
            prefs.unfoldedSplitMode = it
        })
        card.addView(makeSwitchRow("大屏展开时顶部显示独立数字行 (1-0)", prefs.showNumberRowOnWide) {
            prefs.showNumberRowOnWide = it
        })
        card.addView(makeSwitchRow("翻译框停顿 0.65 秒自动实时翻译", prefs.autoTranslateInBox) {
            prefs.autoTranslateInBox = it
        })
        card.addView(makeSwitchRow("复制俄语时顶部自动「俄→中」速看", prefs.clipboardRuPeekEnabled) {
            prefs.clipboardRuPeekEnabled = it
        })
        card.addView(makeSwitchRow("按键震动触感反馈", prefs.hapticEnabled) {
            prefs.hapticEnabled = it
        })

        return card
    }

    private fun buildSandboxCard(): View {
        val card = makeCard("6. 实时试打与翻译测试区")

        val tip = TextView(this).apply {
            text = "试试连打一串无空格带误触的拼音（如 jintinaxaiwuyoushiqubuliao）：停顿一下看首位「✨ AI 猜你想打」，或直接点候选栏右上角「译俄」跳过选字一步翻成俄语！"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(palette.textSecondary)
            setPadding(0, 0, 0, dp(8))
        }
        card.addView(tip)

        val sandboxEdit = EditText(this).apply {
            hint = "点这里试打中文、俄语、英文，或者点键盘上的「译框」「中→俄」「剪贴」..."
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(palette.inputBg)
                setStroke(dp(1), palette.inputBorder)
            }
        }
        card.addView(sandboxEdit)

        val copySampleRuBtn = makeActionButton("复制一段俄语测试「俄→中速看」", primary = false).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            ).apply { topMargin = dp(10) }
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val sample = "Привет! Давай встретимся завтра в три часа возле метро, обсудим детали."
                cm?.setPrimaryClip(ClipData.newPlainText("SampleRu", sample))
                Toast.makeText(this@SettingsActivity, "已复制俄语句子，点击上方输入框弹出键盘即可看到顶部中文速译", Toast.LENGTH_LONG).show()
            }
        }
        card.addView(copySampleRuBtn)

        return card
    }

    private fun buildDonateCard(): View {
        val card = makeCard("7. 关于与赞赏支持 · 阿拉套工作室")

        val intro = TextView(this).apply {
            text = "轻键 LiteKey 由阿拉套工作室独立设计开发，专注打造克制、顺手的中英俄三语输入与 AI 翻译体验。如果它帮你省下了不少时间，欢迎请作者喝杯咖啡 ☕"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(palette.textSecondary)
            setPadding(0, 0, 0, dp(10))
        }
        card.addView(intro)

        val qrPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(palette.inputBg)
                setStroke(dp(1), palette.inputBorder)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        val qrImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            layoutParams = LinearLayout.LayoutParams(dp(230), dp(310)).apply {
                topMargin = dp(4)
                bottomMargin = dp(8)
            }
        }

        val qrCaption = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(palette.textSecondary)
            gravity = Gravity.CENTER
            setPadding(dp(6), 0, dp(6), dp(8))
        }

        var activeQrAsset: String? = null
        var activeQrLabel = "微信赞赏码"

        val saveQrBtn = makeActionButton("保存赞赏码到相册（方便扫码）", primary = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            )
            setOnClickListener {
                val assetName = activeQrAsset
                if (assetName != null) {
                    saveAssetQrToGallery(assetName, activeQrLabel)
                } else {
                    Toast.makeText(this@SettingsActivity, "暂未内置收款码图片", Toast.LENGTH_SHORT).show()
                }
            }
        }

        qrPanel.addView(qrImage)
        qrPanel.addView(qrCaption)
        qrPanel.addView(saveQrBtn)

        fun showChannel(assetFile: String, label: String) {
            activeQrLabel = label
            val bmp = loadDonateQrBitmap(assetFile)
            qrPanel.visibility = View.VISIBLE
            if (bmp != null) {
                activeQrAsset = assetFile
                qrImage.visibility = View.VISIBLE
                qrImage.setImageBitmap(bmp)
                saveQrBtn.visibility = View.VISIBLE
                qrCaption.text = "$label · 点击下方按钮保存到相册后，打开对应 App 扫一扫即可，感谢支持！"
            } else {
                activeQrAsset = null
                qrImage.visibility = View.GONE
                saveQrBtn.visibility = View.GONE
                qrCaption.text = "尚未配置 $label 图片。\n开发打包前将图片放入 app/src/main/assets/$assetFile 即可自动展示。"
            }
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val wechatBtn = makeActionButton("☕ 微信赞赏", primary = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(8) }
            setOnClickListener { showChannel("donate_wechat.png", "微信赞赏码") }
        }

        val alipayBtn = makeActionButton("☕ 支付宝赞赏", primary = false).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            setOnClickListener { showChannel("donate_alipay.png", "支付宝收款码") }
        }

        btnRow.addView(wechatBtn)
        btnRow.addView(alipayBtn)
        card.addView(btnRow)
        card.addView(qrPanel)
        return card
    }

    private fun loadDonateQrBitmap(assetFile: String): Bitmap? {
        return try {
            assets.open(assetFile).use { BitmapFactory.decodeStream(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun saveAssetQrToGallery(assetFile: String, label: String) {
        val bmp = loadDonateQrBitmap(assetFile)
        if (bmp == null) {
            Toast.makeText(this, "未找到赞赏码图片", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val fileName = "LiteKey_${assetFile.substringBeforeLast('.')}_${System.currentTimeMillis()}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/LiteKey")
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法创建相册文件")
            contentResolver.openOutputStream(uri)?.use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            Toast.makeText(this, "已保存 $label 到相册（Pictures/LiteKey），打开扫码即可", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "保存失败：${e.message ?: "请直接截屏扫码"}", Toast.LENGTH_SHORT).show()
        }
    }

    // ==================== Logic ====================

    private fun loadProviderFields(provider: TranslationProvider) {
        providerHintView.text = provider.hint
        apiKeyInput.setText(prefs.getApiKey(provider))
        modelInput.setText(prefs.getModel(provider))
        baseUrlInput.setText(prefs.getBaseUrl(provider))
    }

    private fun saveCurrentProviderFields(silent: Boolean) {
        prefs.provider = selectedProvider
        prefs.setApiKey(selectedProvider, apiKeyInput.text?.toString().orEmpty())
        prefs.setModel(selectedProvider, modelInput.text?.toString().orEmpty())
        prefs.setBaseUrl(selectedProvider, baseUrlInput.text?.toString().orEmpty())
        if (::glossaryInput.isInitialized) {
            prefs.personalGlossary = glossaryInput.text?.toString().orEmpty()
        }
        if (!silent) {
            Toast.makeText(this, "已保存 ${selectedProvider.displayName} 配置", Toast.LENGTH_SHORT).show()
        }
    }

    private fun runApiLatencyTest() {
        saveCurrentProviderFields(silent = true)
        val config = ApiConfig(
            provider = selectedProvider,
            baseUrl = baseUrlInput.text?.toString()?.trim().orEmpty().ifEmpty { selectedProvider.defaultBaseUrl },
            model = modelInput.text?.toString()?.trim().orEmpty().ifEmpty { selectedProvider.defaultModel },
            apiKey = apiKeyInput.text?.toString()?.trim().orEmpty()
        )

        testBtn.isEnabled = false
        testResultView.visibility = View.VISIBLE
        styleBanner(testResultView, "#EEF2FF", "#1E40AF")
        testResultView.text = "正在测速并测试中→俄翻译..."

        uiScope.launch {
            try {
                val sampleZh = "你好，麻烦请问一下明天下午三点开会方便吗？"
                val result = translationEngine.translate(
                    sourceText = sampleZh,
                    direction = TranslationDirection.ZH_TO_RU,
                    tone = prefs.tone,
                    config = config,
                    personalGlossary = prefs.personalGlossary,
                    speakerGender = prefs.speakerGender,
                    listenerGender = prefs.listenerGender,
                    bypassCache = true
                )
                styleBanner(testResultView, "#ECFDF5", "#065F46")
                testResultView.text = "✅ 连接成功 · 耗时 ${result.latencyMs}ms（${config.model}）\n" +
                    "中文：$sampleZh\n" +
                    "俄语（${prefs.tone.shortLabel}）：${result.text}"
            } catch (e: TranslationException) {
                styleBanner(testResultView, "#FEF2F2", "#991B1B")
                testResultView.text = "❌ 测试失败：${e.message}"
            } finally {
                testBtn.isEnabled = true
            }
        }
    }

    private fun refreshImeEnableStatus() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val enabled = imm?.enabledInputMethodList?.any { it.packageName == packageName } == true
        val currentDefault = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()
        val isActive = currentDefault.startsWith("$packageName/")

        when {
            isActive -> {
                styleBanner(statusBadgeView, "#ECFDF5", "#065F46")
                statusBadgeView.text = "✅ 轻键已启用并设为当前输入法"
            }
            enabled -> {
                styleBanner(statusBadgeView, "#FFFBEB", "#92400E")
                statusBadgeView.text = "⚠️ 已在系统启用，请点右侧按钮「切换为轻键」"
            }
            else -> {
                styleBanner(statusBadgeView, "#FEF2F2", "#991B1B")
                statusBadgeView.text = "尚未启用：请先点「① 系统设置中启用」打开轻键开关"
            }
        }
    }

    // ==================== View Helpers ====================

    private fun makeCard(title: String): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(palette.cardBg)
            }
            elevation = dp(2).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }

        val header = TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.textPrimary)
            setPadding(0, 0, 0, dp(10))
        }
        card.addView(header)
        return card
    }

    private fun makeFieldLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(palette.textSecondary)
        setPadding(0, dp(6), 0, dp(4))
    }

    private fun makeEditText(hintText: String, isPassword: Boolean = false): EditText = EditText(this).apply {
        hint = hintText
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setSingleLine(true)
        inputType = if (isPassword) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        } else {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(9).toFloat()
            setColor(palette.inputBg)
            setStroke(dp(1), palette.inputBorder)
        }
    }

    private fun makeActionButton(label: String, primary: Boolean): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (primary) palette.accentText else palette.chipAccentSoftText)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(if (primary) palette.accentNormal else palette.chipAccentSoftBg)
        }
    }

    private fun makeSwitchRow(label: String, initial: Boolean, onToggle: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val tv = TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(palette.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val sw = Switch(this).apply {
            isChecked = initial
            setOnCheckedChangeListener { _, checked -> onToggle(checked) }
        }
        row.addView(tv)
        row.addView(sw)
        return row
    }

    private fun styleBanner(view: TextView, bgHex: String, textHex: String) {
        view.setTextColor(Color.parseColor(textHex))
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(9).toFloat()
            setColor(Color.parseColor(bgHex))
        }
    }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()

    companion object {
        private const val REQ_SMS_PERMISSION = 4001
    }
}
