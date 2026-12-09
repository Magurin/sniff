package app.sniff.notify

import app.sniff.core.model.Severity
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse

/** Texts of a verdict notification. Android-free for unit tests. */
data class VerdictNotificationContent(
    /** "<Level>: <headline>". */
    val title: String,
    /** Collapsed line: "<SYMBOL> · <name>". */
    val text: String,
    /** Expanded: token line, up to two more red flags, and the attribution line. */
    val bigText: String,
) {
    companion object {
        const val ATTRIBUTION = "Data: CoinGecko"

        fun levelLabel(level: VerdictLevel): String = when (level) {
            VerdictLevel.DANGER -> "Danger"
            VerdictLevel.CAUTION -> "Caution"
            VerdictLevel.NO_RED_FLAGS -> "No red flags"
            VerdictLevel.UNKNOWN -> "Unknown"
        }

        fun of(response: VerdictResponse): VerdictNotificationContent {
            val level = response.verdict.level
            val headline = response.verdict.headline.trim()
            val label = levelLabel(level)
            val title = if (headline.isEmpty() || headline.equals(label, ignoreCase = true)) label else "$label: $headline"

            val symbol = response.token.symbol.trim().ifEmpty { shortAddress(response.mint) }
            val name = response.token.name.trim()
            val tokenLine = if (name.isEmpty() || name.equals(symbol, ignoreCase = true)) symbol else "$symbol · $name"

            // The headline usually repeats the first red flag; show the next ones.
            val flags = response.signals
                .filter { it.severity == Severity.DANGER || it.severity == Severity.WARN }
                .map { it.title.trim() }
                .filter { it.isNotEmpty() && !headline.contains(it, ignoreCase = true) }
                .distinct()
                .take(2)
            val big = buildString {
                append(tokenLine)
                flags.forEach { append("\n• ").append(it) }
                append('\n').append(ATTRIBUTION)
            }
            return VerdictNotificationContent(title, tokenLine, big)
        }

        /** Label of the "Mute" action, kept short for the action row: "Mute Telegram". */
        fun muteLabel(appLabel: String): String {
            val name = appLabel.trim().ifEmpty { "app" }
            return "Mute " + if (name.length > MAX_APP_LABEL) name.take(MAX_APP_LABEL - 1) + "…" else name
        }

        private const val MAX_APP_LABEL = 16

        /** Toast after muting: what changed and how to undo it. */
        fun mutedToast(appLabel: String): String =
            "Sniff stopped reading ${appLabel.trim().ifEmpty { "this app" }}. Turn it back on in Settings."

        fun shortAddress(address: String): String =
            if (address.length <= 10) address else address.take(4) + "…" + address.takeLast(4)
    }
}
