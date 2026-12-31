package com.rubridge.ime.otp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.rubridge.ime.prefs.ImePrefs

/**
 * Captures incoming SMS verification codes in real time when the user opts into SMS OTP detection.
 * Codes are held in RAM only for 5 minutes and never saved to disk or sent over the network.
 */
class SmsOtpReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val prefs = ImePrefs(context)
        if (!prefs.otpAutoDetectEnabled) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return

        val fullBody = buildString {
            messages.forEach { msg ->
                append(msg.displayMessageBody ?: msg.messageBody ?: "")
            }
        }
        val code = OtpExtractor.extractFromMessage(fullBody) ?: return
        OtpRepository.offer(code, "短信")
    }
}
