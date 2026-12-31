package com.rubridge.ime.clipboard

import com.rubridge.ime.ime.ImeTheme
import com.rubridge.ime.prefs.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardAndThemeTest {

    @Test
    fun clipboardDeduplicatesPinsAndPersists() {
        val store = ClipboardHistoryStore(maxEntries = 3)
        store.add("第一条", nowMs = 100)
        store.add("第二条", nowMs = 200)
        store.add("第三条", nowMs = 300)

        // Pin the oldest item
        val firstId = store.getAll().first { it.text == "第一条" }.id
        assertTrue(store.togglePin(firstId))
        assertEquals("第一条", store.getAll().first().text)

        // Adding a 4th item should evict the oldest UNPINNED item ("第二条"), keeping pinned "第一条"
        store.add("第四条", nowMs = 400)
        val texts = store.getAll().map { it.text }
        assertEquals(listOf("第一条", "第四条", "第三条"), texts)

        // Duplicate text moves to top without duplicating
        store.add("第三条", nowMs = 500)
        assertEquals(listOf("第一条", "第三条", "第四条"), store.getAll().map { it.text })

        // Round-trip JSON serialization
        val json = store.toJson()
        val restored = ClipboardHistoryStore(maxEntries = 3)
        restored.loadFromJson(json)
        assertEquals(listOf("第一条", "第三条", "第四条"), restored.getAll().map { it.text })
        assertTrue(restored.getAll().first().pinned)

        // Clear unpinned keeps pinned items intact
        assertEquals(2, restored.clearUnpinned())
        assertEquals(listOf("第一条"), restored.getAll().map { it.text })
    }

    @Test
    fun themeModeFollowsSystemOrOverrides() {
        assertTrue(ImeTheme.resolveByFlag(ThemeMode.SYSTEM, isSystemDark = true).isDark)
        assertFalse(ImeTheme.resolveByFlag(ThemeMode.SYSTEM, isSystemDark = false).isDark)
        assertTrue(ImeTheme.resolveByFlag(ThemeMode.DARK, isSystemDark = false).isDark)
        assertFalse(ImeTheme.resolveByFlag(ThemeMode.LIGHT, isSystemDark = true).isDark)
    }
}
