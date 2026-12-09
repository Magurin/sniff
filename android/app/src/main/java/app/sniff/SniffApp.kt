package app.sniff

import android.app.Application
import android.content.Context
import android.util.Log
import app.sniff.watch.WatchScheduler
import androidx.work.Configuration
import app.sniff.capture.MlKitStartup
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
 */
class SniffApp : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.appScope.launch { runCatching { MlKitStartup.ensure(this@SniffApp) } }
        // Watchlist re-check every ~15 min on network; KEEP leaves an existing schedule alone.
        // Off the main thread: WorkManager initializes on demand (see the class comment).
        container.appScope.launch {
            runCatching { WatchScheduler.schedule(this@SniffApp) }.onFailure { Log.w("SniffWatch", "schedule failed", it) }
        }
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as SniffApp).container
