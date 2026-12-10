package app.sniff.trade

import app.sniff.core.model.Skr
import app.sniff.core.model.SwapOrderResponse
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

/** Why a vote or buy did not complete. [TradeException.message] is always user-facing English. */
enum class TradeErrorKind {
    /** No wallet session. Show the connect button. */
    NOT_CONNECTED,

    /** The wallet can't sign this swap: no `solana:signTransactions` and no sign-and-send, or a co-signed route. */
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

    /** Anything else; nothing was sent, so trying again is fine. */
    FAILED,
}

/**
 * @property title Optional short heading for the UI (e.g. "Stopped before signing"); when null the
 *   screen picks one from [kind].
 */
class TradeException(
    val kind: TradeErrorKind,
    message: String,
    cause: Throwable? = null,
    val title: String? = null,
) : Exception(message, cause)

/**
 * A buy quote, ready to show before the wallet opens. Paid with [lamports] of SOL, or, when
 * [skrRaw] is set, with that many raw SKR units ([lamports] is then 0).
 */
data class BuyQuote(
    val mint: String,
    val lamports: Long,
    val order: SwapOrderResponse,
    /** SOL balance read before the order, or null if the RPC was unreachable. */
    val balanceLamports: Long?,
    val quotedAtMs: Long,
    /** What the pre-sign check confirmed; null only in tests that build a quote by hand. */
    val check: TxCheck? = null,
    /** Raw SKR units paid; null for a buy paid with SOL. */
    val skrRaw: BigInteger? = null,
) {
    val paysWithSkr: Boolean get() = skrRaw != null

    /** What the buy pays with: wSOL or [Skr.MINT]. */
    val payMint: String get() = if (paysWithSkr) Skr.MINT else PreSignCheck.WSOL_MINT

    /** The raw input amount the checks hold the order to (lamports or SKR units). */
    val inAmountRaw: String get() = skrRaw?.toString() ?: lamports.toString()

    /** "500 SKR" or "0.05 SOL". */
    val payText: String get() = skrRaw?.let { "${rawToUi(it, Skr.DECIMALS)} SKR" } ?: "${formatSol(lamports)} SOL"

    /**
     * Whole tokens received: the order's `outAmountUi` (checked against the mint's decimals when
     * Solana could be read), or null when neither the backend nor Solana gave the decimals.
     * Never the raw amount.
     */
    val outAmountUi: String? get() = order.outAmountUi

    /** Whole tokens received at the slippage limit, or null when the order doesn't say. */
    val minOutAmountUi: String? get() = worstCaseOutUi(order)
    val amountSolText: String get() = formatSol(lamports)
    val priceImpactText: String? get() = order.priceImpactPct?.let(::formatPercent)
    val feeText: String get() = formatPercent(BigDecimal(order.feeBps).movePointLeft(2).toPlainString())

    fun isStale(nowMs: Long): Boolean = nowMs - quotedAtMs > QUOTE_TTL_MS

    companion object {
        /** Jupiter orders expire with their blockhash; re-quote rather than sign an old one. */
        const val QUOTE_TTL_MS = 30_000L
    }
}

/** A sell quote: [amountRaw] units of [mint] for SOL. */
data class SellQuote(
    val mint: String,
    val amountRaw: BigInteger,
    val order: SwapOrderResponse,
    val quotedAtMs: Long,
    val check: TxCheck,
) {
    /** SOL received, as a decimal string (from the lamports when the order leaves it out). */
    val outSolUi: String get() = order.outAmountUi ?: order.outAmount.toBigIntegerOrNull()?.let { rawToUi(it, SOL_DECIMALS) } ?: "0"

    /** SOL received at the slippage limit, or null when the order doesn't say. */
    val minOutSolUi: String? get() = worstCaseOutUi(order)

    val priceImpactText: String? get() = order.priceImpactPct?.let(::formatPercent)

    fun isStale(nowMs: Long): Boolean = nowMs - quotedAtMs > BuyQuote.QUOTE_TTL_MS
}

/** Decimals of SOL (lamports per SOL = 10^9). */
const val SOL_DECIMALS = 9

/**
 * The order with its UI amounts filled in from the raw ones where the backend left them null
 * (it does when it does not know the output mint's decimals), using [decimals] read on Solana.
 * Amounts the backend did send are kept: [TxGuard] has already held them to [decimals].
 * Without [decimals] the order is returned as is: raw units are never shown as whole tokens.
 */
fun SwapOrderResponse.withUiAmounts(decimals: Int?): SwapOrderResponse {
    if (decimals == null || decimals < 0) return this
    val out = outAmountUi ?: outAmount.toBigIntegerOrNull()?.let { rawToUi(it, decimals) }
    val min = minOutAmountUi ?: minOutAmount?.toBigIntegerOrNull()?.let { rawToUi(it, decimals) }
    return if (out == outAmountUi && min == minOutAmountUi) this else copy(outAmountUi = out, minOutAmountUi = min)
}

/** A completed sell. */
data class SellResult(
    val mint: String,
    val signature: String,
    /** What the quote promised, in SOL. */
    val quotedOutSolUi: String,
    /** Lamports actually received, when Jupiter reports it. */
    val outLamportsRaw: String?,
) {
    val explorerUrl: String get() = solscanTxUrl(signature)
}

/** What the connected wallet holds of one mint. [decimals] is null when it has no account for it. */
data class TokenBalance(val mint: String, val amountRaw: BigInteger, val decimals: Int?) {
    val isEmpty: Boolean get() = amountRaw.signum() <= 0

    /** Whole tokens as a plain decimal string. */
    val amountUi: String get() = rawToUi(amountRaw, decimals ?: 0)
}

/**
 * The least the swap may return, in whole units: the order's `minOutAmountUi`, else `outAmountUi`
 * reduced by `slippageBps` (exact decimal), else null (the UI hides the line).
 */
fun worstCaseOutUi(order: SwapOrderResponse): String? {
    order.minOutAmountUi?.takeIf { it.toBigDecimalOrNull() != null }?.let { return it }
    val bps = order.slippageBps ?: return null
    if (bps !in 0..10_000) return null
    val out = order.outAmountUi?.toBigDecimalOrNull() ?: return null
    return plain(out.multiply(BigDecimal(10_000 - bps)).movePointLeft(4))
}

/** 1_500_000 raw with 6 decimals → "1.5". */
fun rawToUi(raw: BigInteger, decimals: Int): String = plain(BigDecimal(raw, decimals))

/** "1.5" with 6 decimals → 1_500_000; null unless a positive amount with at most [decimals] decimals. */
fun uiToRaw(text: String, decimals: Int): BigInteger? {
    val value = text.trim().replace(',', '.').toBigDecimalOrNull() ?: return null
    if (value.signum() <= 0) return null
    return try {
        value.movePointRight(decimals).toBigIntegerExact()
    } catch (_: ArithmeticException) {
        null
    }
}

/** [percent] of [raw], rounded down; 100 returns [raw] exactly. */
fun percentOf(raw: BigInteger, percent: Int): BigInteger =
    if (percent >= 100) raw else raw.multiply(BigInteger.valueOf(percent.toLong())).divide(BigInteger.valueOf(100))

private fun plain(v: BigDecimal): String = v.stripTrailingZeros().let { if (it.signum() == 0) "0" else it.toPlainString() }

/** A completed buy. */
data class BuyResult(
    val mint: String,
    /** Base58 transaction signature. */
    val signature: String,
    /** What the quote promised, in whole tokens; null when the decimals were unknown. */
    val quotedOutAmountUi: String?,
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
