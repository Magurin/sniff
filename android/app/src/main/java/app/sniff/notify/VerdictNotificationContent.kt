package app.sniff.notify

import app.sniff.core.model.Severity
import app.sniff.core.model.SignalIds
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.ui.components.VerdictSummary
import java.math.BigDecimal
import java.math.RoundingMode

/** Texts of a verdict notification. Android-free for unit tests. */
data class VerdictNotificationContent(
    /** "<Level> · $SYMBOL", e.g. "Danger · $MFROG". */
    val title: String,
    /** Collapsed line: the verdict headline. */
    val text: String,
    /**
     * Expanded: headline, exit cost, up to two more red flags, then one closing line with where
     * the address came from and the data attribution ("From Telegram · Data: CoinGecko").
     */
    val bigText: String,
) {
    companion object {
        const val ATTRIBUTION = "Data: CoinGecko"

        /** Action labels, shared with the summary and tests. */
        const val ACTION_FULL_REPORT = "Full report"
        const val ACTION_VOTE = "Vote"

        fun levelLabel(level: VerdictLevel): String = when (level) {
            VerdictLevel.DANGER -> "Danger"
            VerdictLevel.CAUTION -> "Caution"
            VerdictLevel.NO_RED_FLAGS -> "No red flags"
            VerdictLevel.UNKNOWN -> "Unknown"
        }

        /**
         * The attribution appears once, on the last line of the expanded text. As the sub text it
         * shared the heads-up header row with the title and cut "Danger · $SYM" short.
         *
         * @param sourceLabel name of the app the address arrived in ("Telegram", "Live demo"); the
         *   expanded text ends with "From <sourceLabel> · Data: CoinGecko". Null for alerts without
         *   a chat source: the last line is the attribution alone.
         */
        fun of(response: VerdictResponse, sourceLabel: String? = null): VerdictNotificationContent {
            val level = response.verdict.level
            val label = levelLabel(level)
            val title = "$label · ${tokenLabel(response)}"
            val headline = response.verdict.headline.trim().takeUnless { it.isEmpty() || it.equals(label, ignoreCase = true) }
            val text = headline ?: tokenLine(response)

            val exitCost = exitCostSentence(response.exit.impactPct1000)
            // The headline is written from one red flag; the bullets show the next ones. A partial
            // verdict's headline is about the failed checks, not about a flag.
            val headlineId = if (headline != null && !response.verdict.partial) {
                VerdictSummary.headlineSignal(level, headline, response.signals)?.id
            } else {
                null
            }
            val flags = response.signals
                .filter { it.severity == Severity.DANGER || it.severity == Severity.WARN }
                .filterNot { exitCost != null && it.id == SignalIds.EXIT_COST }
                .filterNot { it.id == headlineId }
                .map { it.title.trim() }
                .filter { it.isNotEmpty() && (headline == null || !headline.contains(it, ignoreCase = true)) }
                .distinct()
                .take(2)
            val big = buildString {
                append(text)
                exitCost?.let { append('\n').append(it) }
                flags.forEach { append("\n• ").append(it) }
                append('\n')
                sourceLabel?.trim()?.takeIf { it.isNotEmpty() }?.let { append("From ").append(it).append(" · ") }
                append(ATTRIBUTION)
            }
            return VerdictNotificationContent(title, text, big)
        }

        /** "$SYMBOL", or the short address when the token has no usable symbol. */
        fun tokenLabel(response: VerdictResponse): String {
            val symbol = response.token.symbol.trim().removePrefix("$").trim()
            return if (symbol.isEmpty() || symbol.none { it.isLetterOrDigit() }) shortAddress(response.mint) else "$$symbol"
        }

        /** "MFROG · Moon Frog": used when the verdict has no headline of its own. */
        private fun tokenLine(response: VerdictResponse): String {
            val symbol = response.token.symbol.trim().takeIf { s -> s.any { it.isLetterOrDigit() } } ?: shortAddress(response.mint)
            val name = response.token.name.trim()
            return if (name.isEmpty() || name.equals(symbol, ignoreCase = true)) symbol else "$symbol · $name"
        }

        /**
         * "Selling $1k costs ~28%": the price impact of a $1,000 sell, from `exit.impactPct1000`.
         * Null when unknown or below [MIN_EXIT_COST_PCT] (not worth a line on a liquid token).
         */
        fun exitCostSentence(impactPct1000: String?): String? {
            val pct = impactPct1000?.trim()?.toBigDecimalOrNull() ?: return null
            if (pct < MIN_EXIT_COST_PCT) return null
            val shown = if (pct >= BigDecimal.TEN) {
                pct.setScale(0, RoundingMode.HALF_UP).toPlainString()
            } else {
                pct.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
            }
            return "Selling \$1k costs ~$shown%"
        }

        private val MIN_EXIT_COST_PCT = BigDecimal.ONE

        /** Label of the "Mute" action, kept short for the action row: "Mute Telegram". */
        fun muteLabel(appLabel: String): String {
            val name = appLabel.trim().ifEmpty { "app" }
            return "Mute " + if (name.length > MAX_APP_LABEL) name.take(MAX_APP_LABEL - 1) + "…" else name
        }

        private const val MAX_APP_LABEL = 16

        /** Toast after muting: what changed and how to undo it. */
        fun mutedToast(appLabel: String): String =
            "Sniff stopped reading ${appLabel.trim().ifEmpty { "this app" }}. Turn it back on in Settings."

        /** Title of the group summary when several alerts are in the shade. */
        fun summaryTitle(count: Int): String = if (count == 1) "1 token alert" else "$count token alerts"

        fun shortAddress(address: String): String =
            if (address.length <= 10) address else address.take(4) + "…" + address.takeLast(4)
    }
}
