package app.sniff.watch

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.sniff.core.model.Depth
import app.sniff.core.model.Severity
import app.sniff.core.model.Signal
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.ActivityResponse
import app.sniff.core.model.ChartResponse
import app.sniff.core.model.ChartTimeframe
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
import app.sniff.core.model.WatchCheckItem
import app.sniff.core.model.WatchCheckResponse
import app.sniff.data.Fixtures
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** In-memory Preferences store (DataStore file IO is unreliable on Windows JVMs). */
internal fun memoryStore(): DataStore<Preferences> = object : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    private val mutex = Mutex()
    override val data: Flow<Preferences> = state
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        mutex.withLock { transform(state.value).also { state.value = it } }
}

internal fun signal(id: String, severity: Severity, title: String = "title of $id") =
    Signal(id = id, severity = severity, title = title, detail = "detail", source = "tokens/{mint}/info")

/** A verdict for [mint] with the given level, signals and depth, built on the caution fixture. */
internal fun verdict(
    level: VerdictLevel,
    vararg signals: Signal,
    depth: Depth = Depth.FAST,
    mint: String = "Mint111",
    symbol: String = "WIF",
    headline: String = "headline",
): VerdictResponse {
    val base = Fixtures.caution
    return base.copy(
        mint = mint,
        token = base.token.copy(symbol = symbol, name = "$symbol token"),
        verdict = base.verdict.copy(level = level, headline = headline, depth = depth),
        signals = signals.toList(),
    )
}

internal fun snapshot(
    level: VerdictLevel?,
    danger: Set<String> = emptySet(),
    warn: Set<String> = emptySet(),
    depth: Depth? = Depth.FAST,
) = WatchSnapshot(level, danger, warn, depth)

/**
 * [SniffApi] for the watch checker. Verdicts by mint (a missing mint or an exception value fails
 * the call). [batch] answers `watchCheck`: null derives each item from [answers] (as the backend
 * would), an exception fails the call; [batchCalls] records each call.
 */
internal class FakeWatchApi(var answers: Map<String, Any> = emptyMap()) : SniffApi {
    val calls = mutableListOf<Pair<String, Depth>>()
    val batchCalls = mutableListOf<List<String>>()
    var batch: Throwable? = null
    /** Mints the batch answer leaves out entirely. */
    var omit: Set<String> = emptySet()
    var inFlight = 0
    var maxInFlight = 0
    var onCall: suspend (String) -> Unit = {}

    override suspend fun watchCheck(mints: List<String>): WatchCheckResponse {
        batchCalls += mints
        batch?.let { throw it }
        return WatchCheckResponse(
            mints.filterNot { it in omit }.map { m ->
                when (val a = answers[m]) {
                    is VerdictResponse -> WatchCheckItem(
                        mint = m,
                        level = a.verdict.level,
                        headline = a.verdict.headline,
                        signalIds = a.signals.filter { it.severity == Severity.DANGER || it.severity == Severity.WARN }.map { it.id },
                    )
                    else -> WatchCheckItem(mint = m, level = null)
                }
            },
        )
    }

    override suspend fun verdict(address: String, depth: Depth): VerdictResponse {
        synchronized(this) {
            calls += address to depth
            inFlight++
            maxInFlight = maxOf(maxInFlight, inFlight)
        }
        try {
            kotlinx.coroutines.yield()
            onCall(address)
            return when (val a = answers[address]) {
                is VerdictResponse -> a
                is Exception -> throw a
                else -> throw IllegalStateException("no answer for $address")
            }
        } finally {
            synchronized(this) { inFlight-- }
        }
    }

    override suspend fun health(): HealthResponse = error("unused")
    override suspend fun chart(mint: String, tf: ChartTimeframe): ChartResponse = error("unused")
    override suspend fun holders(mint: String): HoldersResponse = error("unused")
    override suspend fun activity(mint: String): ActivityResponse = error("unused")
    override suspend fun nonce(wallet: String): NonceResponse = error("unused")
    override suspend fun flag(request: FlagRequest): FlagResponse = error("unused")
    override suspend fun swapOrder(mint: String, lamports: Long, taker: String): SwapOrderResponse = error("unused")
    override suspend fun swapExecute(request: SwapExecuteRequest): SwapExecuteResponse = error("unused")
}
