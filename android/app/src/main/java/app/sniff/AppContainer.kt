package app.sniff

import android.content.Context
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
import app.sniff.notify.VerdictNotifier
import app.sniff.trade.SolanaRpc
import app.sniff.trade.TradeService
import app.sniff.wallet.SeekerConnectWalletGateway
import app.sniff.watch.WatchChecker
import app.sniff.watch.WatchNotifier
import app.sniff.watch.WatchlistStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Manual DI: one instance per process, created in [SniffApp]. Everything is lazy so a
 * component that is not used yet (or still a stub) costs nothing at startup.
 * Get it anywhere with `(context.applicationContext as SniffApp).container`.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    /** Process-wide scope for work that must outlive a screen. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val apiBaseUrl: String = BuildConfig.API_BASE_URL

    val okHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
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
        val http = HttpSniffApi(apiBaseUrl, okHttp)
        if (BuildConfig.DEBUG) FixtureSniffApi(http) else http
    }
    val verdicts: VerdictRepository by lazy { CachingVerdictRepository(api) }
    val history: HistoryStore by lazy { DataStoreHistoryStore(appContext) }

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

    /** Watched tokens. Add one after a buy with `watchlist.watch(verdict)`. */
    val watchlist: WatchlistStore by lazy { WatchlistStore(appContext) }
    val watchNotifier: WatchNotifier by lazy { WatchNotifier(appContext) }
    val watchChecker: WatchChecker by lazy { WatchChecker(watchlist, verdicts, watchNotifier) }

    /** The wallet if something already built it; never builds it (for paths that must not wait). */
    fun walletIfReady(): WalletGateway? = if (seekerWalletLazy.isInitialized()) seekerWallet else null

    @Volatile
    private var prewarmed = false

    /**
     * Builds what the verdict sheet needs (OkHttp with its TLS setup, the verdict cache, both
     * DataStores, the wallet) on a background thread, so an overlay started on a cold process
     * draws its first frame while this runs. Idempotent and cheap to call from `onCreate`.
     */
    fun prewarm() {
        if (prewarmed) return
        prewarmed = true
        appScope.launch(Dispatchers.IO) {
            runCatching { verdicts }
            runCatching { settingsStore }
            runCatching { history }
            runCatching { seekerWallet }
        }
    }
}
