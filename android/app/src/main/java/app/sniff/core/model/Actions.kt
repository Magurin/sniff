package app.sniff.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// DTOs for health, voting and swaps. See contracts/api.md.

@Serializable
data class HealthResponse(
    val ok: Boolean,
    val version: String,
    /** Mirrors the backend's CG_ANALYST flag. */
    val analyst: Boolean,
)

@Serializable
data class NonceRequest(val wallet: String)

@Serializable
data class NonceResponse(
    /** 32 hex chars. Single use, 5 min TTL. */
    val nonce: String,
    val issuedAt: String,
    val expiresAt: String,
)

@Serializable
enum class Vote(val wire: String) {
    @SerialName("scam") SCAM("scam"),
    @SerialName("legit") LEGIT("legit"),
}

@Serializable
data class FlagRequest(
    val mint: String,
    val vote: Vote,
    /** Base58 address of the signing wallet. */
    val wallet: String,
    /** Exact text that was signed; build it with [VoteMessage.build]. */
    val message: String,
    /** Base58 of the 64-byte ed25519 signature (not the signed payload). */
    val signature: String,
)

@Serializable
data class FlagResponse(
    val community: Community,
    /** True when the vote was counted as a Seeker Genesis Token holder vote. */
    val verified: Boolean,
)

/** The vote message the wallet signs. Format is part of the contract; the backend checks it byte for byte. */
object VoteMessage {
    fun build(mint: String, vote: Vote, nonce: String, issuedAt: String): String =
        listOf(
            "Sniff vote",
            "mint: $mint",
            "vote: ${vote.wire}",
            "nonce: $nonce",
            "issued: $issuedAt",
        ).joinToString("\n")
}

@Serializable
data class SwapOrderResponse(
    val requestId: String,
    /** Base64 unsigned v0 transaction. Sign with WalletGateway.signTransaction, never sign-and-send. */
    val transaction: String,
    val lastValidBlockHeight: String,
    val inLamports: String,
    /** Raw token units. */
    val outAmount: String,
    /**
     * Decimal string in whole tokens; null when the backend does not know the output mint's
     * decimals (the app then computes it from [outAmount] and the decimals it read on Solana).
     */
    val outAmountUi: String? = null,
    val priceImpactPct: String? = null,
    val feeBps: Int,
    val router: String,
    // v1.1, optional: what is swapped for what, and the worst case Jupiter will accept.
    val inputMint: String? = null,
    val outputMint: String? = null,
    /** Raw units of [inputMint]. */
    val inAmount: String? = null,
    /** Raw units of [outputMint] at the slippage limit (Jupiter `otherAmountThreshold`). */
    val minOutAmount: String? = null,
    val minOutAmountUi: String? = null,
    val slippageBps: Int? = null,
)

@Serializable
data class SwapExecuteRequest(
    val requestId: String,
    /** Base64 of the signed transaction bytes. */
    val signedTransaction: String,
)

@Serializable
data class SwapExecuteResponse(
    val status: String,
    /** Base58 transaction signature, for an explorer link. */
    val signature: String,
    val outAmount: String? = null,
)
