package app.sniff

import android.content.Context
import android.util.Log
import app.sniff.core.model.HistoryStore
import app.sniff.core.model.SettingsStore
import app.sniff.core.model.SniffApi
import app.sniff.core.model.VerdictRepository
import app.sniff.core.model.WalletGateway
import app.sniff.data.CachingVerdictRepository
import app.sniff.data.ConnectivityMonitor
import app.sniff.data.FixtureSniffApi
import app.sniff.data.DataStoreHistoryStore
import app.sniff.data.DataStoreSettingsStore
import app.sniff.data.HttpSniffApi
import app.sniff.data.InstallId
import app.sniff.data.InstallIdInterceptor
import app.sniff.notify.VerdictNotifier
import app.sniff.trade.SolanaRpc
import app.sniff.ui.components.TokenImages
import app.sniff.ui.components.TokenLogos
import app.sniff.trade.TradeService
import app.sniff.wallet.PrefsSeekerPerkStore
import app.sniff.wallet.SeekerConnectWalletGateway
import app.sniff.wallet.SeekerStatusRepository
import app.sniff.watch.WatchScheduler
import app.sniff.watch.WatchChecker
import app.sniff.watch.WatchNotifier
import app.sniff.watch.WatchlistStore
import app.sniff.widget.refreshingWidget
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Manual DI: one instance per process, created in [SniffApp]. Everything is lazy so a
 * component that is not used yet (or still a stub) costs nothing at startup.
 * Get it anywhere with `(context.applicationContext as SniffApp).container`.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    /**
     * Process-wide scope for work that must outlive a screen. A failure in one launch is logged
     * and never takes the process down (e.g. the wallet's cached-session restore at startup, or a
     * DataStore error in a background write).
     */
    val appScope: CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> logUncaught(e) },
    )

    val apiBaseUrl: String = BuildConfig.API_BASE_URL

    /** Random per-install id for the backend's rate limiting (`X-Sniff-Install`). */
    val installId: InstallId by lazy { InstallId.of(appContext) }

    val okHttp: OkHttpClient by lazy {
        val apiHost = apiBaseUrl.toHttpUrl().host
        OkHttpClient.Builder()
            // Only requests to the Sniff backend get the header; RPC and image hosts never do.
            .addInterceptor(InstallIdInterceptor(apiHost) { installId.value })
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Debug builds answer the contract fixture addresses (`Fixture…`) locally so every screen
     * can be exercised without a backend; all other addresses go to [apiBaseUrl].
     */
    val api: SniffApi by lazy {
        // The client (TLS setup) is built on the first request, off the main thread: screens
        // create their ViewModels (and so the api) during their first composition.
        val http = HttpSniffApi(apiBaseUrl, lazy { okHttp })
        if (BuildConfig.DEBUG) FixtureSniffApi(http) else http
    }
    val verdicts: VerdictRepository by lazy { CachingVerdictRepository(api) }
    /** Every write also redraws the home-screen widget (all capture paths record through here). */
    val history: HistoryStore by lazy { DataStoreHistoryStore(appContext).refreshingWidget(appContext) }

    /** Concrete type exposed for the UI-only theme preference. */
    val settingsStore: DataStoreSettingsStore by lazy { DataStoreSettingsStore(appContext) }
    val settings: SettingsStore get() = settingsStore

    val connectivity: ConnectivityMonitor by lazy { ConnectivityMonitor(appContext, appScope) }

    private val seekerWalletLazy = lazy { SeekerConnectWalletGateway(appContext, appScope) }

    /** Concrete type exposed so the UI root can render its `dialogs`. */
    val seekerWallet: SeekerConnectWalletGateway by seekerWalletLazy
    val wallet: WalletGateway get() = seekerWallet

    val trade: TradeService by lazy {
        val rpc = SolanaRpc(okHttp)
        TradeService(api, wallet, balances = rpc, tokens = rpc, blockHeights = rpc, chain = rpc, statuses = rpc)
    }
    val notifier: VerdictNotifier by lazy { VerdictNotifier(appContext) }

    /**
     * Seeker status (v1.3): Genesis holder badge and perks, SKR balance. When holder status flips,
     * the watchlist schedule moves between 60 and 30 minutes.
     */
    val seeker: SeekerStatusRepository by lazy {
        SeekerStatusRepository(api, PrefsSeekerPerkStore(appContext), onHolderChanged = {
            appScope.launch { runCatching { WatchScheduler.schedule(appContext) } }
        })
    }

    /** Watched tokens. Add one after a buy with `watchlist.watch(verdict)`. */
    val watchlist: WatchlistStore by lazy { WatchlistStore(appContext) }
    val watchNotifier: WatchNotifier by lazy { WatchNotifier(appContext) }
    val watchChecker: WatchChecker by lazy { WatchChecker(watchlist, api, watchNotifier) }

    /** The wallet if something already built it; never builds it (for paths that must not wait). */
    fun walletIfReady(): WalletGateway? = if (seekerWalletLazy.isInitialized()) seekerWallet else null

    @Volatile
    private var prewarmed = false

    /**
     * Builds what the first screen needs (the wallet, both DataStores, the verdict cache, OkHttp
     * with its TLS setup, the logo cache and image loader) on a background thread, so the main
     * thread draws the first frame while this runs. Each piece is lazy: if the UI asks for one
     * first, it builds it, and the other waits for it. Idempotent and cheap to call from `onCreate`
     * (MainActivity and the share sheet).
     */
    fun prewarm() {
        if (prewarmed) return
        prewarmed = true
        appScope.launch(Dispatchers.IO) {
            // In the order the first composition asks for them.
            runCatching { seekerWallet }
            runCatching { settingsStore }
            runCatching { history }
            runCatching { verdicts }
            runCatching { okHttp }
            runCatching { TokenLogos.init(appContext) }
            runCatching { TokenImages.loader(appContext) }
        }
    }

    private fun logUncaught(e: Throwable) {
        try {
            Log.e(TAG, "uncaught in appScope: ${e.javaClass.simpleName}", e)
        } catch (_: RuntimeException) {
            // Log is a stub on the JVM.
        }
    }

    private companion object {
        const val TAG = "SniffApp"
    }
}
