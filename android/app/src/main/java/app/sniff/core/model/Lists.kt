package app.sniff.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// v1.1 token lists: discover, search, wallet tokens, .skr names (contracts/api.md).

@Serializable
enum class DiscoverList(val wire: String) {
    @SerialName("trending") TRENDING("trending"),
    @SerialName("new") NEW("new"),
}

/** One token in a list. [level]/[headline] come from a fast verdict and may be null. */
@Serializable
data class TokenListItem(
    val mint: String,
    val name: String,
    val symbol: String,
    val imageUrl: String? = null,
    val poolAddress: String? = null,
    val dex: String? = null,
    val poolCreatedAt: String? = null,
    val priceUsd: String? = null,
    val priceChangeH24: String? = null,
    val liquidityUsd: String? = null,
    val volume24hUsd: String? = null,
    val level: VerdictLevel? = null,
    val headline: String? = null,
    /** v1.2 search: set when the item shares the ticker or name of a better-established token. */
    val lookalikeOf: LookalikeOf? = null,
)

/** v1.2: the better-established token a search item looks like. */
@Serializable
data class LookalikeOf(val symbol: String, val mint: String)

/** `/v1/discover` (has [list]) and `/v1/search` (has [q]). */
@Serializable
data class TokenListResponse(
    val list: DiscoverList? = null,
    val q: String? = null,
    val items: List<TokenListItem>,
    val attribution: Attribution,
    val asOf: String? = null,
    /** v1.2 caching: served from cache past its TTL because CoinGecko was unreachable. */
    val stale: Boolean = false,
)

/** A token held by a wallet: list fields plus the balance. */
@Serializable
data class WalletToken(
    val mint: String,
    val name: String,
    val symbol: String,
    val imageUrl: String? = null,
    val poolAddress: String? = null,
    val dex: String? = null,
    val poolCreatedAt: String? = null,
    val priceUsd: String? = null,
    val priceChangeH24: String? = null,
    val liquidityUsd: String? = null,
    val volume24hUsd: String? = null,
    val level: VerdictLevel? = null,
    val headline: String? = null,
    val amountUi: String,
    val amountRaw: String,
    val decimals: Int,
    val valueUsd: String? = null,
)

@Serializable
data class WalletTokensResponse(
    val wallet: String,
    val items: List<WalletToken>,
    val truncated: Boolean = false,
    val attribution: Attribution,
    /** v1.2 caching: served from cache past its TTL because CoinGecko was unreachable. */
    val stale: Boolean = false,
)

@Serializable
data class NameResponse(val address: String, val skr: String? = null)
