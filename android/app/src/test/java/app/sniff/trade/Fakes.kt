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
import com.funkatronics.encoders.Base58
import java.io.IOException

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

    /** `/swap/order?inputMint=` (v1.3): (mint, inputMint, amountRaw). */
    var payOrderResult: () -> SwapOrderResponse = { error("no inputMint order configured") }
    val payOrderCalls = mutableListOf<Triple<String, String, String>>()

    override suspend fun swapOrder(mint: String, inputMint: String, amountRaw: String, taker: String): SwapOrderResponse {
        payOrderCalls += Triple(mint, inputMint, amountRaw)
        return payOrderResult()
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
    WalletSession(WALLET, Base58.decode(WALLET), "mock", supportsSignTransactions)

/**
 * Lookup tables from [tables]; account heads and simulation from the lambdas (default: the RPC
 * "can't", so simulation is unavailable).
 */
class FakeChain(
    var tables: Map<String, List<ByteArray>> = TestTx.tables(),
    var heads: (List<String>) -> List<AccountState?> = { throw IOException("no heads") },
    var simulation: (String, List<String>) -> SimulationResult = { _, _ -> throw IOException("no simulation") },
) : ChainReader {
    val tableCalls = mutableListOf<List<String>>()
    val simulateCalls = mutableListOf<List<String>>()
    var tablesFail = false

    override suspend fun accounts(addresses: List<String>): List<AccountState?> {
        tableCalls += addresses
        if (tablesFail) throw IOException("rpc down")
        return addresses.map { a -> tables[a]?.let(TestTx::lookupTableAccount) }
    }

    override suspend fun accountHeads(addresses: List<String>): List<AccountState?> = heads(addresses)

    override suspend fun simulate(transactionBase64: String, addresses: List<String>): SimulationResult {
        simulateCalls += addresses
        return simulation(transactionBase64, addresses)
    }
}

/** A chain whose simulation shows [walletDelta] lamports on the wallet and [mintDelta] of [mint] arriving in a new account. */
fun simulatedChain(walletDelta: Long, mint: ByteArray, mintDelta: Long, tables: Map<String, List<ByteArray>> = TestTx.tables()): FakeChain {
    val wallet = TestTx.WALLET_KEY.toBase58()
    val start = 1_000_000_000L
    return FakeChain(
        tables = tables,
        heads = { addresses -> addresses.map { if (it == wallet) TestTx.systemAccount(start) else null } },
        simulation = { _, addresses ->
            SimulationResult(
                null,
                addresses.mapIndexed { i, a ->
                    when {
                        a == wallet -> TestTx.systemAccount(start + walletDelta - SimulationCheck.ATA_RENT_LAMPORTS)
                        // The first account that didn't exist becomes the wallet's token account.
                        i == addresses.indexOfFirst { it != wallet } -> TestTx.tokenAccount(mint, TestTx.WALLET_KEY, mintDelta)
                        else -> null
                    }
                },
            )
        },
    )
}

/** A wallet that can also sign-and-send; returns [signature] and records what it sent. */
class SendingWallet(session: WalletSession?, private val signature: ByteArray = ByteArray(64) { 4 }) :
    WalletGateway by FakeWallet(session), TransactionSender {
    val sent = mutableListOf<ByteArray>()

    override suspend fun signAndSendTransaction(host: ComponentActivity, transaction: ByteArray): ByteArray {
        sent += transaction
        return signature
    }
}
