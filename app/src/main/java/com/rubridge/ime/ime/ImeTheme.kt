package com.rubridge.ime.ime

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import com.rubridge.ime.prefs.ThemeMode

data class ImePalette(
    val isDark: Boolean,
    val keyboardBg: Int,
    val keyNormal: Int,
    val keyPressed: Int,
    val funcNormal: Int,
    val funcPressed: Int,
    val accentNormal: Int,
    val accentPressed: Int,
    val accentText: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val toolbarBg: Int,
    val candidateBg: Int,
    val chipNeutralBg: Int,
    val chipNeutralText: Int,
    val chipAccentSoftBg: Int,
    val chipAccentSoftText: Int,
    val chipDangerBg: Int,
    val chipDangerText: Int,
    val chipInfoBg: Int,
    val chipInfoText: Int,
    val toneCasualBg: Int,
    val toneCasualText: Int,
    val tonePoliteBg: Int,
    val tonePoliteText: Int,
    val toneBusinessBg: Int,
    val toneBusinessText: Int,
    val statusBg: Int,
    val statusText: Int,
    val peekBg: Int,
    val peekText: Int,
    val peekOrigText: Int,
    val boxBg: Int,
    val divider: Int,
    val settingsBg: Int,
    val cardBg: Int,
    val inputBg: Int,
    val inputBorder: Int
)

object ImeTheme {

    val Light = ImePalette(
        isDark = false,
        keyboardBg = Color.parseColor("#E7ECF3"),
        keyNormal = Color.parseColor("#FFFFFF"),
        keyPressed = Color.parseColor("#D5E3FF"),
        funcNormal = Color.parseColor("#D5DDE9"),
        funcPressed = Color.parseColor("#BCC9DC"),
        accentNormal = Color.parseColor("#1E5EFF"),
        accentPressed = Color.parseColor("#1446C7"),
        accentText = Color.WHITE,
        textPrimary = Color.parseColor("#151A24"),
        textSecondary = Color.parseColor("#64748B"),
        toolbarBg = Color.parseColor("#EEF2F8"),
        candidateBg = Color.parseColor("#F5F8FC"),
        chipNeutralBg = Color.parseColor("#FFFFFF"),
        chipNeutralText = Color.parseColor("#1E293B"),
        chipAccentSoftBg = Color.parseColor("#E0ECFF"),
        chipAccentSoftText = Color.parseColor("#1546C7"),
        chipDangerBg = Color.parseColor("#FEE2E2"),
        chipDangerText = Color.parseColor("#B91C1C"),
        chipInfoBg = Color.parseColor("#E0F2FE"),
        chipInfoText = Color.parseColor("#0369A1"),
        toneCasualBg = Color.parseColor("#E8F7EE"),
        toneCasualText = Color.parseColor("#157347"),
        tonePoliteBg = Color.parseColor("#FFF3DC"),
        tonePoliteText = Color.parseColor("#9A5B00"),
        toneBusinessBg = Color.parseColor("#F0E9FF"),
        toneBusinessText = Color.parseColor("#5B21B6"),
        statusBg = Color.parseColor("#DDE9FF"),
        statusText = Color.parseColor("#1E46A0"),
        peekBg = Color.parseColor("#EAF4FF"),
        peekText = Color.parseColor("#11346E"),
        peekOrigText = Color.parseColor("#5A6C86"),
        boxBg = Color.parseColor("#F7FAFF"),
        divider = Color.parseColor("#DCE5F2"),
        settingsBg = Color.parseColor("#F4F6FA"),
        cardBg = Color.parseColor("#FFFFFF"),
        inputBg = Color.parseColor("#F8FAFC"),
        inputBorder = Color.parseColor("#CBD5E1")
    )

    val Dark = ImePalette(
        isDark = true,
        keyboardBg = Color.parseColor("#12161E"),
        keyNormal = Color.parseColor("#252B37"),
        keyPressed = Color.parseColor("#38496B"),
        funcNormal = Color.parseColor("#1B202B"),
        funcPressed = Color.parseColor("#2B3344"),
        accentNormal = Color.parseColor("#3B82F6"),
        accentPressed = Color.parseColor("#2563EB"),
        accentText = Color.WHITE,
        textPrimary = Color.parseColor("#F1F5F9"),
        textSecondary = Color.parseColor("#94A3B8"),
        toolbarBg = Color.parseColor("#171C26"),
        candidateBg = Color.parseColor("#191F2B"),
        chipNeutralBg = Color.parseColor("#262D3B"),
        chipNeutralText = Color.parseColor("#E2E8F0"),
        chipAccentSoftBg = Color.parseColor("#1E3358"),
        chipAccentSoftText = Color.parseColor("#93C5FD"),
        chipDangerBg = Color.parseColor("#3F1D24"),
        chipDangerText = Color.parseColor("#FCA5A5"),
        chipInfoBg = Color.parseColor("#16324A"),
        chipInfoText = Color.parseColor("#7DD3FC"),
        toneCasualBg = Color.parseColor("#143326"),
        toneCasualText = Color.parseColor("#6EE7B7"),
        tonePoliteBg = Color.parseColor("#3B2B12"),
        tonePoliteText = Color.parseColor("#FCD34D"),
        toneBusinessBg = Color.parseColor("#2C1E4A"),
        toneBusinessText = Color.parseColor("#C4B5FD"),
        statusBg = Color.parseColor("#1B2D4F"),
        statusText = Color.parseColor("#BFDBFE"),
        peekBg = Color.parseColor("#17263F"),
        peekText = Color.parseColor("#DBEAFE"),
        peekOrigText = Color.parseColor("#93A8C8"),
        boxBg = Color.parseColor("#181E2B"),
        divider = Color.parseColor("#2A3345"),
        settingsBg = Color.parseColor("#0F131A"),
        cardBg = Color.parseColor("#1A202C"),
        inputBg = Color.parseColor("#121721"),
        inputBorder = Color.parseColor("#334155")
    )

    fun resolve(context: Context, mode: ThemeMode): ImePalette {
        val isSystemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return resolveByFlag(mode, isSystemDark)
    }

    fun resolveByFlag(mode: ThemeMode, isSystemDark: Boolean): ImePalette {
        val useDark = when (mode) {
            ThemeMode.SYSTEM -> isSystemDark
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
        }
        return if (useDark) Dark else Light
    }
}
