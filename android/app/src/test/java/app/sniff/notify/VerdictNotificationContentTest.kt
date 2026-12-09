package app.sniff.notify

import app.sniff.capture.Fixtures
import app.sniff.core.model.VerdictLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerdictNotificationContentTest {

    @Test fun dangerTitleIsLevelAndHeadline() {
        val c = VerdictNotificationContent.of(Fixtures.verdict("danger"))
        assertEquals("Danger: Top 10 wallets hold 82% of supply", c.title)
        assertEquals("MFROG · Moon Frog", c.text)
    }

    @Test fun bigTextEndsWithAttributionAndListsMoreFlags() {
        val c = VerdictNotificationContent.of(Fixtures.verdict("danger"))
        val lines = c.bigText.lines()
        assertEquals("MFROG · Moon Frog", lines.first())
        assertEquals("Data: CoinGecko", lines.last())
        assertEquals(listOf("• Concentrated supply", "• Thin liquidity"), lines.drop(1).dropLast(1))
    }

    @Test fun everyLevelHasAttributionAndNoForbiddenWords() {
        listOf("danger", "caution", "no-red-flags", "unknown").forEach { name ->
            val c = VerdictNotificationContent.of(Fixtures.verdict(name))
            assertTrue(c.bigText.endsWith(VerdictNotificationContent.ATTRIBUTION))
            val all = (c.title + c.text + c.bigText).lowercase()
            assertFalse(name, "safe" in all)
            assertFalse(name, "guaranteed" in all)
        }
    }

    @Test fun levelLabels() {
        assertEquals("No red flags", VerdictNotificationContent.levelLabel(VerdictLevel.NO_RED_FLAGS))
        assertEquals("Caution", VerdictNotificationContent.levelLabel(VerdictLevel.CAUTION))
    }

    @Test fun emptySymbolFallsBackToShortAddress() {
        val base = Fixtures.verdict("unknown")
        val c = VerdictNotificationContent.of(base.copy(token = base.token.copy(symbol = "", name = "")))
        assertEquals(VerdictNotificationContent.shortAddress(base.mint), c.text)
        assertTrue(c.text.contains("…"))
    }

    @Test fun headlineEqualToLabelNotRepeated() {
        val base = Fixtures.verdict("unknown")
        val c = VerdictNotificationContent.of(base.copy(verdict = base.verdict.copy(headline = "Unknown")))
        assertEquals("Unknown", c.title)
    }

    @Test fun muteLabelNamesTheAppAndStaysShort() {
        assertEquals("Mute Telegram", VerdictNotificationContent.muteLabel("Telegram"))
        assertEquals("Mute app", VerdictNotificationContent.muteLabel("  "))
        val long = VerdictNotificationContent.muteLabel("A very long messenger name indeed")
        assertTrue(long, long.length <= "Mute ".length + 16)
        assertTrue(long.endsWith("…"))
    }

    @Test fun mutedToastSaysHowToUndo() {
        val toast = VerdictNotificationContent.mutedToast("Discord")
        assertTrue(toast.contains("Discord"))
        assertTrue(toast.contains("Settings"))
        assertFalse("safe" in toast.lowercase())
    }
}
