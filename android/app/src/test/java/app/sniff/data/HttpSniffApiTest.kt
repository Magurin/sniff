package app.sniff.data

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.ChartTimeframe
import app.sniff.core.model.Depth
import app.sniff.core.model.FlagRequest
import app.sniff.core.model.LiquidityEventKind
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.SniffJson
import app.sniff.core.model.SwapExecuteRequest
import app.sniff.core.model.TradeKind
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.Vote
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class HttpSniffApiTest {

    private val server = MockWebServer()
    private lateinit var api: HttpSniffApi

    private val fixtures = File(checkNotNull(System.getProperty("sniff.contractsDir")), "fixtures")

    @Before
    fun setUp() {
        server.start()
        val client = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build()
        api = HttpSniffApi(server.url("/").toString(), client)
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun respond(code: Int, body: String, vararg headers: Pair<String, String>) {
        val builder = MockResponse.Builder().code(code).body(body).addHeader("Content-Type", "application/json")
        headers.forEach { (k, v) -> builder.addHeader(k, v) }
        server.enqueue(builder.build())
    }

    @Test
    fun parsesEveryVerdictFixture() = runTest {
        val files = fixtures.listFiles { f -> f.name.startsWith("verdict-") }.orEmpty().sortedBy { it.name }
        assertEquals(4, files.size)
        val levels = mutableSetOf<VerdictLevel>()
        files.forEach { file ->
            val text = file.readText()
            respond(200, text)
            val expected = SniffJson.decodeFromString(VerdictResponse.serializer(), text)
            val got = api.verdict(expected.mint, Depth.FULL)
            assertEquals(file.name, expected, got)
            levels += got.verdict.level

            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/v1/token/${expected.mint}/verdict", request.url.encodedPath)
            assertEquals("full", request.url.queryParameter("depth"))
        }
        assertEquals(VerdictLevel.entries.toSet(), levels)
    }

    @Test
    fun defaultDepthIsFast() = runTest {
        respond(200, File(fixtures, "verdict-caution.json").readText())
        api.verdict("FixtureCaution111111111111111111111111111111")
        assertEquals("fast", server.takeRequest().url.queryParameter("depth"))
    }

    @Test
    fun parsesChartHoldersActivityAndHealth() = runTest {
        respond(200, """{"ok":true,"version":"0.1.0","analyst":false}""")
        assertEquals(false, api.health().analyst)
        assertEquals("/v1/health", server.takeRequest().url.encodedPath)

        respond(
            200,
            """{"mint":"M","pool":"P","tf":"day","candles":[[1733700000,"1.0","1.2","0.9","1.1","5000"],[1733786400,"1.1","1.3",1.0,"1.25","4200"]],"attribution":{"text":"Data provided by CoinGecko","url":"https://www.coingecko.com"}}""",
        )
        val chart = api.chart("M", ChartTimeframe.DAY)
        assertEquals(2, chart.candles.size)
        assertEquals("1.25", chart.candles[1].close)
        assertEquals("1.0", chart.candles[1].low)
        assertEquals("day", server.takeRequest().url.queryParameter("tf"))

        respond(
            200,
            """{"mint":"M","count":412,"distribution":{"top10":"82","11_20":"7","21_40":"4","rest":"7"},"top":[{"rank":1,"address":"A","label":null,"percentage":"31.2","valueUsd":"12854","unrealizedPnlUsd":null}],"trend7d":[[1733700000,400],[1733786400,412]],"attribution":{"text":"Data provided by CoinGecko","url":"https://www.coingecko.com"}}""",
        )
        val holders = api.holders("M")
        assertEquals(412L, holders.count)
        assertEquals("7", holders.distribution?.rank11to20)
        assertEquals(412L, holders.trend7d.last().count)
        assertNull(holders.top.single().label)
        assertEquals("/v1/token/M/holders", server.takeRequest().url.encodedPath)

        respond(
            200,
            """{"mint":"M","count":null,"distribution":null,"top":[],"trend7d":[],"attribution":{"text":"t","url":"u"}}""",
        )
        val bare = api.holders("M")
        assertNull(bare.count)
        assertTrue(bare.top.isEmpty())
        server.takeRequest()

        respond(
            200,
            """{"mint":"M","largeTrades":[{"txHash":"T","kind":"sell","volumeUsd":"1840","wallet":"W","at":"2026-12-09T11:00:00Z"}],"liquidityEvents":[{"txHash":"L","kind":"remove","volumeUsd":"2900","at":"2026-12-09T11:10:00Z"}],"liquidityEventsSupported":true,"attribution":{"text":"t","url":"u"}}""",
        )
        val activity = api.activity("M")
        assertEquals(TradeKind.SELL, activity.largeTrades.single().kind)
        assertEquals(LiquidityEventKind.REMOVE, activity.liquidityEvents.single().kind)
        assertEquals("/v1/token/M/activity", server.takeRequest().url.encodedPath)
    }

    @Test
    fun postsNonceFlagAndSwap() = runTest {
        respond(200, """{"nonce":"00112233445566778899aabbccddeeff","issuedAt":"2026-12-09T11:00:00Z","expiresAt":"2026-12-09T11:05:00Z"}""")
        val nonce = api.nonce("Wallet1")
        assertEquals("2026-12-09T11:00:00Z", nonce.issuedAt)
        val nonceReq = server.takeRequest()
        assertEquals("POST", nonceReq.method)
        assertEquals("/v1/auth/nonce", nonceReq.url.encodedPath)
        assertEquals("Wallet1", SniffJson.parseToJsonElement(nonceReq.body!!.utf8()).jsonObject["wallet"]!!.jsonPrimitive.content)

        respond(200, """{"community":{"scam":3,"legit":1,"verifiedScam":1,"verifiedLegit":0},"verified":true}""")
        val flag = api.flag(FlagRequest("M", Vote.SCAM, "Wallet1", "msg", "sig"))
        assertEquals(3, flag.community.scam)
        assertTrue(flag.verified)
        val flagBody = SniffJson.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
        assertEquals("scam", flagBody["vote"]!!.jsonPrimitive.content)
        assertEquals("sig", flagBody["signature"]!!.jsonPrimitive.content)

        respond(
            200,
            """{"requestId":"r1","transaction":"AQID","lastValidBlockHeight":"123","inLamports":"10000000","outAmount":"242718","outAmountUi":"0.242718","priceImpactPct":"0.0123","feeBps":10,"router":"metis"}""",
        )
        val order = api.swapOrder("M", 10_000_000L, "Wallet1")
        assertEquals("0.242718", order.outAmountUi)
        val orderReq = server.takeRequest()
        assertEquals("/v1/swap/order", orderReq.url.encodedPath)
        assertEquals("10000000", orderReq.url.queryParameter("lamports"))
        assertEquals("Wallet1", orderReq.url.queryParameter("taker"))

        respond(200, """{"status":"Success","signature":"5ig","outAmount":null}""")
        assertEquals("5ig", api.swapExecute(SwapExecuteRequest("r1", "AQID")).signature)
        assertEquals("/v1/swap/execute", server.takeRequest().url.encodedPath)
    }

    @Test
    fun seekerStatusAndSkrOrder() = runTest {
        respond(
            200,
            """{"wallet":"Wallet1","genesis":{"holder":true,"mint":"Sgt1"},"skr":{"amountUi":"1500.5","amountRaw":"1500500000","valueUsd":"42.1"},"skrName":"sniffer.skr","attribution":{"text":"Data provided by CoinGecko","url":"https://www.coingecko.com"},"extra":1}""",
        )
        val status = api.seekerStatus("Wallet1")
        assertTrue(status.genesis.holder)
        assertEquals("1500500000", status.skr!!.amountRaw)
        assertEquals("sniffer.skr", status.skrName)
        assertEquals("/v1/seeker/Wallet1", server.takeRequest().url.encodedPath)

        respond(200, """{"wallet":"Wallet2","genesis":{"holder":false,"mint":null},"skr":null,"skrName":null,"attribution":{"text":"t","url":"u"}}""")
        val none = api.seekerStatus("Wallet2")
        assertEquals(false, none.genesis.holder)
        assertNull(none.skr)
        server.takeRequest()

        respond(404, """{"error":{"code":"NOT_FOUND","message":"no route"}}""")
        assertEquals(ApiErrorCode.NOT_FOUND, expectApiError { api.seekerStatus("Wallet1") }.code)
        server.takeRequest()

        respond(
            200,
            """{"requestId":"r2","transaction":"AQID","lastValidBlockHeight":"123","inLamports":"0","outAmount":"5","outAmountUi":"0.000005","feeBps":10,"router":"metis","inputMint":"${app.sniff.core.model.Skr.MINT}","inAmount":"100000000"}""",
        )
        val order = api.swapOrder("M", app.sniff.core.model.Skr.MINT, "100000000", "Wallet1")
        assertEquals("0", order.inLamports)
        val req = server.takeRequest()
        assertEquals("/v1/swap/order", req.url.encodedPath)
        assertEquals(app.sniff.core.model.Skr.MINT, req.url.queryParameter("inputMint"))
        assertEquals("100000000", req.url.queryParameter("amount"))
        assertNull(req.url.queryParameter("lamports"))
        assertEquals("M", req.url.queryParameter("mint"))
        assertEquals("Wallet1", req.url.queryParameter("taker"))
    }

    @Test
    fun mapsEveryContractError() = runTest {
        val cases = listOf(
            400 to ApiErrorCode.BAD_REQUEST,
            404 to ApiErrorCode.NOT_FOUND,
            429 to ApiErrorCode.RATE_LIMITED,
            502 to ApiErrorCode.UPSTREAM,
            401 to ApiErrorCode.INVALID_SIGNATURE,
            409 to ApiErrorCode.INSUFFICIENT_SOL,
            502 to ApiErrorCode.SWAP_FAILED,
        )
        cases.forEach { (status, code) ->
            respond(status, """{"error":{"code":"$code","message":"m-$code"}}""")
            val e = expectApiError { api.verdict("Addr") }
            assertEquals(code, e.code)
            assertEquals("m-$code", e.message)
            assertEquals(status, e.httpStatus)
            server.takeRequest()
        }
    }

    @Test
    fun readsRetryAfterOnRateLimit() = runTest {
        respond(429, """{"error":{"code":"RATE_LIMITED","message":"slow down"}}""", "Retry-After" to "17")
        val e = expectApiError { api.verdict("Addr") }
        assertEquals(ApiErrorCode.RATE_LIMITED, e.code)
        assertEquals(17L, e.retryAfterSec)
    }

    @Test
    fun keepsUnknownErrorCodes() = runTest {
        respond(503, """{"error":{"code":"MAINTENANCE","message":"back soon"}}""")
        assertEquals("MAINTENANCE", expectApiError { api.health() }.code)
    }

    @Test
    fun fallsBackToStatusWhenErrorBodyIsNotJson() = runTest {
        respond(404, "<html>nope</html>")
        assertEquals(ApiErrorCode.NOT_FOUND, expectApiError { api.verdict("Addr") }.code)
        respond(500, "")
        assertEquals(ApiErrorCode.UPSTREAM, expectApiError { api.verdict("Addr") }.code)
        respond(429, "", "Retry-After" to "3")
        val e = expectApiError { api.verdict("Addr") }
        assertEquals(ApiErrorCode.RATE_LIMITED, e.code)
        assertEquals(3L, e.retryAfterSec)
    }

    @Test
    fun malformedSuccessBodyIsNetworkError() = runTest {
        respond(200, """{"mint":"x"}""")
        val e = expectApiError { api.verdict("Addr") }
        assertEquals(ApiErrorCode.NETWORK, e.code)
        assertEquals(200, e.httpStatus)
    }

    @Test
    fun connectionFailureIsNetworkError() = runTest {
        val port = server.port
        server.close()
        val offline = HttpSniffApi("http://127.0.0.1:$port", OkHttpClient())
        val e = expectApiError { offline.health() }
        assertEquals(ApiErrorCode.NETWORK, e.code)
        assertNull(e.httpStatus)
    }

    @Test
    fun parseErrorHelper() {
        val e = HttpSniffApi.parseError(409, """{"error":{"code":"INSUFFICIENT_SOL","message":"need more"}}""", null)
        assertEquals(ApiErrorCode.INSUFFICIENT_SOL, e.code)
        assertNull(e.retryAfterSec)
        assertEquals(ApiErrorCode.INVALID_SIGNATURE, HttpSniffApi.parseError(401, "garbage", null).code)
        assertEquals(ApiErrorCode.INSUFFICIENT_SOL, HttpSniffApi.parseError(409, "", null).code)
    }

    private suspend fun expectApiError(block: suspend () -> Unit): SniffApiException {
        try {
            block()
        } catch (e: SniffApiException) {
            return e
        }
        fail("expected SniffApiException")
        throw AssertionError()
    }
}
