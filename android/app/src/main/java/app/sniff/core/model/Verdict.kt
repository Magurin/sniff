package app.sniff.core.model

import kotlinx.serialization.Serializable

// DTOs for GET /v1/token/{address}/verdict. Source of truth: contracts/api.md (frozen after G0).
// Money and percent values are decimal strings on the wire; keep them as strings and format in the UI.

@Serializable
data class VerdictResponse(
    val mint: String,
    val resolvedFrom: ResolvedFrom,
    val token: TokenInfo,
    val market: Market,
    val verdict: Verdict,
    val signals: List<Signal>,
    val exit: ExitCost,
    val community: Community,
    val attribution: Attribution,
    val asOf: String,
    val cacheTtlSec: Int,
    /**
     * v1.2 caching: true when the backend served this from its cache past the TTL because
     * CoinGecko was unreachable. Fresh responses omit it.
     */
    val stale: Boolean = false,
)

/** Unknown values decode as [TOKEN] ([ResolvedFromSerializer]). */
@Serializable(with = ResolvedFromSerializer::class)
enum class ResolvedFrom(val wire: String) {
    TOKEN("token"),
    POOL("pool"),
}

@Serializable
data class TokenInfo(
    val name: String,
    val symbol: String,
    val decimals: Int,
    val imageUrl: String? = null,
    val coingeckoCoinId: String? = null,
    val gtVerified: Boolean = false,
)

@Serializable
data class Market(
    val priceUsd: String? = null,
    val fdvUsd: String? = null,
    val liquidityUsd: String? = null,
    val volume24hUsd: String? = null,
    val priceChange: PriceChange,
    val mainPool: MainPool? = null,
)

@Serializable
data class PriceChange(
    val m5: String? = null,
    val h1: String? = null,
    val h24: String? = null,
)

@Serializable
data class MainPool(
    val address: String,
    val dex: String,
    val name: String,
    /** ISO-8601 UTC, or null when CoinGecko does not know the pool age. */
    val createdAt: String? = null,
)

@Serializable
data class Verdict(
    val level: VerdictLevel,
    /** 0–100, higher = fewer red flags. Informational only; [level] is authoritative. */
    val score: Int,
    val headline: String,
    val depth: Depth,
    /** v1.2: true when a core CoinGecko call failed and some checks were skipped. Never NO_RED_FLAGS. */
    val partial: Boolean = false,
    /**
     * v1.2: on `depth=full`, the level the fast check gives on the same data. Never higher than
     * [level]; when lower, the full check found more.
     */
    val fastLevel: VerdictLevel? = null,
)

/** Unknown values decode as [UNKNOWN] ([VerdictLevelSerializer]); stored JSON uses these names. */
@Serializable(with = VerdictLevelSerializer::class)
enum class VerdictLevel {
    DANGER,
    CAUTION,
    NO_RED_FLAGS,
    UNKNOWN,
}

/** Unknown values decode as [FAST] ([DepthSerializer]). */
@Serializable(with = DepthSerializer::class)
enum class Depth(val wire: String) {
    FAST("fast"),
    FULL("full"),
}

@Serializable
data class Signal(
    /** One of [SignalIds]; clients must tolerate ids they do not know. */
    val id: String,
    val severity: Severity,
    val title: String,
    val detail: String,
    val value: String? = null,
    /** CoinGecko endpoint path template the fact came from, e.g. `tokens/{mint}/info`. */
    val source: String,
    /** v1.1: one plain-English line on why this fact matters to a buyer. */
    val why: String? = null,
)

/**
 * Wire order of [VerdictResponse.signals]: danger, warn, info, ok. Unknown values decode as
 * [INFO] ([SeveritySerializer]): the signal stays visible as a note.
 */
@Serializable(with = SeveritySerializer::class)
enum class Severity(val wire: String) {
    DANGER("danger"),
    WARN("warn"),
    INFO("info"),
    OK("ok"),
}

object SignalIds {
    const val MINT_AUTHORITY = "mint_authority"
    const val FREEZE_AUTHORITY = "freeze_authority"
    const val HONEYPOT = "honeypot"
    const val LIQUIDITY = "liquidity"
    const val POOL_AGE = "pool_age"
    const val TOP10_SHARE = "top10_share"
    const val DEV_SHARE = "dev_share"
    const val SELL_PRESSURE = "sell_pressure"
    const val FDV_LIQUIDITY = "fdv_liquidity"
    const val GT_SCORE = "gt_score"
    const val LAUNCHPAD = "launchpad"
    const val EXIT_COST = "exit_cost"
    const val UNIQUE_BUYERS = "unique_buyers"
    const val HOLDERS_TREND = "holders_trend"
    const val TOP_HOLDERS_LABELED = "top_holders_labeled"
    const val INSIDER_PNL = "insider_pnl"
    const val EARLY_TRADERS_EXITED = "early_traders_exited"
    const val LARGE_SELLS = "large_sells"
    const val LIQUIDITY_REMOVED = "liquidity_removed"
    const val PRICE_SPIKE = "price_spike"

    // v1.2
    const val FEW_SELLERS = "few_sellers"
    const val PRICE_CRASH = "price_crash"
    const val DRAWDOWN = "drawdown"
    const val FAKE_LIQUIDITY = "fake_liquidity"
    const val IMPERSONATION = "impersonation"
    const val LP_UNLOCKED = "lp_unlocked"
    const val TOP40_SHARE = "top40_share"
    const val BONDING_CURVE = "bonding_curve"

    // v1.4
    const val BORROWED_NAME = "borrowed_name"
}

@Serializable
data class ExitCost(
    /** Price impact in percent of selling $100 / $1000 into the main pool. */
    val impactPct100: String? = null,
    val impactPct1000: String? = null,
)

@Serializable
data class Community(
    val scam: Int = 0,
    val legit: Int = 0,
    /** Votes from wallets holding a Seeker Genesis Token. */
    val verifiedScam: Int = 0,
    val verifiedLegit: Int = 0,
)

/** CoinGecko attribution. Must be shown wherever the data is shown, notifications included. */
@Serializable
data class Attribution(
    val text: String,
    val url: String,
)
