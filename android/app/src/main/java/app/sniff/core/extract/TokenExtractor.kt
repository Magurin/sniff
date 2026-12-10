package app.sniff.core.extract

/**
 * Finds Solana token addresses (mints or pool addresses) in free text and in links of known
 * token sites. Pure Kotlin, no Android dependencies.
 *
 * A candidate is a standalone base58 word of 32–44 characters that decodes to exactly 32 bytes.
 * "Standalone" means no letter or digit right before or after it, so a 64- or 88-character
 * transaction signature never yields a substring. Links of known sites are read by path: token
 * and pool paths count, wallet and transaction paths (solscan `/account/`, `/tx/`, …) do not.
 * Well-known non-token addresses (wSOL, USDC, USDT, system programs) and the user's own wallet
 * are dropped.
 */
object TokenExtractor {

    /** More addresses than this in one text is noise (a token list, a log); callers get the first ones. */
    const val MAX_RESULTS = 10

    /** Native and wrapped SOL, major stablecoins and common programs: never a token to check. */
    val BLOCKLIST: Set<String> = setOf(
        // Wrapped SOL, USDC, USDT.
        "So11111111111111111111111111111111111111112",
        "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
        "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB",
        // System and SPL programs.
        "11111111111111111111111111111111",
        "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA",
        "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb",
        "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL",
        "MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr",
        "ComputeBudget111111111111111111111111111111",
        "AddressLookupTab1e1111111111111111111111111",
        "BPFLoaderUpgradeab1e11111111111111111111111",
        "Stake11111111111111111111111111111111111111",
        "Vote111111111111111111111111111111111111111",
        "SysvarRent111111111111111111111111111111111",
        "SysvarC1ock11111111111111111111111111111111",
        "metaqbxxUerdq28cj1RbAWkYQm3ybzjb6a8bt518x1s",
        // DEX and launchpad programs that show up in explorer links.
        "JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4",
        "675kPX9MHTjS2zt1qfr1NYHuzeLXfQM9H24wFSUt1Mp8",
        "6EF8rrecthR5Dkzon8Nwu78hRvfCKubJ14M5uBEwF6P",
    )

    private const val BASE58_ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    private val BASE58_INDEX = IntArray(128) { -1 }.also { index ->
        BASE58_ALPHABET.forEachIndexed { i, c -> index[c.code] = i }
    }

    private val CANDIDATE = Regex("(?<![A-Za-z0-9])[1-9A-HJ-NP-Za-km-z]{32,44}(?![A-Za-z0-9])")

    /** A run of base58 characters, used inside a URL path or query value. */
    private val BASE58_RUN = Regex("[1-9A-HJ-NP-Za-km-z]{32,44}")

    /**
     * Links of known hosts, with or without scheme. Group 1 is the host, group 2 the rest
     * (path, query, fragment) up to whitespace or a closing bracket or quote.
     */
    private val LINK = Regex(
        "(?i)(?<![a-z0-9.-])(?:https?://)?(?:[a-z0-9-]+\\.)*?" +
            "(pump\\.fun|dexscreener\\.com|birdeye\\.so|geckoterminal\\.com|solscan\\.io|jup\\.ag|" +
            "gmgn\\.ai|photon-sol\\.tinyastro\\.io|raydium\\.io)(?![a-z0-9-])" +
            "(/[^\\s<>\"'()\\[\\]{}]*|\\?[^\\s<>\"'()\\[\\]{}]*)?",
    )

    /** Distinct candidate addresses in order of appearance, at most [MAX_RESULTS]. */
    fun extract(text: String, ownWallet: String? = null): List<String> =
        extract(text, if (ownWallet.isNullOrBlank()) emptySet() else setOf(ownWallet))

    /**
     * Like [extract], dropping every address in [exclude] as well as [BLOCKLIST]. A link carried
     * inside another link (a wallet's in-app browser link, a "share to" link) is read as the link
     * it carries ([decodePercent]).
     */
    fun extract(text: String, exclude: Set<String>): List<String> = scan(decodePercent(text), exclude)

    /** The percent codes of the characters that structure a link, and of the breaks between words. */
    private val PERCENT_CODE = Regex("%(2F|3A|3F|3D|26|23|20|0A|0D)", RegexOption.IGNORE_CASE)

    /**
     * Undoes URL encoding where it hides an address: `https%3A%2F%2Fpump.fun%2Fcoin%2F<mint>`
     * becomes `https://pump.fun/coin/<mint>`, and `CA%3A%20<mint>` becomes `CA: <mint>` (the `20`
     * would otherwise read as part of the word). One pass over a fixed list of codes; any other
     * `%` is left alone, so "100%<mint>" still yields the mint, also when the mint happens to
     * begin like a code ([isPercentageBeforeAddress]).
     */
    internal fun decodePercent(text: String): String {
        if ('%' !in text) return text
        return PERCENT_CODE.replace(text) { m ->
            if (isPercentageBeforeAddress(text, m.range.first)) return@replace m.value
            when (m.groupValues[1].uppercase()) {
                "2F" -> "/"
                "3A" -> ":"
                "3F" -> "?"
                "3D" -> "="
                "26" -> "&"
                "23" -> "#"
                else -> " "
            }
        }
    }

    /**
     * "up 300%3Axyz…": the `%` at [percent] ends a number, and what follows it, the two code
     * characters included, is a whole address. That is a percentage written right before a mint
     * starting with `3A`, not an encoded colon. An encoded link has a letter or a punctuation
     * mark before its codes (`https%3A`, `coin%2F`), or more than an address after them.
     */
    private fun isPercentageBeforeAddress(text: String, percent: Int): Boolean {
        if (percent == 0 || text[percent - 1] !in '0'..'9') return false
        val word = CANDIDATE.matchAt(text, percent + 1) ?: return false
        return isAddress(word.value)
    }

    private fun scan(text: String, exclude: Set<String>): List<String> {
        if (text.length < 32) return emptyList()
        val found = ArrayList<Pair<Int, String>>()
        // Addresses that a known link marks as a wallet or a transaction: skip them everywhere.
        val rejected = HashSet<String>()

        for (link in LINK.findAll(text)) {
            val host = link.groupValues[1].lowercase()
            val rest = link.groupValues[2]
            val (accepted, refused) = addressesInLink(host, rest)
            accepted.forEach { found += link.range.first to it }
            rejected += refused
        }
        for (match in CANDIDATE.findAll(text)) {
            found += match.range.first to match.value
        }

        val result = LinkedHashSet<String>()
        for ((_, address) in found.sortedBy { it.first }) {
            if (address in rejected || address in BLOCKLIST || address in exclude) continue
            if (!isAddress(address)) continue
            result += address
            if (result.size == MAX_RESULTS) break
        }
        return result.toList()
    }

    /**
     * For OCR output: also tries to rejoin an address that the screenshot wrapped over two
     * lines (or that OCR split with a space). Joined candidates come after the plain ones.
     */
    fun extractFromOcr(text: String, ownWallet: String? = null): List<String> {
        val plain = extract(text, ownWallet)
        if (plain.size >= MAX_RESULTS) return plain
        val exclude = if (ownWallet.isNullOrBlank()) emptySet() else setOf(ownWallet)
        val joined = LinkedHashSet<String>(plain)
        val pieces = Regex("[1-9A-HJ-NP-Za-km-z]{4,43}").findAll(text).toList()
        for (i in 0 until pieces.size - 1) {
            val a = pieces[i]
            val b = pieces[i + 1]
            val gap = text.substring(a.range.last + 1, b.range.first)
            if (gap.isEmpty() || gap.any { !it.isWhitespace() } || gap.count { it == '\n' } > 1) continue
            if (!isWordStart(text, a.range.first) || !isWordEnd(text, b.range.last)) continue
            if (isAddress(a.value) || isAddress(b.value)) continue
            val combined = a.value + b.value
            if (combined.length !in 32..44) continue
            if (combined in BLOCKLIST || combined in exclude || !isAddress(combined)) continue
            joined += combined
            if (joined.size == MAX_RESULTS) break
        }
        return joined.toList()
    }

    private fun isWordStart(text: String, i: Int) = i == 0 || !text[i - 1].isLetterOrDigit()
    private fun isWordEnd(text: String, i: Int) = i == text.length - 1 || !text[i + 1].isLetterOrDigit()

    /** True when [s] is 32–44 base58 characters that decode to exactly 32 bytes. */
    fun isAddress(s: String): Boolean = s.length in 32..44 && decodeBase58(s)?.size == 32

    /** Bitcoin-alphabet base58 decode; null on a character outside the alphabet. */
    fun decodeBase58(s: String): ByteArray? {
        if (s.isEmpty()) return ByteArray(0)
        var leadingZeros = 0
        while (leadingZeros < s.length && s[leadingZeros] == '1') leadingZeros++
        // log(58) / log(256) ≈ 0.733; one spare byte.
        val buffer = ByteArray(s.length * 733 / 1000 + 1)
        var length = 0
        for (c in s) {
            val digit = if (c.code < 128) BASE58_INDEX[c.code] else -1
            if (digit < 0) return null
            var carry = digit
            var i = 0
            while (i < length || carry != 0) {
                val k = buffer.size - 1 - i
                if (k < 0) return null
                carry += 58 * (buffer[k].toInt() and 0xFF)
                buffer[k] = (carry and 0xFF).toByte()
                carry = carry ushr 8
                i++
            }
            length = i
        }
        val out = ByteArray(leadingZeros + length)
        System.arraycopy(buffer, buffer.size - length, out, leadingZeros, length)
        return out
    }

    /**
     * Returns (addresses the link points at as a token or pool, addresses it marks as not a token).
     * [rest] starts with `/` or `?`, or is empty.
     */
    private fun addressesInLink(host: String, rest: String): Pair<List<String>, List<String>> {
        if (rest.isEmpty()) return emptyList<String>() to emptyList()
        val pathPart = rest.substringBefore('?').substringBefore('#')
        val query = rest.substringAfter('?', "").substringBefore('#')
        val segments = pathPart.split('/').filter { it.isNotEmpty() }
        val params = query.split('&').mapNotNull {
            val eq = it.indexOf('=')
            if (eq <= 0) null else it.substring(0, eq).lowercase() to it.substring(eq + 1)
        }
        val lower = segments.map { it.lowercase() }

        fun runs(value: String) = CANDIDATE.findAll(value).map { it.value }.filter { isAddress(it) }.toList()
        fun after(keyword: String): List<String> {
            val i = lower.indexOf(keyword)
            return if (i >= 0 && i + 1 < segments.size) runs(segments[i + 1]) else emptyList()
        }
        fun allPathRuns() = segments.flatMap { runs(it) }
        fun param(vararg names: String) = names.flatMap { name ->
            params.filter { it.first == name }.flatMap { runs(it.second) }
        }

        return when (host) {
            // pump.fun/coin/<mint>, pump.fun/<mint>, pump.fun/advanced/coin/<mint>; profiles are wallets.
            "pump.fun" ->
                if (lower.firstOrNull() == "profile") emptyList<String>() to allPathRuns()
                else allPathRuns() to emptyList()
            // dexscreener.com/solana/<pair or token>; other chains are not ours.
            "dexscreener.com" ->
                if (lower.firstOrNull() == "solana") after("solana") to emptyList()
                else emptyList<String>() to allPathRuns()
            // birdeye.so/token/<mint>?chain=solana, birdeye.so/solana/token/<mint>; profiles are wallets.
            "birdeye.so" -> {
                val chain = params.firstOrNull { it.first == "chain" }?.second?.lowercase()
                when {
                    "profile" in lower || "address" in lower -> emptyList<String>() to allPathRuns()
                    chain != null && chain != "solana" -> emptyList<String>() to allPathRuns()
                    else -> (after("token") + after("pair")) to emptyList()
                }
            }
            // geckoterminal.com/solana/pools/<pool>, geckoterminal.com/solana/tokens/<mint>.
            "geckoterminal.com" -> {
                val i = lower.indexOf("solana")
                if (i < 0) emptyList<String>() to allPathRuns()
                else (after("pools") + after("tokens")) to emptyList()
            }
            // solscan.io/token/<mint>; accounts and transactions are not tokens.
            "solscan.io" ->
                if (lower.firstOrNull() == "token") after("token") to emptyList()
                else emptyList<String>() to allPathRuns()
            // jup.ag/swap/SOL-<mint>, jup.ag/swap?sell=..&buy=<mint>, jup.ag/tokens/<mint>.
            "jup.ag" -> {
                val bought = param("buy", "outputmint") + segments.flatMap { s ->
                    if ('-' in s) runs(s.substringAfterLast('-')) else emptyList()
                }
                val rest2 = allPathRuns() + param("sell", "inputmint")
                (bought + rest2) to emptyList()
            }
            // gmgn.ai/sol/token/<mint> or <ref>_<mint>; addresses are wallets.
            "gmgn.ai" ->
                if ("address" in lower) emptyList<String>() to allPathRuns()
                else after("token").ifEmpty { allPathRuns() } to emptyList()
            // photon-sol.tinyastro.io/en/lp/<pool>.
            "photon-sol.tinyastro.io" -> allPathRuns() to emptyList()
            // raydium.io/swap/?inputMint=sol&outputMint=<mint>.
            "raydium.io" -> (param("outputmint") + param("inputmint") + allPathRuns()) to emptyList()
            else -> emptyList<String>() to emptyList()
        }
    }
}
