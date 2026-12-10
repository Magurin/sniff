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
        assertEquals("\$MFROG: Danger — Top 10 wallets hold 82% of supply (4 red flags)", lines[0])
        assertEquals("Mint: ${v.mint}", lines[1])
        assertEquals("Checked 9 Dec 2026, 11:28 UTC", lines[2])
        assertEquals("Checked with Sniff: https://magurin.github.io/sniff/", lines[3])
        assertEquals("Data provided by CoinGecko", lines[4])
    }

    @Test fun noRedFlagsCountsChecksPassed() {
        val v = Fixtures.verdict("no-red-flags")
        assertEquals("4 checks run", ShareText.countLine(v))
        assertTrue(ShareText.message(v).lines().first().endsWith("(4 checks run)"))
    }

    @Test fun countIsNotRepeatedWhenTheHeadlineSaysIt() {
        val base = Fixtures.verdict("no-red-flags")
        val v = base.copy(verdict = base.verdict.copy(headline = "No red flags in 4 checks"))
        assertNull(ShareText.countLine(v))
        assertEquals("\$${v.token.symbol}: No red flags — No red flags in 4 checks", ShareText.message(v).lines().first())
    }

    @Test fun statsRowAgesThePoolAgainstAsOf() {
        val v = Fixtures.verdict("danger")
        val stats = ShareText.stats(v).toMap()
        assertEquals(listOf("Liquidity", "Sell \$1k", "Pool age"), ShareText.stats(v).map { it.first })
        assertEquals("−28.4%", stats["Sell \$1k"])
        assertEquals("47m", stats["Pool age"])
        assertEquals(listOf("—", "—", "—"), ShareText.stats(Fixtures.verdict("unknown")).map { it.second })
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

    @Test fun unknownHasNoCount() {
        val v = Fixtures.verdict("unknown")
        assertNull(ShareText.countLine(v))
        assertFalse("(" in ShareText.message(v).lines().first())
        assertFalse("score" in ShareText.message(v))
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
