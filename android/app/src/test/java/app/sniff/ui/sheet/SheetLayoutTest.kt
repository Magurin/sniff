package app.sniff.ui.sheet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetLayoutTest {
    @Test
    fun phonesAreCompactTabletsAreNot() {
        // 1080x2400 at 420 dpi: the screen where three red flags pushed "Buy anyway" off.
        assertTrue(sheetIsCompact(screenHeightDp = 914, fontScale = 1f))
        assertTrue(sheetIsCompact(screenHeightDp = 640, fontScale = 1f))
        assertFalse(sheetIsCompact(screenHeightDp = 1280, fontScale = 1f))
        assertFalse(sheetIsCompact(screenHeightDp = SHEET_TALL_DP, fontScale = 1f))
    }

    @Test
    fun largeFontsMakeATallScreenCompact() {
        assertFalse(sheetIsCompact(screenHeightDp = 1280, fontScale = 1.2f))
        assertTrue(sheetIsCompact(screenHeightDp = 1280, fontScale = 1.5f))
    }

    @Test
    fun compactShowsTwoRedFlags() {
        assertEquals(2, sheetFlagRows(compact = true))
        assertEquals(3, sheetFlagRows(compact = false))
    }
}
