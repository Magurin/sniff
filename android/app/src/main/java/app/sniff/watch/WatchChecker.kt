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
    /** First failure, for the UI message. */
    val firstError: Throwable? = null,
    /**
     * Tokens left for a later run: beyond the per-run verdict budget
     * ([WatchChecker.MAX_VERDICTS_PER_RUN]) or beyond [WatchChecker.MAX_TOKENS] on a list stored
     * by an older version. Neither checked nor failed. The least recently checked go first, so
     * every token gets its turn.
     */
    val deferred: Int = 0,
    /**
     * Tokens the backend had no verdict for right now (a batch item without a level, or a
     * partial verdict). Not failures and not news: the next run asks again.
     */
    val pending: Int = 0,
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
        val all = store.current().distinctBy { it.mint }
        if (all.isEmpty()) return WatchCheckResult(0, 0, 0)
        // Adds stop at MAX_TOKENS, but a list from an older version can be longer: check the
        // least recently checked MAX_TOKENS (the batch endpoint takes at most 50), the rest next run.
        val items = if (all.size <= MAX_TOKENS) all else leastRecentlyChecked(all).take(MAX_TOKENS)
        val overflow = all.size - items.size
        return checkItems(items).let { it.copy(total = all.size, deferred = it.deferred + overflow) }
    }

    private suspend fun checkItems(items: List<WatchedToken>): WatchCheckResult {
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
        var pending = 0
        val changed = mutableListOf<WatchedToken>()
        val now = clock()
        for (token in items) {
            val item = batch[token.mint]
            if (item == null) {
                // The backend left this mint out of its answer: a failure for this token.
                failed++
                continue
            }
            if (item.level == null) {
                // "No verdict right now": not news and not an error; ask again next run.
                pending++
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
        val error = run.firstError
            ?: if (failed > 0) SniffApiException(ApiErrorCode.UPSTREAM, "No answer for some tokens right now") else null
        return WatchCheckResult(
            total = items.size,
            checked = checked + run.checked,
            failed = failed + run.failed,
            alerts = run.alerts,
            firstError = error,
            deferred = run.deferred,
            pending = pending + run.pending,
        )
    }

    /** Fallback without the batch endpoint. */
    private suspend fun perToken(items: List<WatchedToken>): WatchCheckResult {
        val run = verdicts(items)
        return WatchCheckResult(
            items.size, run.checked, run.failed, run.alerts,
            firstError = run.firstError, deferred = run.deferred, pending = run.pending,
        )
    }

    private class Run(
        val checked: Int,
        val failed: Int,
        val alerts: List<Pair<WatchedToken, WatchAlert>>,
        val firstError: Throwable?,
        val deferred: Int,
        val pending: Int = 0,
    )

    /**
     * Fetches a `fast` verdict for up to [maxVerdictsPerRun] of [tokens] (least recently checked
     * first) and applies [WatchRules.afterCheck]. Straight from the API: the app's verdict cache
     * may hold a `full` verdict, which must not become the watch baseline. A partial verdict is
     * neither applied nor a failure: it counts as pending and the next run asks again.
     */
    private suspend fun verdicts(tokens: List<WatchedToken>): Run {
        if (tokens.isEmpty()) return Run(0, 0, emptyList(), null, 0)
        val picked = leastRecentlyChecked(tokens).take(maxVerdictsPerRun)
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
        var pending = 0
        var firstError: Throwable? = null
        picked.zip(outcomes).forEach { (token, outcome) ->
            val verdict = outcome.getOrElse { e ->
                failed++
                if (firstError == null) firstError = e
                return@forEach
            }
            if (verdict.verdict.partial) {
                pending++
                return@forEach
            }
            apply(token, verdict)?.let { posted += it }
        }
        posted.forEach { (token, alert) -> alerts.post(token, alert) }
        return Run(picked.size - failed - pending, failed, posted, firstError, tokens.size - picked.size, pending)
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
        /**
         * The most tokens one run checks (the batch endpoint takes at most 50); also the
         * watchlist's size limit ([WatchlistStore.MAX_WATCHED]).
         */
        const val MAX_TOKENS = 50

        /** Never-checked first, then oldest check first. */
        fun leastRecentlyChecked(tokens: List<WatchedToken>): List<WatchedToken> =
            tokens.sortedBy { it.lastCheckedAt ?: Long.MIN_VALUE }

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
