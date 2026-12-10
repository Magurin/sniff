package app.sniff.ui.components

import app.sniff.core.model.VerdictLevel

/**
 * Verdicts the user has just felt ([VerdictArrivalHaptic]), by mint, for the whole process. A
 * hand-off from one surface to another (the sheet's "Full report", the share overlay opening the
 * app) shows the same verdict again in a new composition; without this it would buzz twice within
 * a second. The memory expires after [WINDOW_MS], so opening the token later (history, watchlist,
 * a notification) still gives the arrival tick, and a change of level always does.
 */
object FeltVerdicts {
    const val WINDOW_MS = 45_000L
    private const val CAP = 20

    private val felt = LinkedHashMap<String, Pair<VerdictLevel, Long>>()

    /** Whether [level] for [mint] was felt less than [WINDOW_MS] before [nowMs] (elapsed realtime). */
    @Synchronized
    fun recentlyFelt(mint: String?, level: VerdictLevel?, nowMs: Long): Boolean {
        if (mint == null || level == null) return false
        val (lvl, at) = felt[mint] ?: return false
        return lvl == level && nowMs - at in 0 until WINDOW_MS
    }

    /** Remembers that [level] for [mint] was felt at [nowMs]; keeps the [CAP] most recent mints. */
    @Synchronized
    fun record(mint: String?, level: VerdictLevel?, nowMs: Long) {
        if (mint == null || level == null) return
        felt.remove(mint)
        felt[mint] = level to nowMs
        while (felt.size > CAP) felt.remove(felt.keys.first())
    }

    @Synchronized
    internal fun clear() = felt.clear()
}
