package app.sniff.ui

import android.content.Context
import android.content.Intent
import app.sniff.MainActivity
import app.sniff.core.extract.TokenExtractor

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

    /**
     * Mint from an intent built by [openToken], if any. [MainActivity] is exported (launcher), so
     * any app can send this extra: only a base58 string that decodes to a 32-byte address is
     * accepted; anything else is ignored.
     */
    fun mintOf(intent: Intent?): String? {
        val raw = try {
            intent?.getStringExtra(EXTRA_MINT)
        } catch (_: RuntimeException) {
            // A malformed extras bundle from another app (BadParcelableException and friends).
            null
        }
        return validMint(raw)
    }

    /** [raw] trimmed if it is a Solana address (base58, 32 bytes), else null. */
    fun validMint(raw: String?): String? {
        val mint = raw?.trim() ?: return null
        return mint.takeIf { TokenExtractor.isAddress(it) }
    }
}
