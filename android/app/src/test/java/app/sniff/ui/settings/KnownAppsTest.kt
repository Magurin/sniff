package app.sniff.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class KnownAppsTest {
    @Test
    fun knownPackagesReadAsAppNames() {
        assertEquals("Telegram", KnownApps.label("org.telegram.messenger"))
        assertEquals("Samsung Internet", KnownApps.label("com.sec.android.app.sbrowser"))
        assertEquals("ADB shell", KnownApps.label(KnownApps.ADB_SHELL))
        KnownApps.listed(emptySet()).forEach { pkg ->
            assertFalse("$pkg shows a name, not its package id", KnownApps.label(pkg).contains('.'))
        }
    }

    @Test
    fun foldedListSummary() {
        assertEquals("12 of 13 apps on", KnownApps.summary(12, 13))
        assertEquals("All 13 apps on", KnownApps.summary(13, 13))
        assertEquals("No apps on", KnownApps.summary(0, 13))
    }
}
