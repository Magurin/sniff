package app.sniff.ui.home

import app.sniff.core.model.Skr
import app.sniff.core.model.VerdictLevel
import app.sniff.data.Fixtures

/**
 * A token the "Try one" chips offer. [risky]: picked live from "New on Solana" for its red flags.
 * [logoUrl]: shown before the label (loaded like every token logo, CoinGecko's through the proxy).
 */
data class SampleToken(
    val label: String,
    val address: String,
    val level: VerdictLevel? = null,
    val risky: Boolean = false,
    val logoUrl: String? = null,
)

object SampleTokens {
    /** Always first: SKR, the Seeker token (also accepted as payment for buys). */
    val pinned = SampleToken(Skr.SYMBOL, Skr.MINT, logoUrl = Skr.LOGO_URL)

    /** Real mainnet tokens, checked live. */
    val live = listOf(
        SampleToken("BONK", "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"),
        SampleToken("JUP", "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN"),
        SampleToken("USDC", "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"),
    )

    /** Contract fixtures, answered locally in debug builds (see FixtureSniffApi). */
    val demo: List<SampleToken> by lazy {
        listOf(
            SampleToken("Danger demo", Fixtures.danger.mint, VerdictLevel.DANGER),
            SampleToken("Caution demo", Fixtures.caution.market.mainPool!!.address, VerdictLevel.CAUTION),
            SampleToken("No red flags demo", Fixtures.noRedFlags.market.mainPool!!.address, VerdictLevel.NO_RED_FLAGS),
            SampleToken("Unknown demo", Fixtures.unknown.mint, VerdictLevel.UNKNOWN),
        )
    }
}
