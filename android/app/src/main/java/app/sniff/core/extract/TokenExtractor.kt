package app.sniff.core.extract

/** Finds Solana token addresses in free text and known links. Pure Kotlin. Stub; owner: stream C. */
object TokenExtractor {
    /** Distinct candidate addresses in order of appearance. */
    fun extract(text: String, ownWallet: String? = null): List<String> = emptyList()
}
