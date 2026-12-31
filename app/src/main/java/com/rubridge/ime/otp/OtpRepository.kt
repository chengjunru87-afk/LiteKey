package com.rubridge.ime.otp

import java.util.Collections

data class ActiveOtp(
    val code: String,
    val sourceLabel: String,
    val timestampMs: Long
)

/**
 * In-memory ONLY verification code holder.
 * - Never persisted to disk
 * - Auto-expires after 5 minutes
 * - Remembers recently consumed/dismissed codes in memory so inbox scans never re-pop used codes
 */
object OtpRepository {

    private const val TTL_MS = 5 * 60 * 1000L

    @Volatile
    private var current: ActiveOtp? = null

    private val dismissedCodes = Collections.synchronizedSet(LinkedHashSet<String>())

    @Volatile
    var onOtpUpdated: (() -> Unit)? = null

    fun offer(code: String, sourceLabel: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val clean = code.trim()
        if (clean.isEmpty()) return false
        if (dismissedCodes.contains(clean)) return false
        val prev = current
        if (prev != null && prev.code == clean && nowMs - prev.timestampMs < TTL_MS) {
            return false
        }
        current = ActiveOtp(clean, sourceLabel, nowMs)
        onOtpUpdated?.invoke()
        return true
    }

    fun getActive(nowMs: Long = System.currentTimeMillis()): ActiveOtp? {
        val item = current ?: return null
        if (nowMs - item.timestampMs > TTL_MS) {
            current = null
            return null
        }
        return item
    }

    fun consumeOrDismiss(code: String) {
        dismissedCodes.add(code)
        if (dismissedCodes.size > 40) {
            val iter = dismissedCodes.iterator()
            if (iter.hasNext()) {
                iter.next()
                iter.remove()
            }
        }
        if (current?.code == code) {
            current = null
            onOtpUpdated?.invoke()
        }
    }

    fun resetForTest() {
        current = null
        dismissedCodes.clear()
        onOtpUpdated = null
    }
}
