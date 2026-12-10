package app.sniff.ui.home

/**
 * The chat-alert status line on home: "Chat alerts on · Telegram, X, Discord", or
 * "Chat alerts off" with a "Turn on" that fixes [missing]. Android-free for unit tests.
 */
data class ChatAlertStatus(val on: Boolean, val text: String, val missing: Missing?) {

    /** The first thing that keeps chat alerts off, in the order the user should fix them. */
    enum class Missing { NOTIFICATION_ACCESS, CAPTURE_SWITCH, POST_NOTIFICATIONS, NO_APPS }

    companion object {
        const val TURN_ON = "Turn on"
        private const val SHOWN_APPS = 3

        /**
         * @param appLabels names of the allowed apps, most important first (duplicates and the
         *   Telegram variants collapse into one name)
         */
        fun of(
            listenerEnabled: Boolean,
            captureEnabled: Boolean,
            canPostNotifications: Boolean,
            appLabels: List<String>,
        ): ChatAlertStatus {
            val apps = appLabels.map(::shortName).filter { it.isNotEmpty() }.distinct()
            val missing = when {
                !listenerEnabled -> Missing.NOTIFICATION_ACCESS
                !captureEnabled -> Missing.CAPTURE_SWITCH
                !canPostNotifications -> Missing.POST_NOTIFICATIONS
                apps.isEmpty() -> Missing.NO_APPS
                else -> null
            }
            if (missing != null) return ChatAlertStatus(false, "Chat alerts off", missing)
            val shown = apps.take(SHOWN_APPS).joinToString(", ")
            val more = if (apps.size > SHOWN_APPS) " +${apps.size - SHOWN_APPS}" else ""
            return ChatAlertStatus(true, "Chat alerts on · $shown$more", null)
        }

        /** "Telegram (direct)" and "Telegram X" are all Telegram on a status line. */
        private fun shortName(label: String): String {
            val name = label.trim()
            return if (name.startsWith("Telegram")) "Telegram" else name
        }
    }
}

/**
 * Whether home offers "Check the address in your clipboard". Decided from the clip's
 * description only (no read, so no Android 12+ "pasted from your clipboard" toast); the text
 * itself is read when the user taps the chip.
 */
object ClipboardOffer {
    /** Older clips are probably not what the user came to check. */
    const val MAX_AGE_MS = 30 * 60 * 1000L

    /**
     * @param clipTimestamp when the clip was copied (`ClipDescription.getTimestamp`), 0 if unknown
     * @param handledTimestamp the clip the user already checked or dismissed
     */
    fun shouldOffer(hasText: Boolean, sensitive: Boolean, clipTimestamp: Long, now: Long, handledTimestamp: Long): Boolean {
        if (!hasText || sensitive || clipTimestamp <= 0L) return false
        if (clipTimestamp == handledTimestamp) return false
        return now - clipTimestamp in 0..MAX_AGE_MS
    }
}
