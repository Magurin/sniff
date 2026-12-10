package app.sniff.ui.components

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Duration
import java.time.Instant
import java.util.Locale

/**
 * Display formatting for the contract's decimal strings. Pure functions, unit-tested.
 * Missing or unparseable values render as an em dash.
 */
object Format {
    const val DASH = "—"
    private const val MINUS = "−"
    private val symbols = DecimalFormatSymbols(Locale.US)
    private val SUBSCRIPTS = charArrayOf('₀', '₁', '₂', '₃', '₄', '₅', '₆', '₇', '₈', '₉')

    private fun parse(value: String?): BigDecimal? = value?.trim()?.toBigDecimalOrNull()

    /** `6150` → `$6.15K`, `18400000` → `$18.4M`, `412` → `$412`. */
    fun usdCompact(value: String?): String {
        val v = parse(value) ?: return DASH
        val sign = if (v.signum() < 0) MINUS else ""
        return sign + "$" + compact(v.abs())
    }

    /** `1234567.8` → `1.23M`; small values keep up to 4 significant digits. */
    fun amountCompact(value: String?): String {
        val v = parse(value) ?: return DASH
        return compact(v)
    }

    private val units = listOf(
        BigDecimal.ONE to "",
        BigDecimal("1e3") to "K",
        BigDecimal("1e6") to "M",
        BigDecimal("1e9") to "B",
        BigDecimal("1e12") to "T",
    )

    private fun compact(v: BigDecimal): String {
        if (v < BigDecimal.ONE) return sig(v, 4)
        // Largest unit not above v; step up when rounding reaches 1000 (999.96K → 1M).
        var i = units.indexOfLast { v >= it.first }
        var scaled = v.divide(units[i].first).round(MathContext(3, RoundingMode.HALF_UP))
        if (scaled >= BigDecimal(1000) && i < units.lastIndex) {
            i++
            scaled = v.divide(units[i].first).round(MathContext(3, RoundingMode.HALF_UP))
        }
        return scaled.stripTrailingZeros().toPlainString() + units[i].second
    }

    private fun sig(v: BigDecimal, digits: Int): String {
        if (v.signum() == 0) return "0"
        val rounded = v.round(MathContext(digits, RoundingMode.HALF_UP))
        // Keep integer digits even when they exceed `digits` (e.g. 999.6 → 1000, not 1E+3).
        return rounded.stripTrailingZeros().toPlainString()
    }

    /**
     * Token price in USD with crypto-style zero compression:
     * `0.0000412` → `$0.0₄412`, `0.00318` → `$0.00318`, `1.5` → `$1.50`, `64250.1` → `$64,250.10`.
     */
    fun price(value: String?): String {
        val v = parse(value) ?: return DASH
        if (v.signum() == 0) return "$0"
        val abs = v.abs()
        val body = when {
            abs >= BigDecimal.ONE -> DecimalFormat("#,##0.00", symbols).format(abs)
            abs >= BigDecimal("0.001") -> sig(abs, 4)
            else -> {
                val plain = abs.round(MathContext(4, RoundingMode.HALF_UP)).stripTrailingZeros().toPlainString()
                val fraction = plain.substringAfter('.')
                val zeros = fraction.takeWhile { it == '0' }.length
                val digits = fraction.drop(zeros).take(4)
                "0.0" + zeros.toString().map { SUBSCRIPTS[it - '0'] }.joinToString("") + digits
            }
        }
        return (if (v.signum() < 0) MINUS else "") + "$" + body
    }

    /** `-12.4` → `−12.4%`, `210.5` → `+210.5%`, `0` → `0%`, `411057.3` → `+411,057%`. */
    fun signedPercent(value: String?): String {
        val v = parse(value) ?: return DASH
        val text = percentBody(v.abs())
        return when (v.signum()) {
            1 -> "+$text%"
            -1 -> "$MINUS$text%"
            else -> "0%"
        }
    }

    /** `28.4` → `28.4%`, `0.0123` → `0.01%`, `0.001` → `<0.01%`. */
    fun percent(value: String?): String {
        val v = parse(value) ?: return DASH
        if (v.signum() > 0 && v < BigDecimal("0.01")) return "<0.01%"
        return percentBody(v) + "%"
    }

    private val THOUSAND = BigDecimal(1000)

    /**
     * From 1,000 up: whole percent with grouped thousands, as [count] writes them (a token that
     * rose 4,110x reads `411,057`, not `411057.3`). Below that the decimals stay. The line is drawn
     * on the rounded value, so `999.95` reads `1,000` like `1000` does.
     */
    private fun percentBody(v: BigDecimal): String {
        if (v.setScale(1, RoundingMode.HALF_UP) >= THOUSAND) {
            return DecimalFormat("#,##0", symbols).format(v.setScale(0, RoundingMode.HALF_UP))
        }
        val scale = if (v >= BigDecimal.TEN) 1 else 2
        return v.setScale(scale, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    /** Whether a decimal string is negative (for coloring), null when unknown. */
    fun isNegative(value: String?): Boolean? = parse(value)?.let { it.signum() < 0 }

    fun toDouble(value: String?): Double? = parse(value)?.toDouble()

    fun count(value: Long?): String = value?.let { DecimalFormat("#,##0", symbols).format(it) } ?: DASH

    /** `DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263` → `DezX…B263`. */
    fun shortAddress(address: String, head: Int = 4, tail: Int = 4): String =
        if (address.length <= head + tail + 1) address else address.take(head) + "…" + address.takeLast(tail)

    /** Lamports → SOL with up to 4 decimals: `10000000` → `0.01`. */
    fun sol(lamports: Long): String =
        BigDecimal(lamports).movePointLeft(9).setScale(4, RoundingMode.DOWN).stripTrailingZeros().toPlainString()

    /** Parses a user-typed SOL amount into lamports; null when invalid or not positive. */
    fun lamportsOf(sol: String): Long? {
        val v = sol.trim().replace(',', '.').toBigDecimalOrNull() ?: return null
        if (v.signum() <= 0 || v.scale() > 9) return null
        return try {
            v.movePointRight(9).longValueExact()
        } catch (_: ArithmeticException) {
            null
        }
    }

    /** Compact age: `47m`, `5h`, `3d`, `2y`. */
    fun age(from: Instant, now: Instant = Instant.now()): String {
        val d = Duration.between(from, now).let { if (it.isNegative) Duration.ZERO else it }
        return when {
            d.toMinutes() < 1 -> "now"
            d.toHours() < 1 -> "${d.toMinutes()}m"
            d.toDays() < 1 -> "${d.toHours()}h"
            d.toDays() < 60 -> "${d.toDays()}d"
            d.toDays() < 730 -> "${d.toDays() / 30}mo"
            else -> "${d.toDays() / 365}y"
        }
    }

    fun ago(from: Instant, now: Instant = Instant.now()): String =
        age(from, now).let { if (it == "now") "just now" else "$it ago" }

    fun parseInstant(iso: String?): Instant? = try {
        iso?.let(Instant::parse)
    } catch (_: Exception) {
        null
    }
}
