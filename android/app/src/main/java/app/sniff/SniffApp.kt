package app.sniff

import android.app.Application
import android.content.Context
import android.os.StrictMode
import android.util.Log
import app.sniff.watch.WatchScheduler
import androidx.work.Configuration
import app.sniff.capture.MlKitStartup
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keep [onCreate] tiny: every process start (launcher, share sheet, notification listener,
 * alert actions) runs it on the main thread before anything is drawn.
 *
 * Start-up work removed from the main thread (see the `tools:node="remove"` entries in the manifest):
 * - ML Kit's `MlKitInitProvider`: started here in the background instead, and again on demand
 *   by [MlKitStartup.ensure] right before any ML Kit client.
 * - WorkManager's App Startup initializer: WorkManager now starts on demand, on the first
 *   `WorkManager.getInstance(context)`, with [workManagerConfiguration].
 *
 * Both run [DEFERRED_START_MS] after process start, so they do not compete with the first frame
 * for the CPU (WorkManager opens its database, ML Kit registers its components).
 */
class SniffApp : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun onCreate() {
        if (BuildConfig.DEBUG) enableStrictMode()
        super.onCreate()
        container = AppContainer(this)
        container.appScope.launch {
            delay(DEFERRED_START_MS)
            runCatching { MlKitStartup.ensure(this@SniffApp) }
            // Watchlist re-check about hourly on network; an existing schedule keeps its timing.
            // Off the main thread: WorkManager initializes on demand (see the class comment).
            runCatching { WatchScheduler.schedule(this@SniffApp) }.onFailure { Log.w("SniffWatch", "schedule failed", it) }
        }
    }

    /** Debug builds only: logs (never crashes on) disk or network access on the main thread, leaks. */
    private fun enableStrictMode() {
        StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
        StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().detectAll().penaltyLog().build())
    }

    private companion object {
        /** Long enough for the first frames of a cold start on a slow phone. */
        const val DEFERRED_START_MS = 3_000L
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as SniffApp).container
