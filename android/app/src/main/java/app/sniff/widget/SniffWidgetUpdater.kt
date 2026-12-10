package app.sniff.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.glance.appwidget.updateAll
import app.sniff.core.model.HistoryEntry
import app.sniff.core.model.HistoryStore
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException

/**
 * Redraws every placed Sniff widget from the local stores. Fire and forget, safe from any thread:
 * a burst of requests (a watch re-check updates each token) becomes one redraw, and nothing
 * happens while no widget is on the home screen.
 */
object SniffWidgetUpdater {
    private const val TAG = "SniffWidget"
    private const val COALESCE_MS = 750L

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> log("update failed", e) },
    )
    private val pending = AtomicBoolean(false)

    fun request(context: Context) {
        val app = context.applicationContext ?: return
        if (!hasWidgets(app)) return
        if (!pending.compareAndSet(false, true)) return
        scope.launch {
            delay(COALESCE_MS)
            pending.set(false)
            try {
                SniffWidget().updateAll(app)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("update failed: ${e.javaClass.simpleName}", null)
            }
        }
    }

    /** True when at least one Sniff widget is placed. */
    fun hasWidgets(context: Context): Boolean = try {
        AppWidgetManager.getInstance(context)
            ?.getAppWidgetIds(ComponentName(context, SniffWidgetReceiver::class.java))
            ?.isNotEmpty() == true
    } catch (_: RuntimeException) {
        false
    }

    private fun log(message: String, e: Throwable?) {
        try {
            Log.w(TAG, message, e)
        } catch (_: RuntimeException) {
            // Log is a stub on the JVM.
        }
    }
}

/**
 * [HistoryStore] that asks for a widget redraw after every write. Wraps the app's history once
 * (AppContainer), so every capture path (notifications, share sheet, paste, QR, token screen)
 * refreshes the "latest checks" rows without a hook of its own.
 */
class WidgetRefreshingHistoryStore(
    private val delegate: HistoryStore,
    private val onChanged: () -> Unit,
) : HistoryStore by delegate {
    override suspend fun record(entry: HistoryEntry) {
        delegate.record(entry)
        onChanged()
    }

    override suspend fun remove(address: String) {
        delegate.remove(address)
        onChanged()
    }

    override suspend fun clear() {
        delegate.clear()
        onChanged()
    }
}

/** The app's history with widget redraws (see [WidgetRefreshingHistoryStore]). */
fun HistoryStore.refreshingWidget(context: Context): HistoryStore {
    val app = context.applicationContext
    return WidgetRefreshingHistoryStore(this) { SniffWidgetUpdater.request(app) }
}
