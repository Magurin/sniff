package app.sniff.data

import app.sniff.core.model.ActivityResponse
import app.sniff.core.model.ApiErrorBody
import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.ChartResponse
import app.sniff.core.model.ChartTimeframe
import app.sniff.core.model.Depth
import app.sniff.core.model.DiscoverList
import app.sniff.core.model.FlagRequest
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.HealthResponse
import app.sniff.core.model.HoldersResponse
import app.sniff.core.model.NonceRequest
import app.sniff.core.model.NameResponse
import app.sniff.core.model.NonceResponse
import app.sniff.core.model.SeekerStatusResponse
import app.sniff.core.model.SniffApi
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.SniffJson
import app.sniff.core.model.SwapExecuteRequest
import app.sniff.core.model.SwapExecuteResponse
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.TokenListResponse
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.WalletTokensResponse
import app.sniff.core.model.WatchCheckRequest
import app.sniff.core.model.WatchCheckResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [SniffApi] over OkHttp + kotlinx.serialization ([SniffJson]). Every failure surfaces as
 * [SniffApiException]: contract errors keep their code, transport and parse failures become
 * [ApiErrorCode.NETWORK].
 */
class HttpSniffApi(
    baseUrl: String,
    clientLazy: Lazy<OkHttpClient>,
    private val json: Json = SniffJson,
) : SniffApi {

    constructor(baseUrl: String, client: OkHttpClient, json: Json = SniffJson) : this(baseUrl, lazyOf(client), json)

    /**
     * Built on the first request, on [Dispatchers.IO]: the app creates this api from the main
     * thread (a screen's ViewModel), and an OkHttp client's TLS setup is too slow for it.
     */
    private val client: OkHttpClient by clientLazy

    private val base: HttpUrl = baseUrl.trimEnd('/').toHttpUrl()

    /**
     * `/swap/execute` waits for Jupiter to land the transaction, which can take longer than the
     * shared client's timeouts; cutting it short turns a likely success into "outcome unknown".
     */
    private val executeClient: OkHttpClient by lazy {
        client.newBuilder()
            .readTimeout(EXECUTE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .writeTimeout(EXECUTE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .callTimeout(EXECUTE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
    }

    override suspend fun health(): HealthResponse = get(url("v1", "health"))

    override suspend fun verdict(address: String, depth: Depth): VerdictResponse =
        get(url("v1", "token", address, "verdict") { addQueryParameter("depth", depth.wire) })

    override suspend fun chart(mint: String, tf: ChartTimeframe): ChartResponse =
        get(url("v1", "token", mint, "chart") { addQueryParameter("tf", tf.wire) })

    override suspend fun holders(mint: String): HoldersResponse = get(url("v1", "token", mint, "holders"))

    override suspend fun activity(mint: String): ActivityResponse = get(url("v1", "token", mint, "activity"))

    override suspend fun nonce(wallet: String): NonceResponse = post(url("v1", "auth", "nonce"), NonceRequest(wallet))

    override suspend fun flag(request: FlagRequest): FlagResponse = post(url("v1", "flags"), request)

    override suspend fun swapOrder(mint: String, lamports: Long, taker: String): SwapOrderResponse =
        get(
            url("v1", "swap", "order") {
                addQueryParameter("mint", mint)
                addQueryParameter("lamports", lamports.toString())
                addQueryParameter("taker", taker)
            },
        )

    override suspend fun swapOrder(mint: String, inputMint: String, amountRaw: String, taker: String): SwapOrderResponse =
        get(
            url("v1", "swap", "order") {
                addQueryParameter("mint", mint)
                addQueryParameter("inputMint", inputMint)
                addQueryParameter("amount", amountRaw)
                addQueryParameter("taker", taker)
            },
        )

    override suspend fun seekerStatus(wallet: String): SeekerStatusResponse = get(url("v1", "seeker", wallet))

    override suspend fun swapExecute(request: SwapExecuteRequest): SwapExecuteResponse =
        post(url("v1", "swap", "execute"), request, longRunning = true)

    override suspend fun discover(list: DiscoverList): TokenListResponse =
        get(url("v1", "discover") { addQueryParameter("list", list.wire) })

    override suspend fun search(query: String): TokenListResponse =
        get(url("v1", "search") { addQueryParameter("q", query) })

    override suspend fun walletTokens(wallet: String): WalletTokensResponse =
        get(url("v1", "wallet", wallet, "tokens"))

    override suspend fun skrName(wallet: String): NameResponse = get(url("v1", "name", wallet))

    override suspend fun watchCheck(mints: List<String>): WatchCheckResponse =
        post(url("v1", "watch", "check"), WatchCheckRequest(mints))

    override suspend fun swapSell(mint: String, amountRaw: String, taker: String): SwapOrderResponse =
        get(
            url("v1", "swap", "sell") {
                addQueryParameter("mint", mint)
                addQueryParameter("amount", amountRaw)
                addQueryParameter("taker", taker)
            },
        )

    private fun url(vararg segments: String, query: HttpUrl.Builder.() -> Unit = {}): HttpUrl =
        base.newBuilder().apply {
            segments.forEach { addPathSegment(it) }
            query()
        }.build()

    private suspend inline fun <reified T> get(url: HttpUrl): T =
        execute(Request.Builder().url(url).get().build(), serializer<T>())

    private suspend inline fun <reified B, reified T> post(url: HttpUrl, body: B, longRunning: Boolean = false): T {
        val payload = json.encodeToString(serializer<B>() as SerializationStrategy<B>, body)
        val request = Request.Builder().url(url).post(payload.toRequestBody(JSON_MEDIA)).build()
        return execute(request, serializer<T>(), longRunning)
    }

    /**
     * Off the caller's thread (often the main thread, from a ViewModel): the first call builds
     * the client, and decoding a verdict or a token list takes milliseconds on a slow phone.
     */
    private suspend fun <T> execute(
        request: Request,
        deserializer: DeserializationStrategy<T>,
        longRunning: Boolean = false,
    ): T = withContext(Dispatchers.IO) {
        val via = if (longRunning) executeClient else client
        val raw = try {
            via.newCall(request).awaitRaw()
        } catch (e: IOException) {
            throw SniffApiException(ApiErrorCode.NETWORK, e.message ?: "Network error", cause = e)
        }
        if (raw.code !in 200..299) throw parseError(raw.code, raw.body, raw.retryAfter, json)
        try {
            json.decodeFromString(deserializer, raw.body)
        } catch (e: SerializationException) {
            throw SniffApiException(ApiErrorCode.NETWORK, "Unexpected response from Sniff", raw.code, cause = e)
        } catch (e: IllegalArgumentException) {
            throw SniffApiException(ApiErrorCode.NETWORK, "Unexpected response from Sniff", raw.code, cause = e)
        }
    }

    private class RawResponse(val code: Int, val body: String, val retryAfter: String?)

    private suspend fun Call.awaitRaw(): RawResponse = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val raw = try {
                        response.use { RawResponse(it.code, it.body.string(), it.header("Retry-After")) }
                    } catch (e: IOException) {
                        cont.resumeWithException(e)
                        return
                    }
                    cont.resume(raw)
                }
            },
        )
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        /** Per-call timeout for `/swap/execute`. */
        const val EXECUTE_TIMEOUT_SEC = 60L

        /**
         * Maps a non-2xx response to [SniffApiException]. Uses the contract body when it parses;
         * otherwise falls back to a code derived from the HTTP status.
         */
        internal fun parseError(status: Int, body: String, retryAfter: String?, json: Json = SniffJson): SniffApiException {
            val detail = try {
                json.decodeFromString(ApiErrorBody.serializer(), body).error
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            val code = detail?.code ?: when (status) {
                400 -> ApiErrorCode.BAD_REQUEST
                401 -> ApiErrorCode.INVALID_SIGNATURE
                404 -> ApiErrorCode.NOT_FOUND
                409 -> ApiErrorCode.INSUFFICIENT_SOL
                429 -> ApiErrorCode.RATE_LIMITED
                else -> ApiErrorCode.UPSTREAM
            }
            return SniffApiException(
                code = code,
                message = detail?.message ?: "HTTP $status",
                httpStatus = status,
                retryAfterSec = retryAfter?.trim()?.toLongOrNull(),
            )
        }
    }
}
