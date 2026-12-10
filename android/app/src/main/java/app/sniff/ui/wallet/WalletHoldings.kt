package app.sniff.ui.wallet

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.sniff.core.model.SeekerStatusResponse
import app.sniff.core.model.SniffApi
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.WalletSession
import app.sniff.core.model.WalletToken
import app.sniff.core.model.WalletTokensResponse
import app.sniff.ui.components.Load
import app.sniff.ui.components.UiError
import app.sniff.ui.components.toUiError
import app.sniff.wallet.SeekerStatusRepository
import app.sniff.watch.WatchAllResult
import app.sniff.watch.WatchlistStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import kotlin.coroutines.cancellation.CancellationException

/** Pure helpers for the wallet list. Unit-tested. */
object WalletHoldings {
    fun isRisky(level: VerdictLevel?): Boolean = level == VerdictLevel.DANGER || level == VerdictLevel.CAUTION

    /** DANGER, then CAUTION, then the rest; the backend's value order is kept inside each group. */
    fun riskFirst(items: List<WalletToken>): List<WalletToken> =
        items.withIndex()
            .sortedWith(compareBy({ riskRank(it.value.level) }, { it.index }))
            .map { it.value }

    private fun riskRank(level: VerdictLevel?): Int = when (level) {
        VerdictLevel.DANGER -> 0
        VerdictLevel.CAUTION -> 1
        else -> 2
    }

    /** Sum of the priced holdings as a decimal string; null when nothing is priced. */
    fun totalUsd(items: List<WalletToken>): String? {
        val values = items.mapNotNull { it.valueUsd?.trim()?.toBigDecimalOrNull() }
        if (values.isEmpty()) return null
        return values.fold(BigDecimal.ZERO, BigDecimal::add).stripTrailingZeros().toPlainString()
    }

    fun risky(items: List<WalletToken>): List<WalletToken> = items.filter { isRisky(it.level) }

    /** Wallet tokens are a v1.1 endpoint: a backend without it answers 404, which is not "no token". */
    fun errorOf(e: Throwable): UiError {
        val ui = e.toUiError()
        return when (ui.kind) {
            UiError.Kind.NOT_FOUND, UiError.Kind.NOT_READY, UiError.Kind.BAD_ADDRESS -> UiError(
                UiError.Kind.NOT_READY,
                "Wallet view isn't available yet",
                "Sniff's server can't list wallet tokens right now. Try again later.",
            )
            else -> ui
        }
    }
}

data class HoldingsState(
    /** Address being shown; null while no wallet is connected. */
    val address: String? = null,
    /** `.skr` name, when the wallet has one. */
    val skrName: String? = null,
    val tokens: Load<WalletTokensResponse> = Load.Loading,
    /** A refresh is running while the previous list stays on screen. */
    val refreshing: Boolean = false,
    /** v1.3 Seeker status; null while loading or when the backend doesn't have it (then nothing shows). */
    val seeker: SeekerStatusResponse? = null,
) {
    /** The `.skr` name from `/name`, else from the Seeker status. */
    val displayName: String? get() = skrName ?: seeker?.skrName?.trim()?.takeIf { it.isNotEmpty() }

    val genesisHolder: Boolean get() = seeker?.genesis?.holder == true

    /** SKR logo: the wallet list's when it has one, else CoinGecko's. */
    val skrLogoUrl: String
        get() = tokens.valueOrNull?.items?.firstOrNull { it.mint == app.sniff.core.model.Skr.MINT }?.imageUrl
            ?: app.sniff.core.model.Skr.LOGO_URL

    /** Risk-first order. */
    val items: List<WalletToken> get() = tokens.valueOrNull?.items?.let(WalletHoldings::riskFirst).orEmpty()
}

/**
 * Holdings of the connected wallet: `.skr` name, tokens with fast verdict levels, and (v1.3) the
 * Seeker status: Genesis badge and SKR balance, hidden when [seeker] is null or has no answer.
 */
class WalletHoldingsViewModel(
    private val api: SniffApi,
    session: StateFlow<WalletSession?>,
    private val watchlist: WatchlistStore,
    private val seeker: SeekerStatusRepository? = null,
) : ViewModel() {

    private val _state = MutableStateFlow(HoldingsState())
    val state: StateFlow<HoldingsState> = _state.asStateFlow()
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            session.map { it?.address }.distinctUntilChanged().collect { load(it, keepContent = false) }
        }
    }

    fun refresh() = load(_state.value.address, keepContent = true)

    /** Adds every DANGER/CAUTION holding to the watchlist (up to its size limit). */
    suspend fun watchRisky(): WatchAllResult = watchlist.watchAll(WalletHoldings.risky(_state.value.items))

    private fun load(address: String?, keepContent: Boolean) {
        loadJob?.cancel()
        if (address == null) {
            _state.value = HoldingsState()
            return
        }
        _state.update {
            if (keepContent && it.address == address && it.tokens is Load.Ready) it.copy(refreshing = true) else HoldingsState(address)
        }
        loadJob = viewModelScope.launch {
            seeker?.let { repo ->
                launch {
                    val status = repo.status(address, forceRefresh = keepContent)
                    // A failed refresh keeps what is on screen.
                    if (status != null) _state.update { if (it.address == address) it.copy(seeker = status) else it }
                }
            }
            launch {
                val name = try {
                    api.skrName(address).skr?.trim()?.takeIf { it.isNotEmpty() }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null // Fall back to the short address.
                }
                if (name != null) _state.update { if (it.address == address) it.copy(skrName = name) else it }
            }
            val tokens: Load<WalletTokensResponse> = try {
                Load.Ready(api.walletTokens(address))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Load.Failed(WalletHoldings.errorOf(e))
            }
            _state.update { s ->
                when {
                    s.address != address -> s
                    // A failed refresh keeps the list on screen.
                    tokens is Load.Failed && s.tokens is Load.Ready -> s.copy(refreshing = false)
                    else -> s.copy(tokens = tokens, refreshing = false)
                }
            }
        }
    }
}
