package app.sniff.ui.home

/** What the home field does with its text: check an address, or search for a ticker or name. */
sealed interface HomeQuery {
    data class Check(val address: String) : HomeQuery

    /** Not an address: open Search with [query] already typed. */
    data class Search(val query: String) : HomeQuery

    data class Invalid(val message: String) : HomeQuery
}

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
    private val link = Regex("^(https?://|www\\.)|^[\\w-]+(\\.[\\w-]+)+/", RegexOption.IGNORE_CASE)

    /** Search terms are capped like the backend's `q` (2–64 characters). */
    private const val MIN_QUERY = 2
    private const val MAX_QUERY = 64

    /** A single word this long is a broken address, not a ticker. */
    private const val ADDRESS_LIKE = 30

    /** The first address-like token in [text], or null. */
    fun extract(text: String): String? = candidate.find(text.trim())?.value

    /** Short, human hint for a non-empty input that holds no address. */
    fun problem(text: String): String? = when {
        text.isBlank() -> null
        extract(text) != null -> null
        else -> "That doesn't look like a Solana token address or link."
    }

    /**
     * Address or link → [HomeQuery.Check]; a ticker or name ("bonk", "\$WIF", "dog wif hat") →
     * [HomeQuery.Search]; a link without an address or a cut-off address → [HomeQuery.Invalid].
     */
    fun route(text: String): HomeQuery {
        val t = text.trim()
        if (t.isEmpty()) return HomeQuery.Invalid("Paste a token address or link, or type a ticker.")
        extract(t)?.let { return HomeQuery.Check(it) }
        if (link.containsMatchIn(t)) return HomeQuery.Invalid("That link has no Solana token address in it.")
        if (t.length >= ADDRESS_LIKE && t.none { it.isWhitespace() }) {
            return HomeQuery.Invalid("That looks like part of an address. Paste the whole address.")
        }
        val query = t.removePrefix("$").trim().take(MAX_QUERY).trim()
        if (query.length < MIN_QUERY) return HomeQuery.Invalid("Type at least $MIN_QUERY characters to search.")
        return HomeQuery.Search(query)
    }
}
