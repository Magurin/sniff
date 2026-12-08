package app.sniff.ui.home

/**
 * Pulls one Solana address out of what the user pasted: a bare mint, a pool address, or a link
 * (pump.fun, DEX Screener, Birdeye, GeckoTerminal, Solscan…) that contains one.
 *
 * Deliberately light: base58 alphabet and length only. Stream C's `TokenExtractor` (with
 * 32-byte decode checks and a deny-list) can replace it once it lands.
 */
object AddressInput {
    private const val B58 = "1-9A-HJ-NP-Za-km-z"
    private val candidate = Regex("(?<![$B58])[$B58]{32,44}(?![$B58])")

    /** The first address-like token in [text], or null. */
    fun extract(text: String): String? = candidate.find(text.trim())?.value

    /** Short, human hint for a non-empty input that holds no address. */
    fun problem(text: String): String? = when {
        text.isBlank() -> null
        extract(text) != null -> null
        else -> "That doesn't look like a Solana token address or link."
    }
}
