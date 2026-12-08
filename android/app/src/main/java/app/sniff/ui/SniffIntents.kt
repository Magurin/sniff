package app.sniff.ui

import android.content.Context
import android.content.Intent
import app.sniff.MainActivity

/**
 * Intents into the app's screens, for capture (stream C) and notifications.
 *
 * Token screen: `adb shell am start -n app.sniff/.MainActivity --es mint <mint>`.
 */
object SniffIntents {
    /** String extra on [MainActivity]: open the token screen for this mint (or pool address). */
    const val EXTRA_MINT = "mint"

    /** Opens the token screen. Safe from a notification PendingIntent or a non-activity context. */
    fun openToken(context: Context, mint: String): Intent =
        Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_MINT, mint)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** Mint from an intent built by [openToken], if any. */
    fun mintOf(intent: Intent?): String? = intent?.getStringExtra(EXTRA_MINT)?.trim()?.takeIf { it.isNotEmpty() }
}
