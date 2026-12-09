package app.sniff.trade

import androidx.activity.ComponentActivity
import app.sniff.core.model.ActivityResponse
import app.sniff.core.model.ChartResponse
import app.sniff.core.model.ChartTimeframe
import app.sniff.core.model.Community
import app.sniff.core.model.Depth
import app.sniff.core.model.FlagRequest
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.HealthResponse
import app.sniff.core.model.HoldersResponse
import app.sniff.core.model.NonceResponse
import app.sniff.core.model.SniffApi
import app.sniff.core.model.SwapExecuteRequest
import app.sniff.core.model.SwapExecuteResponse
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.WalletGateway
import app.sniff.core.model.WalletSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

const val WALLET = "9WzDXwBbmkg8ZTbNMqUxvQRAyrZzDsGYdLVL9zYtAWWM"
const val BONK = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"

class FakeApi : SniffApi {
    var nonceResponse = NonceResponse("0123456789abcdef0123456789abcdef", "2026-12-08T20:45:00Z", "2026-12-08T20:50:00Z")
    var flagResponse = FlagResponse(Community(scam = 3, legit = 1, verifiedScam = 1), verified = false)
    var flagError: Exception? = null
    var orderResult: () -> SwapOrderResponse = { error("no order configured") }
    var executeResult: (SwapExecuteRequest) -> SwapExecuteResponse = { error("no execute configured") }

    val nonceCalls = mutableListOf<String>()
    val flagCalls = mutableListOf<FlagRequest>()
    val orderCalls = mutableListOf<Triple<String, Long, String>>()
    val executeCalls = mutableListOf<SwapExecuteRequest>()

    override suspend fun nonce(wallet: String): NonceResponse = nonceResponse.also { nonceCalls += wallet }

    override suspend fun flag(request: FlagRequest): FlagResponse {
        flagCalls += request
        flagError?.let { throw it }
        return flagResponse
    }

    override suspend fun swapOrder(mint: String, lamports: Long, taker: String): SwapOrderResponse {
        orderCalls += Triple(mint, lamports, taker)
        return orderResult()
    }

    var sellResult: () -> SwapOrderResponse = { error("no sell configured") }
    val sellCalls = mutableListOf<Triple<String, String, String>>()

    override suspend fun swapSell(mint: String, amountRaw: String, taker: String): SwapOrderResponse {
        sellCalls += Triple(mint, amountRaw, taker)
        return sellResult()
    }

    override suspend fun swapExecute(request: SwapExecuteRequest): SwapExecuteResponse {
        executeCalls += request
        return executeResult(request)
    }

    override suspend fun health(): HealthResponse = error("unused")
    override suspend fun verdict(address: String, depth: Depth): VerdictResponse = error("unused")
    override suspend fun chart(mint: String, tf: ChartTimeframe): ChartResponse = error("unused")
    override suspend fun holders(mint: String): HoldersResponse = error("unused")
    override suspend fun activity(mint: String): ActivityResponse = error("unused")
}

class FakeWallet(session: WalletSession?) : WalletGateway {
    override val session: StateFlow<WalletSession?> = MutableStateFlow(session)
    override suspend fun restore(): WalletSession? = session.value
    override suspend fun connect(host: ComponentActivity): WalletSession = error("unused")
    override suspend fun signMessage(host: ComponentActivity, message: ByteArray): ByteArray = error("unused")
    override suspend fun signTransaction(host: ComponentActivity, transaction: ByteArray): ByteArray = error("unused")
    override suspend fun disconnect() = Unit
}

fun session(supportsSignTransactions: Boolean = true) =
    WalletSession(WALLET, ByteArray(32) { 7 }, "mock", supportsSignTransactions)
