package app.sniff.watch

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.sniff.appContainer
import java.util.concurrent.TimeUnit

/** Background re-check of the watchlist. Scheduled by [WatchScheduler]. */
class WatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val result = applicationContext.appContainer.watchChecker.checkAll()
        Log.i(TAG, "watch check: total=${result.total} checked=${result.checked} failed=${result.failed} alerts=${result.alerts.size} skipped=${result.skipped}")
        // Failures are per token and the next period retries them anyway.
        return Result.success()
    }

    private companion object {
        const val TAG = "SniffWatch"
    }
}

object WatchScheduler {
    const val PERIODIC_WORK = "sniff-watch-periodic"
    const val ONE_OFF_WORK = "sniff-watch-now"

    /** WorkManager's minimum period. */
    const val INTERVAL_MINUTES = 15L

    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Idempotent: keeps an existing schedule. Call at app start. */
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<WatchWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
            .setConstraints(network)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Runs the background worker once now (debug "Run background check"). */
    fun runNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<WatchWorker>().setConstraints(network).build()
        WorkManager.getInstance(context).enqueueUniqueWork(ONE_OFF_WORK, ExistingWorkPolicy.REPLACE, request)
    }
}
