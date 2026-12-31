package com.rubridge.ime.clipboard

import org.json.JSONArray
import org.json.JSONObject

data class ClipboardEntry(
    val id: Long,
    val text: String,
    val pinned: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Pure-Kotlin clipboard history manager with deduplication, pinning, max capacity cap,
 * and JSON serialization for local-only persistence.
 */
class ClipboardHistoryStore(private val maxEntries: Int = 20) {

    private val entries = ArrayList<ClipboardEntry>()
    private var nextId: Long = 1L

    fun loadFromJson(rawJson: String?) {
        entries.clear()
        if (rawJson.isNullOrBlank()) return
        try {
            val arr = JSONArray(rawJson)
            var maxSeenId = 0L
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val text = obj.optString("text", "")
                if (text.isBlank()) continue
                val id = obj.optLong("id", (i + 1).toLong())
                val pinned = obj.optBoolean("pinned", false)
                val ts = obj.optLong("ts", System.currentTimeMillis())
                entries.add(ClipboardEntry(id = id, text = text, pinned = pinned, timestampMs = ts))
                if (id > maxSeenId) maxSeenId = id
            }
            nextId = maxSeenId + 1L
            sortAndTrim()
        } catch (_: Exception) {
            // Ignore malformed cache safely
        }
    }

    fun toJson(): String {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("text", e.text)
                    put("pinned", e.pinned)
                    put("ts", e.timestampMs)
                }
            )
        }
        return arr.toString()
    }

    fun getAll(): List<ClipboardEntry> = entries.toList()

    fun add(rawText: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val text = rawText.trim()
        if (text.isEmpty() || text.length > 2000) return false

        val existingIdx = entries.indexOfFirst { it.text == text }
        if (existingIdx >= 0) {
            val old = entries.removeAt(existingIdx)
            entries.add(0, old.copy(timestampMs = nowMs))
        } else {
            entries.add(0, ClipboardEntry(id = nextId++, text = text, pinned = false, timestampMs = nowMs))
        }
        sortAndTrim()
        return true
    }

    fun togglePin(id: Long): Boolean {
        val idx = entries.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val item = entries[idx]
        entries[idx] = item.copy(pinned = !item.pinned)
        sortAndTrim()
        return true
    }

    fun remove(id: Long): Boolean {
        return entries.removeAll { it.id == id }
    }

    fun clearUnpinned(): Int {
        val before = entries.size
        entries.removeAll { !it.pinned }
        return before - entries.size
    }

    private fun sortAndTrim() {
        entries.sortWith(compareByDescending<ClipboardEntry> { it.pinned }.thenByDescending { it.timestampMs })
        // Never evict pinned entries unless total pinned itself exceeds maxEntries
        while (entries.size > maxEntries) {
            val lastUnpinned = entries.indexOfLast { !it.pinned }
            if (lastUnpinned >= 0) {
                entries.removeAt(lastUnpinned)
            } else {
                entries.removeAt(entries.lastIndex)
            }
        }
    }
}
