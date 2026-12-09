package app.sniff

import android.app.Application
import android.content.Context
import android.util.Log
import app.sniff.watch.WatchScheduler

class SniffApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Watchlist re-check every ~15 min on network; KEEP leaves an existing schedule alone.
        runCatching { WatchScheduler.schedule(this) }.onFailure { Log.w("SniffWatch", "schedule failed", it) }
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as SniffApp).container
