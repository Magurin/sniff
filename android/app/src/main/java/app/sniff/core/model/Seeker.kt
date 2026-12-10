package app.sniff.core.model

import kotlinx.serialization.Serializable

// v1.3: GET /v1/seeker/{wallet}, the Seeker status behind the wallet badge and perks (contracts/api.md).

/** The SKR token: the Seeker ecosystem token, accepted as payment for buys (`/swap/order?inputMint=`). */
object Skr {
    const val MINT = "SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3"
    const val SYMBOL = "SKR"
    const val DECIMALS = 6

    /** CoinGecko's logo (loaded through the backend's `/img` proxy like every CoinGecko logo). */
    const val LOGO_URL = "https://coin-images.coingecko.com/coins/images/70974/large/seeker-logo.jpg?1764922774"
}

/** Seeker Genesis Token ownership. [mint] is the holder's SGT mint, when the backend says. */
@Serializable
data class GenesisStatus(val holder: Boolean, val mint: String? = null)

/** The wallet's SKR balance, priced with CoinGecko. */
@Serializable
data class SkrBalance(
    val amountUi: String,
    val amountRaw: String,
    val valueUsd: String? = null,
)

@Serializable
data class SeekerStatusResponse(
    val wallet: String,
    val genesis: GenesisStatus,
    /** Null when the wallet holds no SKR. */
    val skr: SkrBalance? = null,
    val skrName: String? = null,
    val attribution: Attribution? = null,
)
