package app.sniff.watch

import app.sniff.core.model.Depth
import app.sniff.core.model.Severity
import app.sniff.core.model.Signal
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import kotlinx.serialization.Serializable

/**
 * A token on the watchlist, keyed by [mint]. Stores only what the re-check needs to decide
 * "did it get worse?" plus what a list row shows.
 */
@Serializable
data class WatchedToken(
    val mint: String,
    val symbol: String? = null,
    val name: String? = null,
    val imageUrl: String? = null,
    /** Level from the last check, or from the list the token was added from. */
    val level: VerdictLevel? = null,
    val headline: String? = null,
    /** Ids of signals with severity `danger` at the last check. */
    val dangerSignalIds: List<String> = emptyList(),
    /** Ids of signals with severity `warn` at the last check. */
    val warnSignalIds: List<String> = emptyList(),
    /** Depth of the verdict the signal ids came from. */
    val lastDepth: Depth? = null,
    val addedAt: Long,
    /** When a verdict was last stored. Null until the first check, which never alerts. */
    val lastCheckedAt: Long? = null,
    /** Last noteworthy change; shown as a marker until the user opens the token. */
    val change: WatchChange? = null,
) {
    /** What the next check compares against; null before the first check. */
    val snapshot: WatchSnapshot?
        get() = if (lastCheckedAt == null) null else WatchSnapshot(level, dangerSignalIds.toSet(), warnSignalIds.toSet(), lastDepth)

    val displaySymbol: String
        get() = symbol?.trim()?.takeIf { it.isNotEmpty() && it != "?" } ?: shortMint(mint)

    companion object {
        fun shortMint(mint: String): String = if (mint.length <= 10) mint else mint.take(4) + "…" + mint.takeLast(4)

        /**
         * An entry seeded from a verdict, so the first background check can already compare.
         * A partial verdict (some checks could not run) is no baseline: the entry then waits for
         * its first background check, like one added without a verdict.
         */
        fun fromVerdict(v: VerdictResponse, now: Long): WatchedToken {
            val token = WatchedToken(
                mint = v.mint,
                symbol = v.token.symbol,
                name = v.token.name,
                imageUrl = v.token.imageUrl,
                addedAt = now,
            )
            return if (v.verdict.partial) token else token.withVerdict(v, now)
        }
    }
}

/** Copies the verdict's level, signal ids and token metadata in, marking it checked at [now]. */
fun WatchedToken.withVerdict(v: VerdictResponse, now: Long): WatchedToken = copy(
    symbol = v.token.symbol.ifBlank { symbol.orEmpty() }.ifBlank { null },
    name = v.token.name.ifBlank { name.orEmpty() }.ifBlank { null },
    imageUrl = v.token.imageUrl ?: imageUrl,
    level = v.verdict.level,
    headline = v.verdict.headline,
    dangerSignalIds = v.signals.idsOf(Severity.DANGER),
    warnSignalIds = v.signals.idsOf(Severity.WARN),
    lastDepth = v.verdict.depth,
    lastCheckedAt = now,
)

private fun List<Signal>.idsOf(severity: Severity): List<String> = filter { it.severity == severity }.map { it.id }.distinct()

/** The part of a past verdict the worse-check compares against. */
data class WatchSnapshot(
    val level: VerdictLevel?,
    val dangerIds: Set<String> = emptySet(),
    val warnIds: Set<String> = emptySet(),
    val depth: Depth? = null,
)

/** A change found by a re-check, for the list marker. */
@Serializable
data class WatchChange(
    val from: VerdictLevel? = null,
    val to: VerdictLevel? = null,
    /** True when it raised an alert (got worse); false for an improvement or a neutral change. */
    val worse: Boolean,
    /** Title of the new red flag behind an alert, if any. */
    val reason: String? = null,
    val at: Long,
)

/** Why a watched token got worse. */
data class WatchAlert(
    val from: VerdictLevel,
    val to: VerdictLevel,
    /** True when the level itself got worse; false when only a new red flag appeared. */
    val levelWorsened: Boolean,
    /** Red flags that were not there at the previous check, most severe first. */
    val newSignals: List<Signal>,
    /** One line for the notification: the first new red flag, else the top current one, else the headline. */
    val reason: String,
)
