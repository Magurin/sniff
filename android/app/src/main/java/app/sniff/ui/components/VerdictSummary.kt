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

    /** Under the hero when the response carries `stale: true` (contract v1.2 caching). */
    const val STALE_NOTE = "Data may be out of date (CoinGecko unreachable)"

    /** Danger and warn signals, in the server's order (danger first). */
    fun redFlags(signals: List<Signal>): List<Signal> =
        signals.filter { it.severity == Severity.DANGER || it.severity == Severity.WARN }

    /**
     * Which signal speaks first in the backend's headline when several share the top severity
     * (worker `HEADLINE_PRIORITY`, verdict/engine.ts). Ids not listed sort first, as there.
     */
    val HEADLINE_PRIORITY: List<String> = listOf(
        "fake_liquidity", "honeypot", "liquidity_removed", "few_sellers", "impersonation", "borrowed_name", "mint_authority",
        "price_crash", "liquidity", "exit_cost", "drawdown", "top10_share", "top_holders_labeled", "dev_share",
        "pool_age", "price_spike", "sell_pressure", "holders_trend", "large_sells", "lp_unlocked", "top40_share",
        "fdv_liquidity", "insider_pnl", "freeze_authority", "gt_score", "unique_buyers", "early_traders_exited",
        "bonding_curve", "launchpad",
    )

    /**
     * The red flag the headline is about, or null when it cannot be told (no red flags, a
     * NO_RED_FLAGS or UNKNOWN level, or a partial verdict's generic headline). The backend writes
     * the headline from one signal, so: a signal whose title is the headline; else one whose value
     * the headline quotes ("Top 10 wallets hold 82% of supply" → the `82%` signal); else the
     * backend's own pick: the worst severity the level allows (danger, else warn for DANGER; warn
     * for CAUTION), first by [HEADLINE_PRIORITY].
     */
    fun headlineSignal(level: VerdictLevel, headline: String, signals: List<Signal>): Signal? {
        if (level == VerdictLevel.NO_RED_FLAGS || level == VerdictLevel.UNKNOWN) return null
        val flags = redFlags(signals)
        if (flags.isEmpty()) return null
        val h = headline.trim()
        flags.firstOrNull { it.title.trim().equals(h, ignoreCase = true) }?.let { return it }
        flags.firstOrNull { quotes(h, it.value) }?.let { return it }
        val severity = when (level) {
            VerdictLevel.DANGER -> if (flags.any { it.severity == Severity.DANGER }) Severity.DANGER else Severity.WARN
            VerdictLevel.CAUTION -> Severity.WARN
            VerdictLevel.NO_RED_FLAGS, VerdictLevel.UNKNOWN -> return null
        }
        return flags.filter { it.severity == severity }.minByOrNull { HEADLINE_PRIORITY.indexOf(it.id) }
    }

    /**
     * True when [headline] contains [value] as a whole token ("82%" in "hold 82% of", not in
     * "182%"). A signed value also counts without its sign: "-76%" is quoted by "Price down 76% in
     * 1 hour", where the words carry the direction.
     */
    private fun quotes(headline: String, value: String?): Boolean {
        val v = value?.trim() ?: return false
        if (quotesWhole(headline, v)) return true
        val unsigned = v.trimStart('-', '−', '+').trimStart()
        return unsigned != v && quotesWhole(headline, unsigned)
    }

    private fun quotesWhole(headline: String, value: String): Boolean {
        val v = value.takeIf { it.length >= 2 } ?: return false
        var i = headline.indexOf(v, ignoreCase = true)
        while (i >= 0) {
            val before = headline.getOrNull(i - 1)
            val after = headline.getOrNull(i + v.length)
            val startOk = before == null || !(before.isLetterOrDigit() || before == '.')
            val endOk = after == null || !after.isLetterOrDigit()
            if (startOk && endOk) return true
            i = headline.indexOf(v, i + 1, ignoreCase = true)
        }
        return false
    }

    /** [redFlags] with the [headlineSignal] moved to the front, so a short list always shows it. */
    fun redFlagsHeadlineFirst(level: VerdictLevel, headline: String, signals: List<Signal>): List<Signal> {
        val flags = redFlags(signals)
        val top = headlineSignal(level, headline, signals) ?: return flags
        return listOf(top) + flags.filter { it !== top }
    }

    fun redFlagsHeadlineFirst(v: VerdictResponse): List<Signal> =
        redFlagsHeadlineFirst(v.verdict.level, v.verdict.headline, v.signals)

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

    /**
     * [count] for the hero, share card and share text: null when the headline already says it
     * ("No red flags in 15 checks" next to a big "15 checks run" read the same fact twice).
     */
    fun heroCount(level: VerdictLevel, headline: String, signals: List<Signal>): VerdictCount? {
        val c = count(level, signals) ?: return null
        val said = Regex("""(?<![\d.,])${c.number}\s+(?:red flags?|checks?)\b""", RegexOption.IGNORE_CASE)
        return if (said.containsMatchIn(headline)) null else c
    }

    fun heroCount(v: VerdictResponse): VerdictCount? = heroCount(v.verdict.level, v.verdict.headline, v.signals)

    /**
     * Whether a verdict that just landed should be felt (one haptic tick): the first level shown,
     * or a change of level (the full check escalating the quick one). Never for UNKNOWN.
     */
    fun buzzOnArrival(previous: VerdictLevel?, current: VerdictLevel?): Boolean =
        current != null && current != VerdictLevel.UNKNOWN && current != previous

    /**
     * [buzzOnArrival], unless the same level of the same token was felt moments ago on another
     * surface ([recentlyFelt], see [FeltVerdicts]): the sheet handing off to the token screen.
     */
    fun buzzOnArrival(previous: VerdictLevel?, current: VerdictLevel?, recentlyFelt: Boolean): Boolean =
        !recentlyFelt && buzzOnArrival(previous, current)

    fun checksRun(n: Int): String = if (n == 1) "check run" else "checks run"

    fun redFlagsLabel(n: Int): String = if (n == 1) "red flag" else "red flags"

    /** "minor flag" / "minor flags": warn signals under a NO_RED_FLAGS verdict. */
    fun minorFlagsLabel(n: Int): String = if (n == 1) "minor flag" else "minor flags"

    /**
     * The heading over the token screen's list of [flags]: "3 red flags", or "1 minor flag" under a
     * NO_RED_FLAGS verdict (warn signals only there), so the card agrees with the hero's "No major
     * red flags" and its note line ([heroNote]).
     */
    fun flagsHeading(level: VerdictLevel, flags: List<Signal>): String {
        val n = flags.size
        val minor = level == VerdictLevel.NO_RED_FLAGS && flags.none { it.severity == Severity.DANGER }
        return "$n ${if (minor) minorFlagsLabel(n) else redFlagsLabel(n)}"
    }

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

    /**
     * Lines the hero gives its note: two, so the "and N more" at its end survives a 360 dp phone
     * and a large font (one line cut "1 minor flag: early wallets sitting on big gains" short).
     */
    const val HERO_NOTE_MAX_LINES = 2

    /**
     * One line under a NO_RED_FLAGS headline saying what the checks did find, so "No major red
     * flags" is not a riddle: "1 minor flag: modest liquidity" (warn signals, the reason for
     * "major"), else "1 note: early traders cashed out"; "and N more" when there are several.
     * With [includeWarns] false only notes are named (the sheet, whose first rows already show
     * every warn signal). Null for other levels and when there is nothing to name.
     */
    fun heroNote(level: VerdictLevel, signals: List<Signal>, includeWarns: Boolean = true): String? {
        if (level != VerdictLevel.NO_RED_FLAGS) return null
        val warns = if (includeWarns) signals.filter { it.severity == Severity.WARN } else emptyList()
        val group = warns.ifEmpty { notes(signals) }
        val top = group.firstOrNull { it.title.isNotBlank() } ?: return null
        val noun = if (warns.isNotEmpty()) {
            minorFlagsLabel(group.size)
        } else {
            if (group.size == 1) "note" else "notes"
        }
        val more = if (group.size > 1) " and ${group.size - 1} more" else ""
        return "${group.size} $noun: ${lowerFirst(top.title.trim())}$more"
    }

    /** [heroNote] for the token screen: none for a partial verdict. */
    fun heroNote(v: VerdictResponse): String? = if (v.verdict.partial) null else heroNote(v.verdict.level, v.signals)

    /**
     * [heroNote] for the verdict sheet: notes only. At NO_RED_FLAGS the engine allows one warn
     * signal at most and the sheet always shows it as a row right under the hero, so naming it in
     * the note too would say the same thing twice, one line apart. None for a partial verdict.
     */
    fun sheetHeroNote(v: VerdictResponse): String? =
        if (v.verdict.partial) null else heroNote(v.verdict.level, v.signals, includeWarns = false)

    /** "Modest liquidity" → "modest liquidity"; acronyms keep their case ("LP unlocked"). */
    private fun lowerFirst(s: String): String =
        if (s.length > 1 && s[1].isUpperCase()) s else s.replaceFirstChar { it.lowercaseChar() }

    /**
     * The sheet's link to what it leaves out, named by what is hidden: "+7 more red flags" (only
     * red flags), "+2 more notes" (only notes), "+3 more checks" (both). Warn rows under a
     * NO_RED_FLAGS verdict are "minor flags", as in [heroNote]. With [notesInHero] (the hero's
     * note line already counted the notes, [sheetHeroNote]) notes are not "more": the link reads
     * "Read the note in the full report", or counts only the hidden flags. Null when nothing is
     * hidden.
     */
    fun moreLabel(level: VerdictLevel, hiddenFlags: Int, hiddenNotes: Int, notesInHero: Boolean = false): String? =
        readNotes(hiddenFlags, hiddenNotes, notesInHero)
            ?: moreCount(level, hiddenFlags, if (notesInHero) 0 else hiddenNotes)?.let { "+$it" }

    /** Screen-reader text for [moreLabel], without the "+": "7 more red flags in the full report". */
    fun moreDescription(level: VerdictLevel, hiddenFlags: Int, hiddenNotes: Int, notesInHero: Boolean = false): String? =
        readNotes(hiddenFlags, hiddenNotes, notesInHero)
            ?: moreCount(level, hiddenFlags, if (notesInHero) 0 else hiddenNotes)?.let { "$it in the full report" }

    /** "Read the note in the full report" when the hero named the notes and no flag is hidden. */
    private fun readNotes(hiddenFlags: Int, hiddenNotes: Int, notesInHero: Boolean): String? {
        if (!notesInHero || hiddenFlags > 0 || hiddenNotes <= 0) return null
        return if (hiddenNotes == 1) "Read the note in the full report" else "Read the $hiddenNotes notes in the full report"
    }

    private fun moreCount(level: VerdictLevel, hiddenFlags: Int, hiddenNotes: Int): String? {
        val flags = hiddenFlags.coerceAtLeast(0)
        val notes = hiddenNotes.coerceAtLeast(0)
        val n = flags + notes
        if (n == 0) return null
        val noun = when {
            notes == 0 && level == VerdictLevel.NO_RED_FLAGS -> minorFlagsLabel(n)
            notes == 0 -> redFlagsLabel(n)
            flags == 0 -> if (n == 1) "note" else "notes"
            else -> "checks" // both kinds: at least two
        }
        return "$n more $noun"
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
     * (no fast level, the same level, or UNKNOWN on either side). Never for a [partial] verdict:
     * its level may be raised only because a call failed, which is not something the check found.
     */
    fun levelChange(fastLevel: VerdictLevel?, level: VerdictLevel, partial: Boolean = false): String? {
        if (partial) return null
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
