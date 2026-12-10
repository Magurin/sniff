package app.sniff.ui.share

import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.notify.VerdictNotificationContent
import app.sniff.ui.components.Format
import app.sniff.ui.components.VerdictSummary

/** Texts of a shared verdict card. Android-free for unit tests. */
object ShareText {
    const val SITE_URL = "https://magurin.github.io/sniff/"
    const val SITE_LABEL = "magurin.github.io/sniff"
    const val CHECKED_WITH = "Checked with Sniff"
    const val ATTRIBUTION = "Data provided by CoinGecko"

    /** Signals shown on the card. */
    const val CARD_SIGNALS = 3

    /** The message that goes with the image: verdict line, mint, link and attribution. */
    fun message(v: VerdictResponse): String = buildString {
        append(tokenLabel(v)).append(": ").append(VerdictNotificationContent.levelLabel(v.verdict.level))
        val headline = v.verdict.headline.trim()
        if (headline.isNotEmpty() && !headline.equals(VerdictNotificationContent.levelLabel(v.verdict.level), ignoreCase = true)) {
            append(" — ").append(headline)
        }
        countLine(v)?.let { append(" (").append(it).append(')') }
        append('\n').append("Mint: ").append(v.mint)
        VerdictSummary.checkedAt(v.asOf)?.let { append('\n').append(it) }
        append('\n').append(CHECKED_WITH).append(": ").append(SITE_URL)
        append('\n').append(ATTRIBUTION)
    }

    /** Chooser and email subject. */
    fun subject(v: VerdictResponse): String =
        "${tokenLabel(v)}: ${VerdictNotificationContent.levelLabel(v.verdict.level)} on Sniff"

    /**
     * "4 red flags" or "4 checks run"; none for UNKNOWN, when there is nothing to count, or when
     * the headline already says it.
     */
    fun countLine(v: VerdictResponse): String? =
        if (v.verdict.level == VerdictLevel.UNKNOWN) null else VerdictSummary.heroCount(v)?.text

    /**
     * The card's stats row: liquidity, cost of selling $1k and pool age (aged against `asOf`, so
     * the card says what was true when it was checked). Missing values show a dash.
     */
    fun stats(v: VerdictResponse): List<Pair<String, String>> {
        val asOf = Format.parseInstant(v.asOf)
        val created = Format.parseInstant(v.market.mainPool?.createdAt)
        return listOf(
            "Liquidity" to Format.usdCompact(v.market.liquidityUsd),
            "Sell \$1k" to (v.exit.impactPct1000?.let { "−" + Format.percent(it) } ?: Format.DASH),
            "Pool age" to (if (created != null && asOf != null) Format.age(created, asOf) else Format.DASH),
        )
    }

    /** "$SYMBOL", falling back to the short mint. */
    fun tokenLabel(v: VerdictResponse): String {
        val symbol = v.token.symbol.trim()
        return if (symbol.isEmpty()) VerdictNotificationContent.shortAddress(v.mint) else "$$symbol"
    }

    /** `sniff-<symbol>-<level>.png`, ASCII letters and digits only. */
    fun fileName(v: VerdictResponse): String {
        val symbol = v.token.symbol.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }.take(16).lowercase()
            .ifEmpty { v.mint.filter { it.isLetterOrDigit() }.take(8).lowercase() }
            .ifEmpty { "token" }
        val level = v.verdict.level.name.lowercase().replace('_', '-')
        return "sniff-$symbol-$level.png"
    }
}
