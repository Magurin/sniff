package app.sniff.data

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.Depth
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.SniffJson
import app.sniff.core.model.VerdictLevel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File

class InstallIdTest {

    private val server = MockWebServer()
    private val fixtures = File(checkNotNull(System.getProperty("sniff.contractsDir")), "fixtures")

    @Before
    fun setUp() {
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun generatedOnceThenReused() {
        var stored: String? = null
        var writes = 0
        val id = InstallId(read = { stored }, write = { stored = it; writes++ })
        val first = id.value
        assertTrue(InstallId.isValid(first))
        assertEquals(first, id.value)
        assertEquals(1, writes)
        // A new process reads the stored one.
        assertEquals(first, InstallId(read = { stored }, write = { fail("must not rewrite") }).value)
    }

    @Test
    fun invalidStoredValueIsReplaced() {
        var stored: String? = "not-a-uuid"
        val id = InstallId(read = { stored }, write = { stored = it }).value
        assertTrue(InstallId.isValid(id))
        assertEquals(id, stored)
    }

    @Test
    fun storageFailureStillGivesAStableIdForTheProcess() {
        val id = InstallId(read = { throw IllegalStateException("prefs") }, write = { throw IllegalStateException("prefs") })
        val v = id.value
        assertTrue(InstallId.isValid(v))
        assertEquals(v, id.value)
        assertNotEquals(v, InstallId(read = { null }, write = {}).value)
    }

    private fun client(apiHost: String, id: String? = "11111111-2222-4333-8444-555555555555") =
        OkHttpClient.Builder().addInterceptor(InstallIdInterceptor(apiHost) { id }).build()

    @Test
    fun headerGoesOnEveryApiRequest() = runTest {
        val api = HttpSniffApi(server.url("/").toString(), client(server.url("/").host))
        server.enqueue(MockResponse.Builder().code(200).body(File(fixtures, "verdict-caution.json").readText()).build())
        api.verdict("FixtureCaution111111111111111111111111111111", Depth.FAST)
        server.enqueue(MockResponse.Builder().code(200).body("""{"items":[],"attribution":{"text":"t","url":"u"}}""").build())
        api.watchCheck(listOf("A"))
        repeat(2) {
            assertEquals("11111111-2222-4333-8444-555555555555", server.takeRequest().headers[InstallId.HEADER])
        }
    }

    @Test
    fun headerNeverGoesToOtherHosts() {
        // The same client also calls Solana RPC and image hosts.
        server.enqueue(MockResponse.Builder().code(200).body("{}").build())
        client("sniff-worker.example").newCall(Request.Builder().url(server.url("/rpc")).build()).execute().close()
        assertNull(server.takeRequest().headers[InstallId.HEADER])
    }

    @Test
    fun missingIdSendsNoHeader() {
        server.enqueue(MockResponse.Builder().code(200).body("{}").build())
        client(server.url("/").host, id = null).newCall(Request.Builder().url(server.url("/x")).build()).execute().close()
        assertNull(server.takeRequest().headers[InstallId.HEADER])
    }

    @Test
    fun watchCheckPostsMintsAndParsesItems() = runTest {
        val api = HttpSniffApi(server.url("/").toString(), OkHttpClient())
        server.enqueue(
            MockResponse.Builder().code(200).body(
                """
                {"items":[
                  {"mint":"A","level":"DANGER","headline":"h","signalIds":["honeypot","top10_share"],"depth":"fast","asOf":"2026-12-10T00:00:00Z"},
                  {"mint":"B","level":null,"headline":null,"signalIds":[],"depth":"fast","asOf":"2026-12-10T00:00:00Z"},
                  {"mint":"C","level":"UNKNOWN","depth":"fast"}
                ],"attribution":{"text":"Data provided by CoinGecko","url":"https://www.coingecko.com"}}
                """.trimIndent(),
            ).build(),
        )
        val r = api.watchCheck(listOf("A", "B", "C"))
        assertEquals(listOf("A", "B", "C"), r.items.map { it.mint })
        assertEquals(VerdictLevel.DANGER, r.items[0].level)
        assertEquals(listOf("honeypot", "top10_share"), r.items[0].signalIds)
        assertEquals(Depth.FAST, r.items[0].depth)
        assertNull(r.items[1].level)
        assertEquals(VerdictLevel.UNKNOWN, r.items[2].level)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/watch/check", request.url.encodedPath)
        val body = SniffJson.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals(listOf("A", "B", "C"), body.getValue("mints").jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun watchCheckNotDeployedIsNotFound() = runTest {
        val api = HttpSniffApi(server.url("/").toString(), OkHttpClient())
        server.enqueue(MockResponse.Builder().code(404).body("Not Found").build())
        try {
            api.watchCheck(listOf("A"))
            fail("expected 404")
        } catch (e: SniffApiException) {
            assertEquals(ApiErrorCode.NOT_FOUND, e.code)
            assertEquals(404, e.httpStatus)
            assertFalse(e.message.isNullOrEmpty())
        }
    }
}
