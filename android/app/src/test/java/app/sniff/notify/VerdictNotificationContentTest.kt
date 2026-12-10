package app.sniff.notify

import app.sniff.capture.Fixtures
import app.sniff.core.model.ExitCost
import app.sniff.core.model.Severity
import app.sniff.core.model.Signal
import app.sniff.core.model.SignalIds
import app.sniff.core.model.VerdictLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VerdictNotificationContentTest {

    @Test fun titleIsLevelAndTickerTextIsHeadline() {
        val c = VerdictNotificationContent.of(Fixtures.verdict("danger"))
        assertEquals("Danger · \$MFROG", c.title)
        assertFalse("no double colon", c.title.contains(":"))
        assertEquals("Top 10 wallets hold 82% of supply", c.text)
    }

    @Test fun bigTextHasHeadlineExitCostFlagsAndSource() {
        val c = VerdictNotificationContent.of(Fixtures.verdict("danger"), sourceLabel = "Telegram")
        assertEquals(
            listOf(
                "Top 10 wallets hold 82% of supply",
                "Selling \$1k costs ~28%",
                // "Concentrated supply" is the flag the headline already states (82%).
                "• Thin liquidity",
                "• Brand-new pool",
                "From Telegram · Data: CoinGecko",
            ),
            c.bigText.lines(),
        )
    }

    private fun flag(id: String, severity: Severity, title: String, value: String? = null) =
        Signal(id = id, severity = severity, title = title, detail = "", value = value, source = "tokens/{mint}")

    private val fewSellers = Fixtures.verdict("danger").let { base ->
        base.copy(
            verdict = base.verdict.copy(headline = "1,970 buyers but only 26 sellers in 24h"),
            signals = listOf(
                flag(SignalIds.DEV_SHARE, Severity.DANGER, "Creator holds a large stake", "31%"),
                flag(SignalIds.FEW_SELLERS, Severity.DANGER, "Few sellers", "26/1,970"),
                flag(SignalIds.GT_SCORE, Severity.WARN, "Low trust score", "38"),
                flag(SignalIds.POOL_AGE, Severity.WARN, "Young pool", "9h"),
            ),
            exit = ExitCost(),
        )
    }

    @Test fun bulletsSkipTheFlagTheHeadlineIsAbout() {
        // Neither the title nor the value of "Few sellers" appears in the headline word for word.
        val c = VerdictNotificationContent.of(fewSellers, sourceLabel = "Telegram")
        assertEquals(
            listOf(
                "1,970 buyers but only 26 sellers in 24h",
                "• Creator holds a large stake",
                "• Low trust score",
                "From Telegram · Data: CoinGecko",
            ),
            c.bigText.lines(),
        )
    }

    @Test fun partialVerdictKeepsItsFirstTwoFlags() {
        val partial = fewSellers.copy(
            verdict = fewSellers.verdict.copy(partial = true, headline = "Some checks could not run right now"),
        )
        assertEquals(
            listOf(
                "Some checks could not run right now",
                "• Creator holds a large stake",
                "• Few sellers",
                "Data: CoinGecko",
            ),
            VerdictNotificationContent.of(partial).bigText.lines(),
        )
    }

    @Test fun attributionAppearsOnceAndOnlyInTheExpandedText() {
        listOf("danger", "caution", "no-red-flags", "unknown").forEach { name ->
            listOf("Discord", null).forEach { source ->
                val c = VerdictNotificationContent.of(Fixtures.verdict(name), source)
                val all = listOf(c.title, c.text, c.bigText).joinToString("\n")
                assertEquals(name, 1, Regex("CoinGecko").findAll(all).count())
                assertTrue(name, c.bigText.lines().last().endsWith(VerdictNotificationContent.ATTRIBUTION))
                // The collapsed heads-up shows only "<Level> · $SYM" and the headline.
                assertFalse(name, c.title.contains("CoinGecko"))
                assertFalse(name, c.text.contains("CoinGecko"))
            }
        }
    }

    @Test fun noForbiddenWords() {
        listOf("danger", "caution", "no-red-flags", "unknown").forEach { name ->
            val c = VerdictNotificationContent.of(Fixtures.verdict(name), "X")
            val all = (c.title + c.text + c.bigText).lowercase()
            assertFalse(name, "safe" in all)
            assertFalse(name, "guaranteed" in all)
        }
    }

    @Test fun exitCostSentence() {
        assertEquals("Selling \$1k costs ~28%", VerdictNotificationContent.exitCostSentence("28.4"))
        assertEquals("Selling \$1k costs ~4.8%", VerdictNotificationContent.exitCostSentence("4.8"))
        assertEquals("Selling \$1k costs ~2%", VerdictNotificationContent.exitCostSentence("2.0"))
        assertNull("liquid token: no line", VerdictNotificationContent.exitCostSentence("0.05"))
        assertNull(VerdictNotificationContent.exitCostSentence(null))
        assertNull(VerdictNotificationContent.exitCostSentence("n/a"))
        val calm = VerdictNotificationContent.of(Fixtures.verdict("no-red-flags"))
        assertFalse(calm.bigText.contains("Selling"))
    }

    @Test fun levelLabels() {
        assertEquals("No red flags", VerdictNotificationContent.levelLabel(VerdictLevel.NO_RED_FLAGS))
        assertEquals("Caution", VerdictNotificationContent.levelLabel(VerdictLevel.CAUTION))
    }

    @Test fun unusableSymbolFallsBackToShortAddress() {
        val base = Fixtures.verdict("unknown") // symbol "?"
        val c = VerdictNotificationContent.of(base)
        assertEquals("Unknown · " + VerdictNotificationContent.shortAddress(base.mint), c.title)
        val blank = VerdictNotificationContent.of(base.copy(token = base.token.copy(symbol = "", name = "")))
        assertTrue(blank.title.contains("…"))
        val dollar = VerdictNotificationContent.of(base.copy(token = base.token.copy(symbol = "\$WIF")))
        assertEquals("no double dollar", "Unknown · \$WIF", dollar.title)
    }

    @Test fun missingHeadlineUsesTheTokenLine() {
        val base = Fixtures.verdict("danger")
        val c = VerdictNotificationContent.of(base.copy(verdict = base.verdict.copy(headline = "Danger")))
        assertEquals("MFROG · Moon Frog", c.text)
        assertTrue(c.bigText.startsWith("MFROG · Moon Frog"))
    }

    @Test fun noSourceLineWithoutASource() {
        val c = VerdictNotificationContent.of(Fixtures.verdict("caution"))
        assertFalse(c.bigText.contains("From "))
        assertEquals("FDV is 77x the pool liquidity", c.bigText.lines().first())
        assertEquals(VerdictNotificationContent.ATTRIBUTION, c.bigText.lines().last())
    }

    @Test fun muteLabelNamesTheAppAndStaysShort() {
        assertEquals("Mute Telegram", VerdictNotificationContent.muteLabel("Telegram"))
        assertEquals("Mute app", VerdictNotificationContent.muteLabel("  "))
        val long = VerdictNotificationContent.muteLabel("A very long messenger name indeed")
        assertTrue(long, long.length <= "Mute ".length + 16)
        assertTrue(long.endsWith("…"))
    }

    @Test fun actionVocabulary() {
        assertEquals("Full report", VerdictNotificationContent.ACTION_FULL_REPORT)
        assertEquals("Vote", VerdictNotificationContent.ACTION_VOTE)
    }

    @Test fun summaryTitle() {
        assertEquals("1 token alert", VerdictNotificationContent.summaryTitle(1))
        assertEquals("3 token alerts", VerdictNotificationContent.summaryTitle(3))
    }

    @Test fun riskyLevelsGetTheirOwnChannels() {
        val ids = VerdictLevel.entries.map { VerdictNotifier.channelIdFor(it) }
        assertEquals("one channel per level", ids.size, ids.toSet().size)
        assertNotEquals("Danger moved off the v0.2.0 channel", VerdictNotifier.WATCH_DANGER_CHANNEL, VerdictNotifier.channelIdFor(VerdictLevel.DANGER))
        assertNotEquals(VerdictNotifier.WATCH_CAUTION_CHANNEL, VerdictNotifier.channelIdFor(VerdictLevel.CAUTION))
    }

    @Test fun mutedToastSaysHowToUndo() {
        val toast = VerdictNotificationContent.mutedToast("Discord")
        assertTrue(toast.contains("Discord"))
        assertTrue(toast.contains("Settings"))
        assertFalse("safe" in toast.lowercase())
    }
}
