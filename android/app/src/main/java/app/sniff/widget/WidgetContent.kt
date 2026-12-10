package app.sniff.widget

import app.sniff.core.model.HistoryEntry
import app.sniff.core.model.VerdictLevel
import app.sniff.ui.components.Format
import app.sniff.ui.components.VerdictSummary
import app.sniff.watch.WatchedToken
import java.time.Duration
import java.time.Instant

/** What the widget lists: the watchlist, else the latest checks, else nothing yet. */
enum class WidgetMode { WATCHLIST, RECENT, EMPTY }

/** One tappable row: a token, its level and when it was last looked at. */
data class WidgetRow(
    /** Mint (or captured pool address) the row opens in the token screen. */
    val target: String,
    val symbol: String,
    val level: VerdictLevel?,
    val levelLabel: String,
    /** The watchlist's "changed" marker is set (cleared once the token is opened). */
    val changed: Boolean,
    /** The change raised an alert (the token got worse). */
    val worse: Boolean,
    /** Compact age of the last check (`5m`, `3h`), or null before the first check. */
    val age: String?,
    /** Whole row for screen readers. */
    val contentDescription: String,
)

data class WidgetContent(
    val mode: WidgetMode,
    val rows: List<WidgetRow>,
    /** Watched tokens that did not fit. */
    val more: Int = 0,
)

/**
 * Pure mapping from the local stores to widget rows. No network: the widget only shows what the
 * background re-check and capture already stored.
 */
object WidgetContentMapper {
    /** Watched tokens the widget shows at most. */
    const val MAX_WATCHED = 4

    /** Latest checks shown while the watchlist is empty. */
    const val MAX_RECENT = 3

    /**
     * [watched] newest added first and [history] newest first, as the stores return them.
     * [maxRows] is what fits the current widget size (see [WidgetLayout.rowsFor]).
     */
    fun map(
        watched: List<WatchedToken>,
        history: List<HistoryEntry>,
        now: Long,
        maxRows: Int = MAX_WATCHED,
    ): WidgetContent {
        val cap = maxRows.coerceAtLeast(1)
        val tokens = watched.distinctBy { it.mint }
        if (tokens.isNotEmpty()) {
            val limit = minOf(cap, MAX_WATCHED)
            // Changed tokens first (latest change on top), the rest keep the watchlist order.
            val ordered = tokens.filter { it.change != null }.sortedByDescending { it.change?.at ?: 0L } +
                tokens.filter { it.change == null }
            val shown = ordered.take(limit)
            return WidgetContent(WidgetMode.WATCHLIST, shown.map { watchedRow(it, now) }, more = tokens.size - shown.size)
        }
        val recent = history.distinctBy { it.mint ?: it.address }.take(minOf(cap, MAX_RECENT))
        if (recent.isNotEmpty()) return WidgetContent(WidgetMode.RECENT, recent.map { recentRow(it, now) })
        return WidgetContent(WidgetMode.EMPTY, emptyList())
    }

    private fun watchedRow(token: WatchedToken, now: Long): WidgetRow {
        val change = token.change
        return row(
            target = token.mint,
            symbol = token.displaySymbol,
            level = token.level,
            changed = change != null,
            worse = change?.worse == true,
            at = token.lastCheckedAt,
            now = now,
        )
    }

    private fun recentRow(entry: HistoryEntry, now: Long): WidgetRow = row(
        target = entry.mint ?: entry.address,
        symbol = entry.symbol?.trim()?.takeIf { it.isNotEmpty() && it != "?" } ?: WatchedToken.shortMint(entry.mint ?: entry.address),
        level = entry.level,
        changed = false,
        worse = false,
        at = entry.capturedAtEpochMs,
        now = now,
    )

    private fun row(
        target: String,
        symbol: String,
        level: VerdictLevel?,
        changed: Boolean,
        worse: Boolean,
        at: Long?,
        now: Long,
    ): WidgetRow {
        val label = VerdictSummary.levelLabel(level)
        val age = at?.let { Format.age(Instant.ofEpochMilli(it), Instant.ofEpochMilli(now)) }
        val spoken = buildList {
            add(symbol)
            add(label)
            if (worse) add("got worse") else if (changed) add("changed")
            add(at?.let { "checked " + spokenAgo(it, now) } ?: "not checked yet")
        }.joinToString(", ")
        return WidgetRow(target, symbol, level, label, changed, worse, age, spoken)
    }

    /** "5 minutes ago" for screen readers ("5m" would be read as metres). */
    fun spokenAgo(at: Long, now: Long): String {
        val d = Duration.ofMillis((now - at).coerceAtLeast(0))
        fun unit(n: Long, word: String) = "$n $word${if (n == 1L) "" else "s"} ago"
        return when {
            d.toMinutes() < 1 -> "just now"
            d.toHours() < 1 -> unit(d.toMinutes(), "minute")
            d.toDays() < 1 -> unit(d.toHours(), "hour")
            else -> unit(d.toDays(), "day")
        }
    }
}

/** Size arithmetic of the widget layout, in dp. Kept here so it is unit tested with the mapping. */
object WidgetLayout {
    const val PADDING_V = 8
    const val HEADER = 28
    const val SECTION_LABEL = 16
    const val FOOTER = 14
    const val ROW = 26

    /** Narrower than this, rows drop the age column. */
    const val NARROW_WIDTH = 200

    /** Rows that fit [heightDp]; at least one, at most [WidgetContentMapper.MAX_WATCHED]. */
    fun rowsFor(heightDp: Float, withSectionLabel: Boolean = false): Int {
        val free = heightDp - 2 * PADDING_V - HEADER - FOOTER - (if (withSectionLabel) SECTION_LABEL else 0)
        return (free / ROW).toInt().coerceIn(1, WidgetContentMapper.MAX_WATCHED)
    }
}
