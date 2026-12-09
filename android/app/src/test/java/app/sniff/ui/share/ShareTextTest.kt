package app.sniff.ui.share

import app.sniff.capture.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTextTest {

    private val levels = listOf("danger", "caution", "no-red-flags", "unknown")

    @Test fun dangerMessage() {
        val v = Fixtures.verdict("danger")
        val lines = ShareText.message(v).lines()
        assertEquals("\$MFROG: Danger — Top 10 wallets hold 82% of supply (score 12/100)", lines[0])
        assertEquals("Mint: ${v.mint}", lines[1])
        assertEquals("Checked with Sniff: https://magurin.github.io/sniff/", lines[2])
        assertEquals("Data provided by CoinGecko", lines[3])
    }

    @Test fun everyLevelCarriesLinkAndAttributionAndNoForbiddenWords() {
        levels.forEach { name ->
            val v = Fixtures.verdict(name)
            val all = (ShareText.message(v) + ShareText.subject(v)).lowercase()
            assertTrue(name, ShareText.SITE_URL in ShareText.message(v))
            assertTrue(name, ShareText.ATTRIBUTION in ShareText.message(v))
            assertFalse(name, "safe" in all)
            assertFalse(name, "guaranteed" in all)
        }
    }

    @Test fun unknownHasNoScore() {
        val v = Fixtures.verdict("unknown")
        assertNull(ShareText.scoreLine(v))
        assertFalse("score" in ShareText.message(v).lines().first())
    }

    @Test fun emptySymbolFallsBackToShortMint() {
        val base = Fixtures.verdict("caution")
        val v = base.copy(token = base.token.copy(symbol = " "))
        assertTrue(ShareText.tokenLabel(v).contains("…"))
        assertTrue(ShareText.fileName(v).startsWith("sniff-"))
    }

    @Test fun fileNameIsPlainAscii() {
        val base = Fixtures.verdict("no-red-flags")
        val v = base.copy(token = base.token.copy(symbol = "\$WIF/🐶 x"))
        assertEquals("sniff-wifx-no-red-flags.png", ShareText.fileName(v))
        assertTrue(Regex("[a-z0-9.-]+").matches(ShareText.fileName(Fixtures.verdict("danger"))))
    }
}
