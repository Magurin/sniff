package app.sniff.data

import app.sniff.core.model.SniffJson
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The embedded fixtures used by previews and the debug demo must match contracts/fixtures. */
class FixturesInSyncTest {
    private val dir = File(checkNotNull(System.getProperty("sniff.contractsDir")), "fixtures")

    private fun file(name: String) = SniffJson.decodeFromString(VerdictResponse.serializer(), File(dir, name).readText())

    @Test
    fun embeddedFixturesEqualContractFiles() {
        assertEquals(file("verdict-danger.json"), Fixtures.danger)
        assertEquals(file("verdict-caution.json"), Fixtures.caution)
        assertEquals(file("verdict-no-red-flags.json"), Fixtures.noRedFlags)
        assertEquals(file("verdict-unknown.json"), Fixtures.unknown)
    }

    @Test
    fun syntheticDetailDataIsConsistent() {
        Fixtures.all.forEach { v ->
            val chart = Fixtures.chart(v)
            if (v.verdict.level == VerdictLevel.UNKNOWN) {
                assertTrue(chart.candles.isEmpty())
            } else {
                assertTrue(chart.candles.size in 2..200)
                // The last close matches the verdict's price.
                assertEquals(v.market.priceUsd!!.toDouble(), chart.candles.last().close.toDouble(), v.market.priceUsd!!.toDouble() * 1e-6)
                assertTrue(chart.candles.zipWithNext().all { (a, b) -> a.timeSec < b.timeSec })
            }
            assertEquals(v.mint, Fixtures.holders(v).mint)
            assertEquals(v.mint, Fixtures.activity(v).mint)
            assertEquals(v, Fixtures.verdictFor(v.mint))
        }
        assertEquals(Fixtures.danger, Fixtures.verdictFor(Fixtures.danger.market.mainPool!!.address))
    }
}
