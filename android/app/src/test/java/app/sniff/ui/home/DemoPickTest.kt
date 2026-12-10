package app.sniff.ui.home

import app.sniff.core.model.TokenListItem
import app.sniff.core.model.VerdictLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DemoPickTest {
    private val now: Instant = Instant.parse("2026-12-10T12:00:00Z")

    private fun token(
        mint: String,
        level: VerdictLevel?,
        liquidity: String? = "50000",
        change: String? = "12.5",
        createdHoursAgo: Long? = 6,
    ) = TokenListItem(
        mint = mint,
        name = "$mint token",
        symbol = mint,
        liquidityUsd = liquidity,
        priceChangeH24 = change,
        poolCreatedAt = createdHoursAgo?.let { now.minusSeconds(it * 3600).toString() },
        level = level,
    )

    @Test
    fun prefersADangerTokenThatIsStillTrading() {
        val dead = token("DEAD", VerdictLevel.DANGER, liquidity = "0", change = "-96.4")
        val caution = token("WARY", VerdictLevel.CAUTION)
        val live = token("LIVE", VerdictLevel.DANGER, liquidity = "193695", change = "2951.29", createdHoursAgo = 10)
        assertEquals("LIVE", DemoPick.pick(listOf(dead, caution, live), now)?.mint)
    }

    @Test
    fun stillTradingNeedsLiquidityNoCrashAndAYoungPool() {
        assertTrue(DemoPick.stillTrading(token("A", VerdictLevel.DANGER, liquidity = "20000", change = "-49.9", createdHoursAgo = 47), now))
        assertFalse("thin", DemoPick.stillTrading(token("A", VerdictLevel.DANGER, liquidity = "19999"), now))
        assertFalse("crashed", DemoPick.stillTrading(token("A", VerdictLevel.DANGER, change = "-50"), now))
        assertFalse("old pool", DemoPick.stillTrading(token("A", VerdictLevel.DANGER, createdHoursAgo = 48), now))
        assertFalse("unknown liquidity", DemoPick.stillTrading(token("A", VerdictLevel.DANGER, liquidity = null), now))
        assertFalse("unknown change", DemoPick.stillTrading(token("A", VerdictLevel.DANGER, change = "n/a"), now))
        assertFalse("unknown pool age", DemoPick.stillTrading(token("A", VerdictLevel.DANGER, createdHoursAgo = null), now))
        assertTrue("a slow phone clock still reads as young", DemoPick.stillTrading(token("A", VerdictLevel.DANGER, createdHoursAgo = -1), now))
    }

    @Test
    fun thenADangerTokenWithSomeLiquidity() {
        val dead = token("DEAD", VerdictLevel.DANGER, liquidity = "120", change = "-96")
        val old = token("OLD", VerdictLevel.DANGER, liquidity = "8000", createdHoursAgo = 200)
        val caution = token("WARY", VerdictLevel.CAUTION)
        assertEquals("OLD", DemoPick.pick(listOf(dead, caution, old), now)?.mint)
    }

    @Test
    fun aCrashedDangerTokenWithLiquidityDoesNotBeatCaution() {
        // The "new" list is pre-filtered to $10k of reserve: liquidity alone let a token at -95% lead.
        val crashed = token("CRASH", VerdictLevel.DANGER, liquidity = "12000", change = "-95", createdHoursAgo = 200)
        val caution = token("WARY", VerdictLevel.CAUTION)
        assertEquals("WARY", DemoPick.pick(listOf(crashed, caution), now)?.mint)
        val unknownChange = token("NOCH", VerdictLevel.DANGER, liquidity = "12000", change = null, createdHoursAgo = 200)
        assertEquals("an unknown change is not proof it still trades", "WARY", DemoPick.pick(listOf(unknownChange, caution), now)?.mint)
        assertEquals("still the last resort", "CRASH", DemoPick.pick(listOf(crashed), now)?.mint)
        assertFalse(DemoPick.notCrashed(crashed))
        assertTrue(DemoPick.notCrashed(token("OK", VerdictLevel.DANGER, change = "-49.9")))
    }

    @Test
    fun thenCautionThenAnyDanger() {
        val dead = token("DEAD", VerdictLevel.DANGER, liquidity = "0", change = "-96")
        val clean = token("FINE", VerdictLevel.NO_RED_FLAGS)
        val caution = token("WARY", VerdictLevel.CAUTION, liquidity = "100")
        assertEquals("WARY", DemoPick.pick(listOf(dead, clean, caution), now)?.mint)
        assertEquals("the old behaviour when nothing better is there", "DEAD", DemoPick.pick(listOf(clean, dead), now)?.mint)
        assertNull(DemoPick.pick(listOf(clean, token("NEW", null)), now))
        assertNull(DemoPick.pick(emptyList(), now))
    }

    @Test
    fun listOrderWithinATier() {
        val first = token("ONE", VerdictLevel.DANGER)
        val second = token("TWO", VerdictLevel.DANGER, liquidity = "900000")
        assertEquals("ONE", DemoPick.pick(listOf(first, second), now)?.mint)
    }
}
