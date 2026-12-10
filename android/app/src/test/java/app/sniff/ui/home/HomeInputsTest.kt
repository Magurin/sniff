package app.sniff.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeInputsTest {
    private val bonk = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"

    @Test
    fun addressesAndLinksAreChecked() {
        assertEquals(HomeQuery.Check(bonk), AddressInput.route(bonk))
        assertEquals(HomeQuery.Check(bonk), AddressInput.route("  https://pump.fun/coin/$bonk "))
        assertEquals(HomeQuery.Check(bonk), AddressInput.route("CA: $bonk ape"))
    }

    @Test
    fun tickersAndNamesGoToSearch() {
        assertEquals(HomeQuery.Search("bonk"), AddressInput.route("bonk"))
        assertEquals(HomeQuery.Search("WIF"), AddressInput.route(" \$WIF "))
        assertEquals(HomeQuery.Search("dog wif hat"), AddressInput.route("dog wif hat"))
        assertEquals(HomeQuery.Search("JUP"), AddressInput.route("JUP"))
        val long = "a".repeat(10) + " " + "b".repeat(80)
        assertEquals("capped like the backend's q", 64, (AddressInput.route(long) as HomeQuery.Search).query.length)
    }

    @Test
    fun badInputExplainsItself() {
        assertTrue(AddressInput.route("") is HomeQuery.Invalid)
        assertTrue(AddressInput.route("   ") is HomeQuery.Invalid)
        assertTrue("one character", AddressInput.route("b") is HomeQuery.Invalid)
        assertTrue("just a dollar sign and a letter", AddressInput.route("\$b") is HomeQuery.Invalid)
        val link = AddressInput.route("https://dexscreener.com/solana")
        assertTrue(link is HomeQuery.Invalid)
        assertTrue((link as HomeQuery.Invalid).message.contains("link"))
        assertTrue(AddressInput.route("pump.fun/board") is HomeQuery.Invalid)
        val cut = AddressInput.route(bonk.take(31))
        assertTrue("a cut-off address is not a ticker", cut is HomeQuery.Invalid)
        listOf("", "b", "https://x.com/", bonk.take(31)).forEach { input ->
            val message = (AddressInput.route(input) as HomeQuery.Invalid).message.lowercase()
            assertFalse(input, "safe" in message)
        }
    }

    @Test
    fun chatAlertsOnListsTheApps() {
        val s = ChatAlertStatus.of(true, true, true, listOf("Telegram", "Telegram (direct)", "Telegram X", "X", "Discord", "WhatsApp", "Signal"))
        assertTrue(s.on)
        assertNull(s.missing)
        assertEquals("Chat alerts on · Telegram, X, Discord +2", s.text)
        assertEquals("Chat alerts on · Telegram, X", ChatAlertStatus.of(true, true, true, listOf("Telegram", "X")).text)
    }

    @Test
    fun chatAlertsOffSaysWhatIsMissingFirst() {
        fun missing(listener: Boolean, capture: Boolean, post: Boolean, apps: List<String> = listOf("X")) =
            ChatAlertStatus.of(listener, capture, post, apps).missing
        assertEquals(ChatAlertStatus.Missing.NOTIFICATION_ACCESS, missing(false, false, false))
        assertEquals(ChatAlertStatus.Missing.CAPTURE_SWITCH, missing(true, false, false))
        assertEquals(ChatAlertStatus.Missing.POST_NOTIFICATIONS, missing(true, true, false))
        assertEquals(ChatAlertStatus.Missing.NO_APPS, missing(true, true, true, emptyList()))
        val off = ChatAlertStatus.of(false, true, true, listOf("X"))
        assertFalse(off.on)
        assertEquals("Chat alerts off", off.text)
        assertEquals("Turn on", ChatAlertStatus.TURN_ON)
    }

    @Test
    fun clipboardOfferOnlyForAFreshUnhandledTextClip() {
        val now = 10_000_000L
        val fresh = now - 60_000
        assertTrue(ClipboardOffer.shouldOffer(hasText = true, sensitive = false, clipTimestamp = fresh, now = now, handledTimestamp = 0))
        assertFalse("already checked or dismissed", ClipboardOffer.shouldOffer(true, false, fresh, now, handledTimestamp = fresh))
        assertTrue("a newer clip than the handled one", ClipboardOffer.shouldOffer(true, false, fresh, now, handledTimestamp = fresh - 1))
        assertFalse("not text", ClipboardOffer.shouldOffer(false, false, fresh, now, 0))
        assertFalse("marked sensitive (a password manager)", ClipboardOffer.shouldOffer(true, true, fresh, now, 0))
        assertFalse("too old", ClipboardOffer.shouldOffer(true, false, now - ClipboardOffer.MAX_AGE_MS - 1, now, 0))
        assertFalse("unknown time", ClipboardOffer.shouldOffer(true, false, 0, now, 0))
    }

    @Test
    fun demoTextMatchesWhetherTheAlertPopsUp() {
        assertTrue(demoNotifiedText(app.sniff.core.model.VerdictLevel.DANGER).contains("pops up"))
        assertTrue(demoNotifiedText(app.sniff.core.model.VerdictLevel.NO_RED_FLAGS).contains("Swipe down"))
    }
}
