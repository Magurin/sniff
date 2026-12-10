package app.sniff.watch

import app.sniff.core.model.Depth
import app.sniff.core.model.Severity
import app.sniff.core.model.Signal
import app.sniff.core.model.SignalIds
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse

/**
 * The "did it get worse?" decision for watched tokens. Pure functions, unit-tested.
 *
 * An alert fires when, compared with the previous check:
 * - the level got worse: NO_RED_FLAGS → CAUTION/DANGER, CAUTION → DANGER, or UNKNOWN → DANGER; or
 * - the level stayed the same (or got worse) and a new red flag appeared: a `danger` signal that
 *   was not `danger` before, or one of [CRITICAL_SIGNAL_IDS] newly at `warn`.
 *
 * Never on the first check, never when the level improved, never when the new verdict is UNKNOWN
 * (a data gap is not news), never on a partial verdict (v1.2 `verdict.partial`: some checks could
 * not run, so its CAUTION means "not checked"; it is not stored as the baseline either), and never
 * for a signal the previous check could not have seen (a full-depth-only id compared against a
 * fast-depth snapshot).
 *
 * Depth: the watchlist re-check is always `fast`, but a baseline can be `full` (a token watched
 * from its token screen, or stored by an older version). Checks of different depths are not
 * compared like for like:
 * - a deeper check than the baseline (fast → full) never alerts: it sees more by design;
 * - signals are compared only between checks of the same depth (a signal's severity can differ
 *   between depths, e.g. holder shares computed with or without pools);
 * - a shallower check (full → fast) may still alert on the level alone: a full verdict is never
 *   lower than the fast level on the same data, so a fast level above the full baseline is real.
 * A snapshot without a depth counts as `fast`.
 */
object WatchRules {

    /** Red flags that matter even at `warn`: a holder can lose money on them quickly. */
    val CRITICAL_SIGNAL_IDS: Set<String> = setOf(
        SignalIds.LIQUIDITY_REMOVED,
        SignalIds.LARGE_SELLS,
        SignalIds.HONEYPOT,
        SignalIds.MINT_AUTHORITY,
        SignalIds.FREEZE_AUTHORITY,
    )

    /** Signals the backend computes only for `depth=full` (worker/src/verdict/signals.ts FULL_SIGNALS). */
    val FULL_ONLY_SIGNAL_IDS: Set<String> = setOf(
        SignalIds.HOLDERS_TREND,
        SignalIds.TOP_HOLDERS_LABELED,
        SignalIds.INSIDER_PNL,
        SignalIds.EARLY_TRADERS_EXITED,
        SignalIds.LARGE_SELLS,
        SignalIds.LIQUIDITY_REMOVED,
    )

    /** Higher is worse; UNKNOWN has no place on the scale. */
    fun rank(level: VerdictLevel?): Int? = when (level) {
        VerdictLevel.NO_RED_FLAGS -> 0
        VerdictLevel.CAUTION -> 1
        VerdictLevel.DANGER -> 2
        VerdictLevel.UNKNOWN, null -> null
    }

    fun levelWorsened(from: VerdictLevel?, to: VerdictLevel?): Boolean {
        if (from == VerdictLevel.UNKNOWN) return to == VerdictLevel.DANGER
        val a = rank(from) ?: return false
        val b = rank(to) ?: return false
        return b > a
    }

    fun levelImproved(from: VerdictLevel?, to: VerdictLevel?): Boolean {
        val a = rank(from) ?: return false
        val b = rank(to) ?: return false
        return b < a
    }

    /** Red flags in [current] that [previous] did not have, danger before warn, one per id. */
    fun newRedFlags(previous: WatchSnapshot, current: VerdictResponse): List<Signal> =
        current.signals
            .filter { s ->
                val comparable = s.id !in FULL_ONLY_SIGNAL_IDS || previous.depth == Depth.FULL
                comparable && when (s.severity) {
                    Severity.DANGER -> s.id !in previous.dangerIds
                    Severity.WARN -> s.id in CRITICAL_SIGNAL_IDS && s.id !in previous.dangerIds && s.id !in previous.warnIds
                    Severity.INFO, Severity.OK -> false
                }
            }
            .sortedBy { if (it.severity == Severity.DANGER) 0 else 1 }
            .distinctBy { it.id }

    /** True when checks at [previous] and [current] depth compare like for like (null = fast). */
    fun sameDepth(previous: Depth?, current: Depth): Boolean = (previous ?: Depth.FAST) == current

    /** True when [current] is a deeper check than the baseline at [previous] (null = fast). */
    fun deeper(previous: Depth?, current: Depth): Boolean = current == Depth.FULL && (previous ?: Depth.FAST) != Depth.FULL

    /** Null when no alert is due. [previous] is null before the first check. */
    fun assess(previous: WatchSnapshot?, current: VerdictResponse): WatchAlert? {
        val from = previous?.level ?: return null
        if (current.verdict.partial) return null
        val to = current.verdict.level
        if (to == VerdictLevel.UNKNOWN) return null
        if (deeper(previous.depth, current.verdict.depth)) return null
        if (levelImproved(from, to)) return null
        val worsened = levelWorsened(from, to)
        // After UNKNOWN there was nothing to compare signals with: only a jump to DANGER counts.
        if (from == VerdictLevel.UNKNOWN && !worsened) return null
        val fresh = if (sameDepth(previous.depth, current.verdict.depth)) newRedFlags(previous, current) else emptyList()
        if (!worsened && fresh.isEmpty()) return null
        return WatchAlert(from, to, worsened, fresh, reasonFor(fresh, current))
    }

    private fun reasonFor(fresh: List<Signal>, current: VerdictResponse): String {
        fresh.firstOrNull()?.title?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        current.signals
            .firstOrNull { it.severity == Severity.DANGER || it.severity == Severity.WARN }
            ?.title?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { return it }
        return current.verdict.headline.trim()
    }

    /**
     * Applies a fresh verdict to [token]: the updated entry to store and the alert to post, if any.
     * A level change that is not an alert (improvement, UNKNOWN in either direction) still sets
     * the "changed" marker, but only between checks of the same depth: a new depth just becomes
     * the baseline. An unchanged check keeps the previous unseen marker. A partial verdict changes
     * nothing: the next run asks again.
     */
    fun afterCheck(token: WatchedToken, verdict: VerdictResponse, now: Long): Pair<WatchedToken, WatchAlert?> {
        if (verdict.verdict.partial) return token to null
        val alert = assess(token.snapshot, verdict)
        val previousLevel = token.level.takeIf { token.lastCheckedAt != null }
        val levelChanged = previousLevel != null && previousLevel != verdict.verdict.level &&
            sameDepth(token.lastDepth, verdict.verdict.depth)
        val change = when {
            alert != null -> WatchChange(alert.from, alert.to, worse = true, reason = alert.reason, at = now)
            levelChanged -> WatchChange(previousLevel, verdict.verdict.level, worse = false, at = now)
            else -> token.change
        }
        return token.withVerdict(verdict, now).copy(change = change) to alert
    }

    /** List order: unseen changes first, then by risk (danger, caution, unknown, no red flags), newest added first. */
    fun displayOrder(items: List<WatchedToken>): List<WatchedToken> =
        items.sortedWith(
            compareBy<WatchedToken> { if (it.change != null) 0 else 1 }
                .thenBy { riskOrder(it.level) }
                .thenByDescending { it.addedAt },
        )

    fun riskOrder(level: VerdictLevel?): Int = when (level) {
        VerdictLevel.DANGER -> 0
        VerdictLevel.CAUTION -> 1
        VerdictLevel.UNKNOWN, null -> 2
        VerdictLevel.NO_RED_FLAGS -> 3
    }
}

/** Texts of a watch alert notification. Android-free for unit tests. */
data class WatchAlertContent(val title: String, val text: String, val bigText: String) {
    companion object {
        const val ATTRIBUTION = "Data: CoinGecko"

        fun levelLabel(level: VerdictLevel): String = when (level) {
            VerdictLevel.DANGER -> "Danger"
            VerdictLevel.CAUTION -> "Caution"
            VerdictLevel.NO_RED_FLAGS -> "No red flags"
            VerdictLevel.UNKNOWN -> "Unknown"
        }

        fun of(token: WatchedToken, alert: WatchAlert): WatchAlertContent {
            val symbol = token.displaySymbol
            val title = if (alert.levelWorsened) {
                "$symbol got worse: ${levelLabel(alert.from)} → ${levelLabel(alert.to)}"
            } else {
                "$symbol has a new red flag"
            }
            val big = buildString {
                append(alert.reason)
                alert.newSignals.map { it.title.trim() }
                    .filter { it.isNotEmpty() && it != alert.reason }
                    .distinct()
                    .take(2)
                    .forEach { append("\n• ").append(it) }
                append('\n').append(ATTRIBUTION)
            }
            return WatchAlertContent(title, alert.reason, big)
        }
    }
}
