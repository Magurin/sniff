package app.sniff.core.model

import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ContractFixturesTest {

    private val fixtures: File =
        File(checkNotNull(System.getProperty("sniff.contractsDir")) { "sniff.contractsDir not set" }, "fixtures")

    private fun load(name: String): VerdictResponse =
        SniffJson.decodeFromString<VerdictResponse>(File(fixtures, name).readText())

    @Test
    fun allVerdictFixturesDecode() {
        val files = fixtures.listFiles { f -> f.name.startsWith("verdict-") && f.name.endsWith(".json") }.orEmpty()
        assertEquals("expected four verdict fixtures", 4, files.size)
        val levels = files.map { load(it.name).verdict.level }.toSet()
        assertEquals(VerdictLevel.entries.toSet(), levels)
    }

    @Test
    fun dangerFixtureFields() {
        val v = load("verdict-danger.json")
        assertEquals(VerdictLevel.DANGER, v.verdict.level)
        assertEquals(Depth.FULL, v.verdict.depth)
        assertEquals(ResolvedFrom.TOKEN, v.resolvedFrom)
        assertEquals(SignalIds.TOP10_SHARE, v.signals.first().id)
        assertEquals(Severity.DANGER, v.signals.first().severity)
        assertNull(v.signals.last().value)
        assertEquals("28.4", v.exit.impactPct1000)
        assertEquals("Data provided by CoinGecko", v.attribution.text)
        assertNotNull(v.market.mainPool)
    }

    @Test
    fun unknownFixtureHasNullMarket() {
        val v = load("verdict-unknown.json")
        assertEquals(VerdictLevel.UNKNOWN, v.verdict.level)
        assertNull(v.market.priceUsd)
        assertNull(v.market.mainPool)
    }

    @Test
    fun verdictRoundTrips() {
        val v = load("verdict-caution.json")
        assertEquals(v, SniffJson.decodeFromString<VerdictResponse>(SniffJson.encodeToString(v)))
    }

    @Test
    fun noFixtureSaysSafe() {
        fixtures.listFiles().orEmpty().forEach { f ->
            val text = f.readText().lowercase()
            assertFalse("${f.name} contains 'safe'", Regex("\bsafe\b").containsMatchIn(text))
            assertFalse("${f.name} contains 'guaranteed'", text.contains("guaranteed"))
        }
    }

    @Test
    fun unknownKeysAndSignalIdsAreTolerated() {
        val json = """
            {"id":"brand_new_signal","severity":"info","title":"t","detail":"d","source":"s","extra":1}
        """.trimIndent()
        val signal = SniffJson.decodeFromString<Signal>(json)
        assertEquals("brand_new_signal", signal.id)
        assertNull(signal.value)
    }

    @Test
    fun errorBodyDecodes() {
        val body = SniffJson.decodeFromString<ApiErrorBody>(
            """{ "error": { "code": "RATE_LIMITED", "message": "Slow down" } }""",
        )
        assertEquals(ApiErrorCode.RATE_LIMITED, body.error.code)
    }

    @Test
    fun chartTuplesDecode() {
        val chart = SniffJson.decodeFromString<ChartResponse>(
            """
            {"mint":"m","pool":"p","tf":"hour",
             "candles":[[1765276800,"1.0","1.2","0.9","1.1","5400.5"],[1765280400,"1.1","1.3","1.0","1.25","100"]],
             "attribution":{"text":"Data provided by CoinGecko","url":"https://www.coingecko.com"}}
            """.trimIndent(),
        )
        assertEquals(ChartTimeframe.HOUR, chart.tf)
        assertEquals(Candle(1765276800, "1.0", "1.2", "0.9", "1.1", "5400.5"), chart.candles.first())
        assertEquals(chart, SniffJson.decodeFromString<ChartResponse>(SniffJson.encodeToString(chart)))
    }

    @Test
    fun holdersDecode() {
        val holders = SniffJson.decodeFromString<HoldersResponse>(
            """
            {"mint":"m","count":1234,"distribution":{"top10":"41.2","11_20":"8.1","21_40":"6.0","rest":"44.7"},
             "top":[{"rank":1,"address":"a","label":null,"percentage":"12.5","valueUsd":"1000","unrealizedPnlUsd":null}],
             "trend7d":[[1765276800,1200],[1765363200,1234]],
             "attribution":{"text":"Data provided by CoinGecko","url":"https://www.coingecko.com"}}
            """.trimIndent(),
        )
        assertEquals("8.1", holders.distribution?.rank11to20)
        assertEquals(HolderCountPoint(1765363200, 1234), holders.trend7d.last())
    }

    @Test
    fun voteMessageMatchesContract() {
        val text = VoteMessage.build("MintX", Vote.SCAM, "abcd", "2026-12-09T12:00:00Z")
        assertEquals("Sniff vote\nmint: MintX\nvote: scam\nnonce: abcd\nissued: 2026-12-09T12:00:00Z", text)
        assertTrue(!text.endsWith("\n"))
    }

    @Test
    fun flagRequestEncodesVoteLowercase() {
        val json = SniffJson.encodeToString(FlagRequest("m", Vote.LEGIT, "w", "msg", "sig"))
        assertTrue(json, json.contains("\"vote\":\"legit\""))
    }
}
