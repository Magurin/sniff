package app.sniff.data

import android.util.Log
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * Robustness helpers shared by every Preferences DataStore of the app (settings, history,
 * watchlist). A store must never take the app down: a corrupt file starts over empty, and a
 * failed write is logged and dropped instead of throwing into a UI coroutine.
 */
object StoreSafety {
    private const val TAG = "SniffStore"

    /** Replaces an unreadable file with empty preferences (the user loses that store, not the app). */
    fun resetOnCorruption(storeName: String): ReplaceFileCorruptionHandler<Preferences> =
        ReplaceFileCorruptionHandler { e ->
            warn("$storeName store was corrupt; starting over (${e.javaClass.simpleName})", null)
            emptyPreferences()
        }

    /**
     * Runs a store write; on an IO failure (disk full, corrupt file that could not be replaced)
     * logs it and returns [fallback]. Cancellation and programming errors still propagate.
     */
    inline fun <T> write(storeName: String, fallback: T, block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        warn("$storeName write failed: ${e.javaClass.simpleName}", e)
        fallback
    }

    /** [write] for a write without a result. */
    inline fun tryWrite(storeName: String, block: () -> Unit) = write(storeName, Unit, block)

    /** android.util.Log, tolerant of JVM unit tests where it is a stub. */
    fun warn(message: String, e: Throwable?) {
        try {
            Log.w(TAG, message, e)
        } catch (_: RuntimeException) {
            // Not mocked on the JVM.
        }
    }
}
