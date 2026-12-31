package com.rubridge.ime.otp

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.rubridge.ime.prefs.ImePrefs

/**
 * Optional NotificationListenerService that extracts verification codes from SMS, Email,
 * Telegram, and banking app notifications (RAM-only, 5-minute TTL, zero persistence).
 */
class OtpNotificationListenerService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName) return
        val prefs = ImePrefs(this)
        if (!prefs.otpAutoDetectEnabled) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()

        val combined = listOf(title, bigText.ifEmpty { text })
            .filter { it.isNotBlank() }
            .joinToString(" ")

        val code = OtpExtractor.extractFromMessage(combined) ?: return
        OtpRepository.offer(code, "通知")
    }
}
