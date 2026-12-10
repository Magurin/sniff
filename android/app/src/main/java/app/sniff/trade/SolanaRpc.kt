package app.sniff.trade

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.math.BigInteger
import java.util.Base64

/** Where the buy flow reads the SOL balance from. A seam for tests. */
fun interface BalanceSource {
    /** Lamports held by [address]. Throws [IOException] on any failure. */
    suspend fun balanceLamports(address: String): Long
}

/** Where the sell flow reads token holdings from. A seam for tests. */
fun interface TokenBalanceSource {
    /** What [owner] holds of [mint] (zero when it has no account). Throws [IOException] on any failure. */
    suspend fun tokenBalance(owner: String, mint: String): TokenBalance
}

/** Current block height, to tell whether a quoted transaction has already expired. A seam for tests. */
fun interface BlockHeightSource {
    /** Throws [IOException] on any failure. */
    suspend fun blockHeight(): Long
}

/**
 * Minimal Solana JSON-RPC client against a public mainnet endpoint: `getBalance`,
 * `getTokenAccountsByOwner`, `getBlockHeight`, and for the pre-sign check `getMultipleAccounts`,
 * `simulateTransaction` and `getSignatureStatuses`. What leaves the device: the wallet's public
 * address, the unsigned transaction being checked, public account addresses and signatures.
 */
class SolanaRpc(
    private val okHttp: OkHttpClient,
    private val url: String = MAINNET_RPC,
) : BalanceSource, TokenBalanceSource, BlockHeightSource, ChainReader, SignatureStatusSource {

    override suspend fun balanceLamports(address: String): Long =
        parseBalance(call("getBalance", buildJsonArray {
            add(JsonPrimitive(address))
            add(buildJsonObject { put("commitment", "confirmed") })
        }))

    /**
     * Uses the `mint` filter: the RPC node looks up which token program owns the mint (Token or
     * Token-2022) and searches that program's accounts, so one call covers both.
     */
    override suspend fun tokenBalance(owner: String, mint: String): TokenBalance =
        parseTokenBalance(mint, call("getTokenAccountsByOwner", buildJsonArray {
            add(JsonPrimitive(owner))
            add(buildJsonObject { put("mint", mint) })
            add(buildJsonObject {
                put("encoding", "jsonParsed")
                put("commitment", "confirmed")
            })
        }))

    override suspend fun blockHeight(): Long =
        parseBlockHeight(call("getBlockHeight", buildJsonArray { add(buildJsonObject { put("commitment", "confirmed") }) }))

    override suspend fun accounts(addresses: List<String>): List<AccountState?> = multipleAccounts(addresses, slice = false)

    override suspend fun accountHeads(addresses: List<String>): List<AccountState?> = multipleAccounts(addresses, slice = true)

    private suspend fun multipleAccounts(addresses: List<String>, slice: Boolean): List<AccountState?> =
        addresses.chunked(MAX_ACCOUNTS_PER_CALL).flatMap { chunk ->
            val params = buildJsonArray {
                add(buildJsonArray { chunk.forEach { add(JsonPrimitive(it)) } })
                add(
                    buildJsonObject {
                        put("encoding", "base64")
                        put("commitment", "confirmed")
                        if (slice) {
                            put(
                                "dataSlice",
                                buildJsonObject {
                                    put("offset", 0)
                                    put("length", ChainReader.HEAD_BYTES)
                                },
                            )
                        }
                    },
                )
            }
            parseAccounts(call("getMultipleAccounts", params)).also {
                if (it.size != chunk.size) throw IOException("RPC: wrong number of accounts")
            }
        }

    override suspend fun simulate(transactionBase64: String, addresses: List<String>): SimulationResult {
        val params = buildJsonArray {
            add(JsonPrimitive(transactionBase64))
            add(
                buildJsonObject {
                    put("encoding", "base64")
                    put("sigVerify", false)
                    put("replaceRecentBlockhash", true)
                    put("commitment", "confirmed")
                    put(
                        "accounts",
                        buildJsonObject {
                            put("encoding", "base64")
                            put("addresses", buildJsonArray { addresses.forEach { add(JsonPrimitive(it)) } })
                        },
                    )
                },
            )
        }
        return parseSimulation(call("simulateTransaction", params))
    }

    override suspend fun signatureStatus(signature: String): SignatureStatus? =
        parseSignatureStatus(
            call(
                "getSignatureStatuses",
                buildJsonArray {
                    add(buildJsonArray { add(JsonPrimitive(signature)) })
                    add(buildJsonObject { put("searchTransactionHistory", true) })
                },
            ),
        )

    private suspend fun call(method: String, params: JsonArray): String = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", method)
            put("params", params)
        }.toString()
        val request = Request.Builder().url(url).post(body.toRequestBody(JSON)).build()
        // Enqueued rather than executed, so a caller's timeout cancels the HTTP call too.
        suspendCancellableCoroutine { cont ->
            val call = okHttp.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)

                    override fun onResponse(call: Call, response: Response) {
                        val text = try {
                            response.use {
                                if (!it.isSuccessful) throw IOException("RPC HTTP ${it.code}")
                                it.body.string()
                            }
                        } catch (e: IOException) {
                            cont.resumeWithException(e)
                            return
                        }
                        cont.resume(text)
                    }
                },
            )
        }
    }

    companion object {
        const val MAINNET_RPC = "https://api.mainnet-beta.solana.com"
        private val JSON = "application/json".toMediaType()
        private const val MAX_ACCOUNTS_PER_CALL = 100

        /** `getMultipleAccounts` (base64) → one [AccountState] or null per address. */
        fun parseAccounts(body: String): List<AccountState?> = read(body, "accounts") { result ->
            result.jsonObject.getValue("value").jsonArray.map(::account)
        }

        /** `simulateTransaction` → error (compact JSON text, null on success) and the requested accounts. */
        fun parseSimulation(body: String): SimulationResult = read(body, "simulation") { result ->
            val value = result.jsonObject.getValue("value").jsonObject
            val err = value["err"]?.takeUnless { it is JsonNull }?.toString()
            val accounts = (value["accounts"] as? JsonArray)?.map(::account) ?: emptyList()
            SimulationResult(err, accounts)
        }

        /** `getSignatureStatuses` for one signature → its status, or null when the node doesn't know it. */
        fun parseSignatureStatus(body: String): SignatureStatus? = read(body, "signature status") { result ->
            val entry = result.jsonObject.getValue("value").jsonArray.firstOrNull()
            if (entry == null || entry is JsonNull) {
                null
            } else {
                val o = entry.jsonObject
                SignatureStatus(
                    confirmationStatus = (o["confirmationStatus"] as? JsonPrimitive)?.contentOrNull,
                    err = o["err"]?.takeUnless { it is JsonNull }?.toString(),
                )
            }
        }

        private fun account(e: JsonElement): AccountState? {
            if (e is JsonNull) return null
            val o = e.jsonObject
            val data = o.getValue("data").jsonArray
            require(data[1].jsonPrimitive.content == "base64") { "Unexpected encoding" }
            return AccountState(
                lamports = o.getValue("lamports").jsonPrimitive.long,
                owner = o.getValue("owner").jsonPrimitive.content,
                data = Base64.getDecoder().decode(data[0].jsonPrimitive.content),
            )
        }

        /** `{"result":{"context":{...},"value":123}}` → 123. Throws [IOException] on an RPC error. */
        fun parseBalance(body: String): Long = read(body, "balance") { it.jsonObject.getValue("value").jsonPrimitive.long }

        /** `{"result":123}` → 123. */
        fun parseBlockHeight(body: String): Long = read(body, "block height") { it.jsonPrimitive.long }

        /**
         * Sums `tokenAmount.amount` over every account in a jsonParsed `getTokenAccountsByOwner`
         * response. An empty list means the wallet holds none ([TokenBalance.decimals] is then null).
         */
        fun parseTokenBalance(mint: String, body: String): TokenBalance = read(body, "token accounts") { result ->
            var total = BigInteger.ZERO
            var decimals: Int? = null
            result.jsonObject.getValue("value").jsonArray.forEach { item ->
                val info = item.jsonObject.getValue("account").jsonObject.getValue("data").jsonObject
                    .getValue("parsed").jsonObject.getValue("info").jsonObject
                if (info["mint"]?.jsonPrimitive?.content != mint) return@forEach
                val amount = info.getValue("tokenAmount").jsonObject
                total += BigInteger(amount.getValue("amount").jsonPrimitive.content)
                decimals = amount.getValue("decimals").jsonPrimitive.int
            }
            TokenBalance(mint, total, decimals)
        }

        private fun <T> read(body: String, what: String, value: (JsonElement) -> T): T {
            val root = try {
                Json.parseToJsonElement(body).jsonObject
            } catch (e: Exception) {
                throw IOException("RPC: unreadable response", e)
            }
            (root["error"] as? JsonObject)?.let { throw IOException("RPC error: $it") }
            return try {
                value(root.getValue("result"))
            } catch (e: Exception) {
                throw IOException("RPC: no $what in response", e)
            }
        }
    }
}
