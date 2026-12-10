package app.sniff.core.model

import androidx.activity.ComponentActivity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

// Interfaces between the app layers (data, capture, wallet, UI); wire types follow contracts/api.md.

/**
 * Typed client for the Sniff backend (contracts/api.md).
 * Every method throws [SniffApiException] and nothing else (cancellation aside).
 */
interface SniffApi {
    suspend fun health(): HealthResponse
    suspend fun verdict(address: String, depth: Depth = Depth.FAST): VerdictResponse
    suspend fun chart(mint: String, tf: ChartTimeframe = ChartTimeframe.HOUR): ChartResponse
    suspend fun holders(mint: String): HoldersResponse
    suspend fun activity(mint: String): ActivityResponse
    suspend fun nonce(wallet: String): NonceResponse
    suspend fun flag(request: FlagRequest): FlagResponse
    suspend fun swapOrder(mint: String, lamports: Long, taker: String): SwapOrderResponse
    suspend fun swapExecute(request: SwapExecuteRequest): SwapExecuteResponse

    // v1.1 (contracts/api.md). Defaults throw so test fakes keep compiling.
    suspend fun discover(list: DiscoverList): TokenListResponse = throw NotImplementedError("discover")
    suspend fun search(query: String): TokenListResponse = throw NotImplementedError("search")
    suspend fun walletTokens(wallet: String): WalletTokensResponse = throw NotImplementedError("walletTokens")
    suspend fun skrName(wallet: String): NameResponse = throw NotImplementedError("skrName")
    suspend fun swapSell(mint: String, amountRaw: String, taker: String): SwapOrderResponse =
        throw NotImplementedError("swapSell")

    // v1.2. Default throws so test fakes keep compiling.
    /** `POST /v1/watch/check`: batch `fast` re-check of up to 50 watched mints. */
    suspend fun watchCheck(mints: List<String>): WatchCheckResponse = throw NotImplementedError("watchCheck")

    // v1.3. Defaults throw so test fakes keep compiling.
    /** `GET /v1/seeker/{wallet}`: Genesis Token holder, SKR balance, `.skr` name. 404 on a pre-v1.3 backend. */
    suspend fun seekerStatus(wallet: String): SeekerStatusResponse = throw NotImplementedError("seekerStatus")

    /**
     * `GET /v1/swap/order?inputMint=`: buys [mint] paying [amountRaw] raw units of [inputMint]
     * (wSOL or [Skr.MINT]) for wallet [taker].
     */
    suspend fun swapOrder(mint: String, inputMint: String, amountRaw: String, taker: String): SwapOrderResponse =
        throw NotImplementedError("swapOrder(inputMint)")
}

/**
 * Verdicts with a small in-memory cache keyed by the captured address.
 * Capture calls [get] with [Depth.FAST]; the token screen asks for [Depth.FULL].
 */
interface VerdictRepository {
    /** Honors the response's `cacheTtlSec`; [forceRefresh] skips the cache. Throws [SniffApiException]. */
    suspend fun get(address: String, depth: Depth, forceRefresh: Boolean = false): VerdictResponse

    /** Last verdict for [address] if still fresh, without network. */
    fun cached(address: String): VerdictResponse?
}

/** Where an address came from. Stored in history; never contains the source text itself. */
@Serializable
enum class CaptureSource { NOTIFICATION, SHARE_TEXT, SHARE_IMAGE, PASTE, PROCESS_TEXT, QR, TILE }

@Serializable
data class HistoryEntry(
    /** The captured address (mint or pool) as extracted. */
    val address: String,
    /** Resolved mint, once a verdict arrived. */
    val mint: String? = null,
    val symbol: String? = null,
    val name: String? = null,
    val level: VerdictLevel? = null,
    val headline: String? = null,
    val source: CaptureSource,
    /** Package name of the app a notification came from; null for other sources. */
    val sourcePackage: String? = null,
    val capturedAtEpochMs: Long,
)

/** Capture history on DataStore. Capture writes through [record]. */
interface HistoryStore {
    /** Newest first. */
    val entries: Flow<List<HistoryEntry>>

    /** Inserts, or replaces the entry with the same [HistoryEntry.address] and moves it to the top. */
    suspend fun record(entry: HistoryEntry)

    suspend fun remove(address: String)
    suspend fun clear()
}

@Serializable
data class Settings(
    /** Master switch for notification capture. */
    val notificationCaptureEnabled: Boolean = true,
    /** Packages whose notifications are scanned; empty = none. */
    val allowedPackages: Set<String> = DEFAULT_ALLOWED_PACKAGES,
    val onboardingDone: Boolean = false,
    /** Preset buy amount in lamports (0.01 SOL). */
    val defaultBuyLamports: Long = 10_000_000L,
    /** v1.1: which verdict levels raise a chat-notification alert. */
    val alertFilter: AlertFilter = AlertFilter.ALL,
) {
    companion object {
        val DEFAULT_ALLOWED_PACKAGES: Set<String> = setOf(
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "org.thunderdog.challegram",
            "com.twitter.android",
            "com.discord",
            "com.whatsapp",
            "org.thoughtcrime.securesms",
            // Browsers: notifications from X/Telegram web, dex screeners, etc.
            "com.android.chrome",
            "org.mozilla.firefox",
            "com.brave.browser",
            "com.opera.browser",
            "com.microsoft.emmx",
            "com.sec.android.app.sbrowser",
        )
    }
}

/** Which captured verdicts raise an alert notification. */
@Serializable
enum class AlertFilter {
    /** Every level, including NO_RED_FLAGS and UNKNOWN. */
    ALL,

    /** Only DANGER and CAUTION. */
    RISKY_ONLY,
}

/** User settings on DataStore. */
interface SettingsStore {
    val settings: Flow<Settings>
    suspend fun update(transform: (Settings) -> Settings)
}

/** A connected wallet. */
data class WalletSession(
    /** Base58 address of the first authorized account. */
    val address: String,
    val publicKey: ByteArray,
    val label: String? = null,
    /** From the wallet's capabilities; false means buy must use the /build fallback. */
    val supportsSignTransactions: Boolean,
) {
    override fun equals(other: Any?): Boolean =
        other is WalletSession && address == other.address && label == other.label &&
            publicKey.contentEquals(other.publicKey) && supportsSignTransactions == other.supportsSignTransactions

    override fun hashCode(): Int = address.hashCode()
}

enum class WalletErrorKind {
    /** No MWA wallet is installed. */
    NO_WALLET,

    /** The user declined in the wallet. */
    DECLINED,

    /** The session ended before the request completed. After sign-and-send do NOT retry: it may have landed. */
    SESSION_CLOSED,

    /** Cancelled from our UI or by a disconnect. */
    CANCELLED,

    /** Anything else the wallet or transport reported. */
    FAILED,
}

class WalletException(val kind: WalletErrorKind, message: String, cause: Throwable? = null) :
    Exception(message, cause)

/**
 * Wallet connection and signing.
 * Every method that launches the wallet needs the foreground [ComponentActivity].
 * Failures throw [WalletException].
 */
interface WalletGateway {
    /** Null while disconnected. */
    val session: StateFlow<WalletSession?>

    /** Restores a cached session without launching the wallet. */
    suspend fun restore(): WalletSession?

    suspend fun connect(host: ComponentActivity): WalletSession

    /** Returns the 64-byte ed25519 signature of [message] by the session's account. */
    suspend fun signMessage(host: ComponentActivity, message: ByteArray): ByteArray

    /** Signs without sending (Jupiter /execute broadcasts). Returns the signed transaction bytes. */
    suspend fun signTransaction(host: ComponentActivity, transaction: ByteArray): ByteArray

    /** Forgets the session without launching the wallet. */
    suspend fun disconnect()
}
