package app.sniff.trade

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.math.BigInteger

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
 * `getTokenAccountsByOwner` and `getBlockHeight`. Only the wallet's public address leaves the device.
 */
class SolanaRpc(
    private val okHttp: OkHttpClient,
    private val url: String = MAINNET_RPC,
) : BalanceSource, TokenBalanceSource, BlockHeightSource {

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

    private suspend fun call(method: String, params: JsonArray): String = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", method)
            put("params", params)
        }.toString()
        val request = Request.Builder().url(url).post(body.toRequestBody(JSON)).build()
        okHttp.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("RPC HTTP ${response.code}")
            response.body.string()
        }
    }

    companion object {
        const val MAINNET_RPC = "https://api.mainnet-beta.solana.com"
        private val JSON = "application/json".toMediaType()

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
