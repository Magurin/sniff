package app.sniff.core.model

import kotlinx.serialization.Serializable

// v1.2: POST /v1/watch/check, the batch re-check for the watchlist (contracts/api.md).

/** Body of `POST /v1/watch/check`: 1–50 unique mints. */
@Serializable
data class WatchCheckRequest(val mints: List<String>)

/** One mint's current `fast` verdict summary. */
@Serializable
data class WatchCheckItem(
    val mint: String,
    /** Null when the backend could not compute a verdict for this mint. */
    val level: VerdictLevel? = null,
    val headline: String? = null,
    /** Ids of the verdict's `danger` and `warn` signals (severity is not included). */
    val signalIds: List<String> = emptyList(),
    /** Always `fast`, so consecutive checks are comparable. */
    val depth: Depth = Depth.FAST,
    val asOf: String? = null,
)

@Serializable
data class WatchCheckResponse(
    val items: List<WatchCheckItem>,
    val attribution: Attribution? = null,
)
