package app.sniff.trade

import app.sniff.core.model.SwapOrderResponse
import java.math.BigDecimal
import java.math.RoundingMode

/** Why a vote or buy did not complete. [TradeException.message] is always user-facing English. */
enum class TradeErrorKind {
    /** No wallet session. Show the connect button. */
    NOT_CONNECTED,

    /** The wallet lacks `solana:signTransactions`; buying is not possible with it. */
    CANT_SIGN_SWAPS,

    /** Not enough SOL for amount + fees. Not an error state: show it as information. */
    INSUFFICIENT_SOL,

    /** The user declined or cancelled in the wallet. Nothing was sent. */
    DECLINED,

    /**
     * The signed swap went to /execute but the answer was lost (timeout, no connection). It may
     * have landed: do NOT offer a blind retry; point the user to their wallet / Solscan.
     */
    OUTCOME_UNKNOWN,

    /** Backend asked us to slow down. */
    RATE_LIMITED,

    /** Anything else; safe to retry. */
    FAILED,
}

class TradeException(val kind: TradeErrorKind, message: String, cause: Throwable? = null) :
    Exception(message, cause)

/** A buy quote, ready to show before the wallet opens. */
data class BuyQuote(
    val mint: String,
    val lamports: Long,
    val order: SwapOrderResponse,
    /** SOL balance read before the order, or null if the RPC was unreachable. */
    val balanceLamports: Long?,
    val quotedAtMs: Long,
) {
    /** Whole tokens received, as a decimal string from the backend. */
    val outAmountUi: String get() = order.outAmountUi
    val amountSolText: String get() = formatSol(lamports)
    val priceImpactText: String? get() = order.priceImpactPct?.let(::formatPercent)
    val feeText: String get() = formatPercent(BigDecimal(order.feeBps).movePointLeft(2).toPlainString())

    fun isStale(nowMs: Long): Boolean = nowMs - quotedAtMs > QUOTE_TTL_MS

    companion object {
        /** Jupiter orders expire with their blockhash; re-quote rather than sign an old one. */
        const val QUOTE_TTL_MS = 30_000L
    }
}

/** A completed buy. */
data class BuyResult(
    val mint: String,
    /** Base58 transaction signature. */
    val signature: String,
    /** What the quote promised, in whole tokens. */
    val quotedOutAmountUi: String,
    /** Raw units actually received, when Jupiter reports it. */
    val outAmountRaw: String?,
) {
    val explorerUrl: String get() = solscanTxUrl(signature)
}

fun solscanTxUrl(signature: String): String = "https://solscan.io/tx/$signature"

const val LAMPORTS_PER_SOL = 1_000_000_000L

/** 10_000_000 → "0.01"; at most 4 decimals, rounded down. */
fun formatSol(lamports: Long): String =
    BigDecimal(lamports).movePointLeft(9).setScale(4, RoundingMode.DOWN).stripTrailingZeros().let {
        if (it.signum() == 0) "0" else it.toPlainString()
    }

/** "0.0123" → "0.01%", "0.001" → "<0.01%", "12.345" → "12.35%". Input is already a percent. */
fun formatPercent(pct: String): String {
    val value = pct.toBigDecimalOrNull()?.abs() ?: return "$pct%"
    if (value.signum() == 0) return "0%"
    if (value < BigDecimal("0.01")) return "<0.01%"
    return value.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%"
}
