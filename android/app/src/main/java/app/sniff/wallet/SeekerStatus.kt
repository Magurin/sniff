package app.sniff.wallet

import android.content.Context
import app.sniff.core.model.SeekerStatusResponse
import app.sniff.core.model.SniffApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

/**
 * Where the Seeker Genesis holder flag lives across launches. Read synchronously at app start by
 * [app.sniff.watch.WatchScheduler] (holders get the 30-minute watchlist interval).
 */
interface SeekerPerkStore {
    /** The wallet last confirmed as a Seeker Genesis Token holder, or null. */
    var holderWallet: String?
}

class PrefsSeekerPerkStore(context: Context) : SeekerPerkStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override var holderWallet: String?
        get() = prefs.getString(KEY_HOLDER, null)
        set(value) {
            prefs.edit().apply { if (value == null) remove(KEY_HOLDER) else putString(KEY_HOLDER, value) }.apply()
        }

    companion object {
        private const val PREFS = "seeker_perks"
        private const val KEY_HOLDER = "genesis_holder_wallet"

        /** True when the last checked wallet holds a Seeker Genesis Token. */
        fun isHolder(context: Context): Boolean = PrefsSeekerPerkStore(context).holderWallet != null
    }
}

class InMemorySeekerPerkStore(override var holderWallet: String? = null) : SeekerPerkStore

/**
 * Seeker status of wallets (`GET /v1/seeker/{wallet}`, contract v1.3), cached like the backend
 * (10 minutes per wallet). A backend without the endpoint (404) or any failure yields null: callers
 * hide the badge, the SKR row and the perks rather than show an error.
 *
 * Each answer updates the persisted holder flag; [onHolderChanged] runs when holder status flips
 * (the app reschedules the watchlist check with the new interval).
 */
class SeekerStatusRepository(
    private val api: SniffApi,
    private val store: SeekerPerkStore,
    private val onHolderChanged: (Boolean) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _holderWallet = MutableStateFlow(store.holderWallet)

    /** The wallet confirmed as a Genesis holder (persisted), or null. */
    val holderWallet: StateFlow<String?> = _holderWallet.asStateFlow()

    private val cache = ConcurrentHashMap<String, Pair<Long, SeekerStatusResponse>>()

    fun isHolder(wallet: String?): Boolean = wallet != null && _holderWallet.value == wallet

    /** Null when the backend has no v1.3 endpoint, is unreachable, or answered something unusable. */
    suspend fun status(wallet: String, forceRefresh: Boolean = false): SeekerStatusResponse? {
        if (!forceRefresh) {
            cache[wallet]?.let { (at, cached) -> if (clock() - at < TTL_MS) return cached }
        }
        val fresh = try {
            api.seekerStatus(wallet)
        } catch (e: CancellationException) {
            throw e
        } catch (_: NotImplementedError) {
            null
        } catch (_: Exception) {
            null // SniffApiException: NOT_FOUND on a pre-v1.3 backend, network, rate limit.
        } ?: return null
        if (fresh.wallet.isNotEmpty() && fresh.wallet != wallet) return null
        cache[wallet] = clock() to fresh
        record(wallet, fresh.genesis.holder)
        return fresh
    }

    private fun record(wallet: String, holder: Boolean) {
        val before = store.holderWallet
        // The flag follows the wallet checked last: the perk belongs to whoever holds the token now.
        val after = if (holder) wallet else null
        if (after == before) return
        store.holderWallet = after
        _holderWallet.value = after
        if ((after != null) != (before != null)) onHolderChanged(after != null)
    }

    companion object {
        /** Matches the backend's cache for this endpoint. */
        const val TTL_MS = 10 * 60_000L
    }
}
