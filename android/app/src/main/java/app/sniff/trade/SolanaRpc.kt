package app.sniff.trade

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** Where the buy flow reads the SOL balance from. A seam for tests. */
fun interface BalanceSource {
    /** Lamports held by [address]. Throws [IOException] on any failure. */
    suspend fun balanceLamports(address: String): Long
}

/**
 * Minimal Solana JSON-RPC client: only `getBalance`, against a public mainnet endpoint.
 * Only the wallet's public address leaves the device.
 */
class SolanaRpc(
    private val okHttp: OkHttpClient,
    private val url: String = MAINNET_RPC,
) : BalanceSource {

    override suspend fun balanceLamports(address: String): Long = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", "getBalance")
            put("params", buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive(address))
                add(buildJsonObject { put("commitment", "confirmed") })
            })
        }.toString()
        val request = Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON))
            .build()
        okHttp.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("RPC HTTP ${response.code}")
            parseBalance(response.body.string())
        }
    }

    companion object {
        const val MAINNET_RPC = "https://api.mainnet-beta.solana.com"
        private val JSON = "application/json".toMediaType()

        /** `{"result":{"context":{...},"value":123}}` → 123. Throws [IOException] on an RPC error. */
        fun parseBalance(body: String): Long {
            val root = try {
                Json.parseToJsonElement(body).jsonObject
            } catch (e: Exception) {
                throw IOException("RPC: unreadable response", e)
            }
            (root["error"] as? JsonObject)?.let { throw IOException("RPC error: $it") }
            return try {
                root.getValue("result").jsonObject.getValue("value").jsonPrimitive.long
            } catch (e: Exception) {
                throw IOException("RPC: no balance in response", e)
            }
        }
    }
}
