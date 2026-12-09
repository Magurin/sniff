package app.sniff.ui.share

import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.notify.VerdictNotificationContent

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
        scoreLine(v)?.let { append(" (").append(it).append(')') }
        append('\n').append("Mint: ").append(v.mint)
        append('\n').append(CHECKED_WITH).append(": ").append(SITE_URL)
        append('\n').append(ATTRIBUTION)
    }

    /** Chooser and email subject. */
    fun subject(v: VerdictResponse): String =
        "${tokenLabel(v)}: ${VerdictNotificationContent.levelLabel(v.verdict.level)} on Sniff"

    /** "score 12/100"; none for UNKNOWN, where the score means nothing. */
    fun scoreLine(v: VerdictResponse): String? =
        if (v.verdict.level == VerdictLevel.UNKNOWN) null else "score ${v.verdict.score.coerceIn(0, 100)}/100"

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
