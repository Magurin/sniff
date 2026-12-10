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
import app.sniff.widget.SniffWidgetUpdater
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/** Background re-check of the watchlist. Scheduled by [WatchScheduler]. */
class WatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val result = try {
            applicationContext.appContainer.watchChecker.checkAll()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Never a crash loop in the background; the next period tries again.
            Log.w(TAG, "watch check failed: ${e.javaClass.simpleName}")
            return Result.success()
        }
        Log.i(
            TAG,
            "watch check: total=${result.total} checked=${result.checked} failed=${result.failed} " +
                "deferred=${result.deferred} alerts=${result.alerts.size} skipped=${result.skipped}",
        )
        SniffWidgetUpdater.request(applicationContext)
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

    /**
     * Once an hour, as the batch endpoint asks (contracts/api.md, POST /v1/watch/check): watched
     * tokens rarely change faster, and every run costs CoinGecko calls on the backend.
     */
    const val INTERVAL_MINUTES = 60L

    /** The run may happen anywhere in the last [FLEX_MINUTES] of each period (lets Android batch it). */
    const val FLEX_MINUTES = 15L

    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /**
     * Idempotent; call at app start. UPDATE keeps the existing schedule's timing but applies a
     * changed period, so installs that still run the old 15-minute schedule move to hourly.
     */
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<WatchWorker>(
            INTERVAL_MINUTES,
            TimeUnit.MINUTES,
            FLEX_MINUTES,
            TimeUnit.MINUTES,
        )
            .setConstraints(network)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Runs the background worker once now (debug "Run background check"). */
    fun runNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<WatchWorker>().setConstraints(network).build()
        WorkManager.getInstance(context).enqueueUniqueWork(ONE_OFF_WORK, ExistingWorkPolicy.REPLACE, request)
    }
}
