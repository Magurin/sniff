package app.sniff.ui.components

import app.sniff.core.model.Community
import app.sniff.core.model.Severity
import app.sniff.core.model.Signal
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The count shown instead of a score: "3 red flags" or "13 checks passed". */
data class VerdictCount(val number: Int, val label: String) {
    val text: String get() = "$number $label"
}

/**
 * Plain-language summaries of a verdict shared by the sheet, the token screen and the share
 * card. Pure functions, unit-tested. Wording describes observed facts, never promises.
 */
object VerdictSummary {

    /** Danger and warn signals, in the server's order (danger first). */
    fun redFlags(signals: List<Signal>): List<Signal> =
        signals.filter { it.severity == Severity.DANGER || it.severity == Severity.WARN }

    /** Checks that found nothing wrong. */
    fun passed(signals: List<Signal>): List<Signal> = signals.filter { it.severity == Severity.OK }

    /** Context that is neither a red flag nor a pass (e.g. an established token's holder share). */
    fun notes(signals: List<Signal>): List<Signal> = signals.filter { it.severity == Severity.INFO }

    /**
     * What the hero shows in place of a score: the number of red flags, or for NO_RED_FLAGS the
     * number of checks passed. Null for UNKNOWN and when there is nothing to count.
     */
    fun count(level: VerdictLevel, signals: List<Signal>): VerdictCount? {
        val flags = redFlags(signals).size
        return when {
            level == VerdictLevel.UNKNOWN -> null
            // Same number as the backend headline ("No red flags in 15 checks"): every check that ran.
            level == VerdictLevel.NO_RED_FLAGS -> signals.size.takeIf { it > 0 }?.let { VerdictCount(it, checksRun(it)) }
            flags > 0 -> VerdictCount(flags, redFlagsLabel(flags))
            else -> null
        }
    }

    fun count(v: VerdictResponse): VerdictCount? = count(v.verdict.level, v.signals)

    fun checksRun(n: Int): String = if (n == 1) "check run" else "checks run"

    fun redFlagsLabel(n: Int): String = if (n == 1) "red flag" else "red flags"

    fun checksPassed(n: Int): String = if (n == 1) "check passed" else "checks passed"

    /** "✓ 4 checks passed", with " · 1 note" when there are notes; null when both are zero. */
    fun passedLine(signals: List<Signal>): String? {
        val ok = passed(signals).size
        val notes = notes(signals).size
        if (ok == 0 && notes == 0) return null
        val parts = ArrayList<String>(2)
        if (ok > 0) parts += "✓ $ok ${checksPassed(ok)}"
        if (notes > 0) parts += "$notes ${if (notes == 1) "note" else "notes"}"
        return parts.joinToString(" · ")
    }

    /** Screen-reader text for the hero count. */
    fun countDescription(level: VerdictLevel, count: VerdictCount?): String {
        val label = levelLabel(level)
        return if (count == null) label else "$label, ${count.text}"
    }

    /**
     * "Selling $1k now would cost about 28%": the price impact of selling $1,000 into the main
     * pool, in words. Null when unknown.
     */
    fun exitSentence(impactPct1000: String?): String? {
        val pct = impactPct1000?.trim()?.toBigDecimalOrNull() ?: return null
        if (pct.signum() < 0) return null
        val rough = roughPercent(pct)
        return if (pct < BigDecimal.ONE) "Selling \$1k now would cost $rough" else "Selling \$1k now would cost about $rough"
    }

    /** 28.4 → "28%", 4.8 → "4.8%", 0.05 → "less than 1%". */
    internal fun roughPercent(pct: BigDecimal): String = when {
        pct < BigDecimal.ONE -> "less than 1%"
        pct < BigDecimal.TEN -> pct.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%"
        else -> pct.setScale(0, RoundingMode.HALF_UP).toPlainString() + "%"
    }

    /**
     * One line for the sheet: "12 traders say scam · 3 Seeker-verified", on the side with more
     * votes (scam on a tie). Null without votes.
     */
    fun communityLine(c: Community): String? {
        if (c.scam + c.legit <= 0) return null
        val scamSide = c.scam >= c.legit
        val n = if (scamSide) c.scam else c.legit
        val verified = if (scamSide) c.verifiedScam else c.verifiedLegit
        val word = if (scamSide) "scam" else "legit"
        val head = if (n == 1) "1 trader says $word" else "$n traders say $word"
        return if (verified > 0) "$head · $verified Seeker-verified" else head
    }

    /**
     * "Caution → Danger" when the full check found more than the quick one; null otherwise
     * (no fast level, the same level, or UNKNOWN on either side).
     */
    fun levelChange(fastLevel: VerdictLevel?, level: VerdictLevel): String? {
        if (fastLevel == null || fastLevel == level) return null
        if (fastLevel == VerdictLevel.UNKNOWN || level == VerdictLevel.UNKNOWN) return null
        if (rank(level) <= rank(fastLevel)) return null
        return levelLabel(fastLevel) + " → " + levelLabel(level)
    }

    /** Same labels as [style], without the icons (keeps this object free of Compose). */
    fun levelLabel(level: VerdictLevel?): String = when (level) {
        VerdictLevel.DANGER -> "Danger"
        VerdictLevel.CAUTION -> "Caution"
        VerdictLevel.NO_RED_FLAGS -> "No red flags"
        VerdictLevel.UNKNOWN, null -> "Unknown"
    }

    private fun rank(level: VerdictLevel): Int = when (level) {
        VerdictLevel.NO_RED_FLAGS -> 0
        VerdictLevel.CAUTION -> 1
        VerdictLevel.DANGER -> 2
        VerdictLevel.UNKNOWN -> -1
    }

    private val CHECKED = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm 'UTC'", Locale.US).withZone(ZoneOffset.UTC)

    /** "Checked 9 Dec 2026, 11:28 UTC" from the verdict's `asOf`; null when unparseable. */
    fun checkedAt(asOf: String): String? = Format.parseInstant(asOf)?.let { "Checked " + CHECKED.format(it) }
}
