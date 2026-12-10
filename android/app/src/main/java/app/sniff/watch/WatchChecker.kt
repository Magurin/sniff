package app.sniff.watch

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.Depth
import app.sniff.core.model.SniffApi
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.WatchCheckItem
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
    /**
     * Tokens left for a later run because of the per-run verdict budget
     * ([WatchChecker.MAX_VERDICTS_PER_RUN]); neither checked nor failed. The least recently
     * checked go first, so every token gets its turn.
     */
    val deferred: Int = 0,
)

/**
 * Re-checks every watched token and posts an alert for each one that got worse (see [WatchRules]).
 * Used by [WatchWorker] about every [WatchScheduler.INTERVAL_MINUTES] minutes and by "Check now".
 *
 * Cost: one `POST /v1/watch/check` per run (contract v1.2), which answers every mint with its
 * current `fast` level and red-flag ids, mostly from the backend's cache. A full verdict is
 * fetched only for a token whose answer differs from its stored baseline (or that has no `fast`
 * baseline yet), at most [MAX_VERDICTS_PER_RUN] per run, so alerts keep their exact red flags.
 * Always `fast` depth, so consecutive checks compare like for like.
 *
 * Fallback while the batch endpoint is not deployed (404): per-token `fast` verdicts, at most
 * [MAX_VERDICTS_PER_RUN] per run, least recently checked first.
 */
class WatchChecker(
    private val store: WatchlistStore,
    private val api: SniffApi,
    private val alerts: WatchAlertSink,
    private val clock: () -> Long = System::currentTimeMillis,
    private val concurrency: Int = 3,
    private val maxVerdictsPerRun: Int = MAX_VERDICTS_PER_RUN,
) {
    /**
     * [forceRefresh] is kept for callers ("Check now"); every run already asks the backend, which
     * decides from its own cache what to recompute.
     */
    @Suppress("UNUSED_PARAMETER")
    suspend fun checkAll(forceRefresh: Boolean = false): WatchCheckResult {
        val items = store.current().distinctBy { it.mint }
        if (items.isEmpty()) return WatchCheckResult(0, 0, 0)
        if (items.size > MAX_TOKENS) return WatchCheckResult(items.size, 0, 0, skipped = true)

        val batch: Map<String, WatchCheckItem>? = try {
            api.watchCheck(items.map { it.mint }).items.associateBy { it.mint }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SniffApiException) {
            if (!batchUnavailable(e)) return WatchCheckResult(items.size, 0, items.size, firstError = e)
            null
        } catch (_: NotImplementedError) {
            null
        }
        return if (batch != null) fromBatch(items, batch) else perToken(items)
    }

    /** Batch answer: unchanged tokens are done; changed ones get a fast verdict within the budget. */
    private suspend fun fromBatch(items: List<WatchedToken>, batch: Map<String, WatchCheckItem>): WatchCheckResult {
        var checked = 0
        var failed = 0
        var firstError: Throwable? = null
        val changed = mutableListOf<WatchedToken>()
        val now = clock()
        for (token in items) {
            val item = batch[token.mint]
            if (item?.level == null) {
                failed++
                if (firstError == null) firstError = SniffApiException(ApiErrorCode.UPSTREAM, "No verdict for this token right now")
                continue
            }
            if (needsVerdict(token, item)) {
                changed += token
            } else {
                // Same level and red flags as the baseline: just note the check.
                store.update(token.mint) { it.copy(lastCheckedAt = now, headline = item.headline ?: it.headline) }
                checked++
            }
        }
        val run = verdicts(changed)
        return WatchCheckResult(
            total = items.size,
            checked = checked + run.checked,
            failed = failed + run.failed,
            alerts = run.alerts,
            firstError = firstError ?: run.firstError,
            deferred = run.deferred,
        )
    }

    /** Fallback without the batch endpoint. */
    private suspend fun perToken(items: List<WatchedToken>): WatchCheckResult {
        val run = verdicts(items)
        return WatchCheckResult(items.size, run.checked, run.failed, run.alerts, firstError = run.firstError, deferred = run.deferred)
    }

    private class Run(
        val checked: Int,
        val failed: Int,
        val alerts: List<Pair<WatchedToken, WatchAlert>>,
        val firstError: Throwable?,
        val deferred: Int,
    )

    /**
     * Fetches a `fast` verdict for up to [maxVerdictsPerRun] of [tokens] (least recently checked
     * first) and applies [WatchRules.afterCheck]. Straight from the API: the app's verdict cache
     * may hold a `full` verdict, which must not become the watch baseline.
     */
    private suspend fun verdicts(tokens: List<WatchedToken>): Run {
        if (tokens.isEmpty()) return Run(0, 0, emptyList(), null, 0)
        val picked = tokens.sortedBy { it.lastCheckedAt ?: Long.MIN_VALUE }.take(maxVerdictsPerRun)
        val gate = Semaphore(concurrency)
        val outcomes = coroutineScope {
            picked.map { token ->
                async {
                    gate.withPermit {
                        try {
                            Result.success(api.verdict(token.mint, Depth.FAST))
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
        picked.zip(outcomes).forEach { (token, outcome) ->
            val verdict = outcome.getOrElse { e ->
                failed++
                if (firstError == null) firstError = e
                return@forEach
            }
            apply(token, verdict)?.let { posted += it }
        }
        posted.forEach { (token, alert) -> alerts.post(token, alert) }
        return Run(picked.size - failed, failed, posted, firstError, tokens.size - picked.size)
    }

    /** Decides against the stored entry inside the atomic update, not the copy read before. */
    private suspend fun apply(token: WatchedToken, verdict: VerdictResponse): Pair<WatchedToken, WatchAlert>? {
        var alert: WatchAlert? = null
        val updated = store.update(token.mint) { current ->
            val (next, a) = WatchRules.afterCheck(current, verdict, clock())
            alert = a
            next
        }
        val a = alert
        return if (updated != null && a != null) updated to a else null
    }

    companion object {
        /** Above this many tokens the run is skipped (the batch endpoint takes at most 50). */
        const val MAX_TOKENS = 50

        /** Per-run budget of single-token verdicts (changed tokens, or the fallback). */
        const val MAX_VERDICTS_PER_RUN = 10

        /** True when [token]'s stored baseline cannot vouch for [item]: a verdict is needed. */
        fun needsVerdict(token: WatchedToken, item: WatchCheckItem): Boolean {
            if (token.lastCheckedAt == null) return true
            // A full (or unknown-depth) baseline is replaced by a fast one once.
            if (token.lastDepth != Depth.FAST || item.depth != Depth.FAST) return true
            if (token.level != item.level) return true
            return (token.dangerSignalIds + token.warnSignalIds).toSet() != item.signalIds.toSet()
        }

        /** The batch endpoint is not deployed yet (or refuses this list): use single verdicts. */
        fun batchUnavailable(e: SniffApiException): Boolean =
            e.httpStatus == 404 || e.httpStatus == 405 || e.httpStatus == 501 ||
                e.code == ApiErrorCode.NOT_FOUND || e.code == ApiErrorCode.BAD_REQUEST
    }
}
