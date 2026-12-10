package app.sniff.core.model

import app.sniff.watch.WatchedToken
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Contract: clients must tolerate unknown enum values. A newer backend must not break decoding. */
class LenientDecodingTest {

    private val fixtures: File =
        File(checkNotNull(System.getProperty("sniff.contractsDir")) { "sniff.contractsDir not set" }, "fixtures")

    private fun dangerJson(): String = File(fixtures, "verdict-danger.json").readText()

    @Test
    fun unknownSeverityLevelDepthAndResolutionDecode() {
        val json = dangerJson()
            .replaceFirst("\"severity\": \"danger\"", "\"severity\": \"critical\"")
            .replaceFirst("\"severity\":\"danger\"", "\"severity\":\"critical\"")
            .replace(Regex("\"level\"\\s*:\\s*\"DANGER\""), "\"level\": \"NEW_LEVEL\"")
            .replace(Regex("\"depth\"\\s*:\\s*\"full\""), "\"depth\": \"deep\"")
            .replace(Regex("\"resolvedFrom\"\\s*:\\s*\"token\""), "\"resolvedFrom\": \"vault\"")
        assertTrue("fixture edited", json.contains("critical") && json.contains("NEW_LEVEL") && json.contains("deep") && json.contains("vault"))

        val v = SniffJson.decodeFromString(VerdictResponse.serializer(), json)
        assertEquals(VerdictLevel.UNKNOWN, v.verdict.level)
        assertEquals(Depth.FAST, v.verdict.depth)
        assertEquals(ResolvedFrom.TOKEN, v.resolvedFrom)
        // The signal with the unknown severity stays, as a note.
        assertEquals(SignalIds.TOP10_SHARE, v.signals.first().id)
        assertEquals(Severity.INFO, v.signals.first().severity)
        assertEquals(6, v.signals.size)
    }

    @Test
    fun knownValuesRoundTripUnchanged() {
        val v = SniffJson.decodeFromString(VerdictResponse.serializer(), dangerJson())
        val encoded = SniffJson.encodeToString(VerdictResponse.serializer(), v)
        assertTrue(encoded, encoded.contains("\"level\":\"DANGER\""))
        assertTrue(encoded, encoded.contains("\"depth\":\"full\""))
        assertTrue(encoded, encoded.contains("\"severity\":\"danger\""))
        assertTrue(encoded, encoded.contains("\"resolvedFrom\":\"token\""))
        assertEquals(v, SniffJson.decodeFromString(VerdictResponse.serializer(), encoded))

        // Stored watchlist entries keep their format.
        val token = WatchedToken("A", level = VerdictLevel.CAUTION, lastDepth = Depth.FULL, addedAt = 1)
        val stored = SniffJson.encodeToString(ListSerializer(WatchedToken.serializer()), listOf(token))
        assertTrue(stored, stored.contains("\"level\":\"CAUTION\"") && stored.contains("\"lastDepth\":\"full\""))
        assertEquals(listOf(token), SniffJson.decodeFromString(ListSerializer(WatchedToken.serializer()), stored))
    }

    @Test
    fun listAndWatchItemsWithANewLevel() {
        val list = """
            {"list":"trending","items":[
              {"mint":"M1","name":"One","symbol":"ONE","level":"NEW_LEVEL","headline":"h"},
              {"mint":"M2","name":"Two","symbol":"TWO","level":"CAUTION"},
              {"mint":"M3","name":"Three","symbol":"THREE"}
            ],"attribution":{"text":"Data provided by CoinGecko","url":"https://www.coingecko.com"},"stale":true}
        """.trimIndent()
        val r = SniffJson.decodeFromString(TokenListResponse.serializer(), list)
        assertEquals(listOf(VerdictLevel.UNKNOWN, VerdictLevel.CAUTION, null), r.items.map { it.level })
        assertTrue(r.stale)

        val watch = """{"items":[{"mint":"M1","level":"NEW_LEVEL","signalIds":["x"],"depth":"deeper"},{"mint":"M2","level":null}]}"""
        val w = SniffJson.decodeFromString(WatchCheckResponse.serializer(), watch)
        assertEquals(VerdictLevel.UNKNOWN, w.items[0].level)
        assertEquals(Depth.FAST, w.items[0].depth)
        assertNull(w.items[1].level)
    }

    @Test
    fun activityRowsWithAnUnknownKindAreDropped() {
        val json = """
            {"mint":"M","largeTrades":[
              {"txHash":"t1","kind":"buy","volumeUsd":"100","wallet":"w","at":"2026-12-09T00:00:00Z"},
              {"txHash":"t2","kind":"transfer","volumeUsd":"200","wallet":"w","at":"2026-12-09T00:00:00Z"},
              {"txHash":"t3","kind":"sell","volumeUsd":"300","wallet":"w","at":"2026-12-09T00:00:00Z"}
            ],"liquidityEvents":[
              {"txHash":"l1","kind":"migrate","volumeUsd":"1","at":"2026-12-09T00:00:00Z"},
              {"txHash":"l2","kind":"remove","volumeUsd":"2","at":"2026-12-09T00:00:00Z"}
            ],"liquidityEventsSupported":true,
            "attribution":{"text":"Data provided by CoinGecko","url":"https://www.coingecko.com"}}
        """.trimIndent()
        val a = SniffJson.decodeFromString(ActivityResponse.serializer(), json)
        assertEquals(listOf("t1" to TradeKind.BUY, "t3" to TradeKind.SELL), a.largeTrades.map { it.txHash to it.kind })
        assertEquals(listOf("l2" to LiquidityEventKind.REMOVE), a.liquidityEvents.map { it.txHash to it.kind })
        // And back: the field still encodes as a plain array.
        val again = SniffJson.decodeFromString(ActivityResponse.serializer(), SniffJson.encodeToString(ActivityResponse.serializer(), a))
        assertEquals(a, again)
    }
}
