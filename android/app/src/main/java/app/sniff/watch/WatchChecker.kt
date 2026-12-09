package app.sniff.watch

import app.sniff.core.model.Depth
import app.sniff.core.model.VerdictRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.coroutines.cancellation.CancellationException

/** Where alerts go: [WatchNotifier] in the app, a list in tests. */
fun interface WatchAlertSink {
    fun post(token: WatchedToken, alert: WatchAlert)
}

/** Outcome of one re-check run. */
data class WatchCheckResult(
    val total: Int,
    val checked: Int,
    val failed: Int,
    val alerts: List<Pair<WatchedToken, WatchAlert>> = emptyList(),
    /** True when the list is longer than [WatchChecker.MAX_TOKENS] and nothing was checked. */
    val skipped: Boolean = false,
    /** First failure, for the UI message. */
    val firstError: Throwable? = null,
)

/**
 * Re-checks every watched token and posts an alert for each one that got worse (see [WatchRules]).
 * Used by [WatchWorker] every ~15 minutes and by "Check now" on the watchlist.
 *
 * Depth: `full` while the list has at most [FULL_DEPTH_MAX_TOKENS] tokens, so that the
 * full-only red flags (liquidity removed, large sells) can alert; `fast` above that to keep
 * backend load bounded. Set [FULL_DEPTH_MAX_TOKENS] to 0 for fast-only.
 */
class WatchChecker(
    private val store: WatchlistStore,
    private val verdicts: VerdictRepository,
    private val alerts: WatchAlertSink,
    private val clock: () -> Long = System::currentTimeMillis,
    private val concurrency: Int = 3,
) {
    suspend fun checkAll(forceRefresh: Boolean = false): WatchCheckResult {
        val items = store.current()
        if (items.isEmpty()) return WatchCheckResult(0, 0, 0)
        if (items.size > MAX_TOKENS) return WatchCheckResult(items.size, 0, 0, skipped = true)

        val depth = depthFor(items.size)
        val gate = Semaphore(concurrency)
        val outcomes = coroutineScope {
            items.map { token ->
                async {
                    gate.withPermit {
                        try {
                            Result.success(verdicts.get(token.mint, depth, forceRefresh))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                    }
                }
            }.awaitAll()
        }

        val posted = mutableListOf<Pair<WatchedToken, WatchAlert>>()
        var failed = 0
        var firstError: Throwable? = null
        items.zip(outcomes).forEach { (token, outcome) ->
            val verdict = outcome.getOrElse { e ->
                failed++
                if (firstError == null) firstError = e
                return@forEach
            }
            var alert: WatchAlert? = null
            // Decide against the stored entry inside the atomic update, not the copy read above.
            val updated = store.update(token.mint) { current ->
                val (next, a) = WatchRules.afterCheck(current, verdict, clock())
                alert = a
                next
            }
            val a = alert
            if (updated != null && a != null) posted += updated to a
        }
        posted.forEach { (token, alert) -> alerts.post(token, alert) }
        return WatchCheckResult(items.size, items.size - failed, failed, posted, firstError = firstError)
    }

    companion object {
        /** Above this many tokens the run is skipped (backend rate limits). */
        const val MAX_TOKENS = 50

        /** Up to this many tokens are checked at `full` depth; more at `fast`. */
        const val FULL_DEPTH_MAX_TOKENS = 5

        fun depthFor(count: Int): Depth = if (count <= FULL_DEPTH_MAX_TOKENS) Depth.FULL else Depth.FAST
    }
}
