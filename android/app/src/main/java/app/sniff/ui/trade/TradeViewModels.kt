package app.sniff.ui.trade

import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.sniff.core.model.Community
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.Vote
import app.sniff.core.model.WalletSession
import app.sniff.trade.TxCheck
import app.sniff.ui.components.Format
import app.sniff.ui.components.Load
import app.sniff.ui.components.UiError
import app.sniff.ui.components.toUiError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the buy screen shows about the token. */
data class BuyTarget(val mint: String, val symbol: String, val level: VerdictLevel, val headline: String) {
    companion object {
        fun of(v: VerdictResponse) = BuyTarget(v.mint, v.token.symbol, v.verdict.level, v.verdict.headline)
    }
}

sealed interface TxStage {
    data object Editing : TxStage
    data object AwaitingWallet : TxStage

    /** The wallet signed; the swap is being sent and confirmed on Solana. */
    data object Sending : TxStage
    data class Bought(val signature: String, val outAmountUi: String?) : TxStage

    /** A sell went through; [outSolUi] is what the quote promised, in SOL. */
    data class Sold(val signature: String, val outSolUi: String?) : TxStage
    data class Failed(val error: UiError) : TxStage
}

data class BuyUiState(
    val target: BuyTarget,
    val presets: List<Long> = PRESETS,
    /** Chosen preset, or null when the custom field is active. */
    val preset: Long? = PRESETS.first(),
    val customText: String = "",
    val wallet: WalletSession? = null,
    /** Null while there is nothing to quote (no wallet or no valid amount). */
    val quote: Load<SwapOrderResponse>? = null,
    val stage: TxStage = TxStage.Editing,
    val connecting: Boolean = false,
    val connectError: UiError? = null,
    /** What the pre-sign check confirmed for the quote on screen. */
    val check: TxCheck? = null,
) {
    val lamports: Long? get() = preset ?: Format.lamportsOf(customText)
    val canBuy: Boolean get() = wallet != null && lamports != null && stage == TxStage.Editing && quote is Load.Ready

    companion object {
        val PRESETS = listOf(10_000_000L, 50_000_000L, 100_000_000L)
    }
}

/** Buy flow state. Logic lives behind [TradeActions] (stream W). */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class BuyViewModel(
    target: BuyTarget,
    private val actions: TradeActions,
    defaultLamports: Long = BuyUiState.PRESETS.first(),
    /** Called once after a successful buy, e.g. to add the token to the watchlist. Failures are ignored. */
    private val onBought: suspend (BuyTarget) -> Unit = {},
) : ViewModel() {
    private val _state = MutableStateFlow(
        BuyUiState(target = target, preset = defaultLamports.takeIf { it in BuyUiState.PRESETS } ?: BuyUiState.PRESETS.first()),
    )
    val state: StateFlow<BuyUiState> = _state.asStateFlow()
    private var quoteJob: Job? = null

    init {
        viewModelScope.launch { actions.session.collect { s -> _state.update { it.copy(wallet = s) } } }
        viewModelScope.launch {
            combine(_state.map { it.lamports }.distinctUntilChanged(), actions.session.map { it?.address }.distinctUntilChanged()) { l, a -> l to a }
                .debounce(350)
                .collect { (lamports, address) -> requote(lamports, address) }
        }
    }

    private fun requote(lamports: Long?, address: String?) {
        quoteJob?.cancel()
        if (lamports == null || address == null) {
            _state.update { it.copy(quote = null, check = null) }
            return
        }
        _state.update { it.copy(quote = Load.Loading, check = null) }
        quoteJob = viewModelScope.launch {
            val (result, check) = try {
                val q = actions.quote(_state.value.target.mint, lamports)
                Load.Ready(q.order) to q.check
            } catch (e: Throwable) {
                Load.Failed(e.toTradeUiError()) to null
            }
            _state.update { it.copy(quote = result, check = check) }
        }
    }

    fun selectPreset(lamports: Long) = _state.update { it.copy(preset = lamports, stage = TxStage.Editing) }

    fun editCustom(text: String) = _state.update {
        it.copy(preset = null, customText = text.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(12), stage = TxStage.Editing)
    }

    fun retryQuote() = requote(_state.value.lamports, _state.value.wallet?.address)

    fun connect(host: ComponentActivity) {
        _state.update { it.copy(connecting = true, connectError = null) }
        viewModelScope.launch {
            val error = try {
                actions.connect(host)
                null
            } catch (e: Throwable) {
                e.toUiError()
            }
            _state.update { it.copy(connecting = false, connectError = error) }
        }
    }

    fun buy(host: ComponentActivity) {
        val s = _state.value
        val lamports = s.lamports ?: return
        _state.update { it.copy(stage = TxStage.AwaitingWallet) }
        viewModelScope.launch {
            val stage = try {
                val r = actions.buy(host, s.target.mint, lamports) { _state.update { it.copy(stage = TxStage.Sending) } }
                runCatching { onBought(s.target) }
                TxStage.Bought(r.signature, (s.quote as? Load.Ready)?.value?.outAmountUi)
            } catch (e: Throwable) {
                TxStage.Failed(e.toTradeUiError())
            }
            _state.update { it.copy(stage = stage) }
        }
    }

    fun backToEditing() = _state.update { it.copy(stage = TxStage.Editing) }
}

sealed interface VoteStage {
    data object Choosing : VoteStage
    data object AwaitingWallet : VoteStage
    data class Counted(val community: Community, val verified: Boolean) : VoteStage
    data class Failed(val error: UiError) : VoteStage
}

data class VoteUiState(
    val mint: String,
    val symbol: String,
    val community: Community,
    val choice: Vote? = null,
    val wallet: WalletSession? = null,
    val stage: VoteStage = VoteStage.Choosing,
    val connecting: Boolean = false,
    val connectError: UiError? = null,
)

/** Vote flow state. Logic lives behind [TradeActions] (stream W). */
class VoteViewModel(
    verdict: VerdictResponse,
    private val actions: TradeActions,
    initialChoice: Vote? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(VoteUiState(verdict.mint, verdict.token.symbol, verdict.community, initialChoice))
    val state: StateFlow<VoteUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { actions.session.collect { s -> _state.update { it.copy(wallet = s) } } }
    }

    fun choose(vote: Vote) = _state.update { it.copy(choice = vote, stage = VoteStage.Choosing) }

    fun connect(host: ComponentActivity) {
        _state.update { it.copy(connecting = true, connectError = null) }
        viewModelScope.launch {
            val error = try {
                actions.connect(host)
                null
            } catch (e: Throwable) {
                e.toUiError()
            }
            _state.update { it.copy(connecting = false, connectError = error) }
        }
    }

    fun submit(host: ComponentActivity) {
        val s = _state.value
        val vote = s.choice ?: return
        _state.update { it.copy(stage = VoteStage.AwaitingWallet) }
        viewModelScope.launch {
            val stage = try {
                val r = actions.vote(host, s.mint, vote)
                VoteStage.Counted(r.community, r.verified)
            } catch (e: Throwable) {
                VoteStage.Failed(e.toUiError())
            }
            _state.update {
                it.copy(stage = stage, community = (stage as? VoteStage.Counted)?.community ?: it.community)
            }
        }
    }

    fun backToChoosing() = _state.update { it.copy(stage = VoteStage.Choosing) }
}
