package app.sniff.watch

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.sniff.core.model.Depth
import app.sniff.core.model.Severity
import app.sniff.core.model.Signal
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictRepository
import app.sniff.core.model.VerdictResponse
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

/** Verdicts by mint; a missing mint or an exception value fails the call. */
internal class FakeVerdicts(var answers: Map<String, Any> = emptyMap()) : VerdictRepository {
    val calls = mutableListOf<Pair<String, Depth>>()
    var inFlight = 0
    var maxInFlight = 0
    var onCall: suspend (String) -> Unit = {}

    override suspend fun get(address: String, depth: Depth, forceRefresh: Boolean): VerdictResponse {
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

    override fun cached(address: String): VerdictResponse? = null
}
