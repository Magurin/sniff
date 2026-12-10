package app.sniff.ui.trade

import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.WalletSession
import app.sniff.trade.SellQuote
import app.sniff.trade.SellResult
import app.sniff.trade.TokenBalance
import app.sniff.trade.percentOf
import app.sniff.trade.uiToRaw
import app.sniff.ui.components.Load
import app.sniff.ui.components.UiError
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
import java.math.BigInteger

/** What the sell screen shows about the token. */
data class SellTarget(val mint: String, val symbol: String, val decimals: Int) {
    companion object {
        fun of(v: VerdictResponse) = SellTarget(v.mint, v.token.symbol, v.token.decimals)
    }
}

data class SellUiState(
    val target: SellTarget,
    val wallet: WalletSession? = null,
    /** What the wallet holds; null without a wallet. */
    val holding: Load<TokenBalance>? = null,
    /** Chosen share of the holding in percent, or null when the custom field is active. */
    val percent: Int? = PERCENTS.last(),
    val customText: String = "",
    /** Null while there is nothing to quote. */
    val quote: Load<SellQuote>? = null,
    /**
     * The raw amount [quote] was asked for. A new amount is quoted after a short pause, and until
     * then the quote on screen is still the old amount's: [canSell] holds the button back meanwhile.
     */
    val quotedForRaw: BigInteger? = null,
    val stage: TxStage = TxStage.Editing,
    val connecting: Boolean = false,
    val connectError: UiError? = null,
) {
    /** Token decimals: from the wallet's token account, else from the verdict. */
    val decimals: Int get() = holding?.valueOrNull?.decimals ?: target.decimals

    val held: BigInteger? get() = holding?.valueOrNull?.amountRaw

    private val customRaw: BigInteger? get() = uiToRaw(customText, decimals)

    /** Raw units to sell, or null when there is no valid amount within the holding. */
    val amountRaw: BigInteger? get() {
        val h = held?.takeIf { it.signum() > 0 } ?: return null
        val raw = percent?.let { percentOf(h, it) } ?: customRaw ?: return null
        return raw.takeIf { it.signum() > 0 && it <= h }
    }

    /** The custom amount is more than the wallet holds. */
    val exceedsHolding: Boolean get() {
        val h = held ?: return false
        return percent == null && customRaw?.let { it > h } == true
    }

    /** A wallet, an amount within the holding, and a quote that is for exactly that amount. */
    val canSell: Boolean
        get() = wallet != null && amountRaw != null && stage == TxStage.Editing && quote is Load.Ready && quotedForRaw == amountRaw

    companion object {
        val PERCENTS = listOf(25, 50, 100)
    }
}

/** Sell flow: holding → amount → quote with pre-sign check → wallet → execute. */
@OptIn(FlowPreview::class)
class SellViewModel(target: SellTarget, private val actions: TradeActions) : ViewModel() {
    private val _state = MutableStateFlow(SellUiState(target))
    val state: StateFlow<SellUiState> = _state.asStateFlow()
    private var quoteJob: Job? = null
    private var holdingJob: Job? = null

    init {
        viewModelScope.launch {
            actions.session.collect { s ->
                val changed = s?.address != _state.value.wallet?.address
                _state.update { it.copy(wallet = s) }
                if (changed || _state.value.holding == null) loadHolding()
            }
        }
        viewModelScope.launch {
            combine(_state.map { it.amountRaw }.distinctUntilChanged(), actions.session.map { it?.address }.distinctUntilChanged()) { a, w -> a to w }
                .debounce(350)
                .collect { (amount, address) -> requote(amount, address) }
        }
    }

    fun loadHolding() {
        holdingJob?.cancel()
        if (_state.value.wallet == null) {
            _state.update { it.copy(holding = null) }
            return
        }
        _state.update { it.copy(holding = Load.Loading) }
        holdingJob = viewModelScope.launch {
            val result = try {
                Load.Ready(actions.holding(_state.value.target.mint))
            } catch (e: Throwable) {
                Load.Failed(e.toTradeUiError())
            }
            _state.update { it.copy(holding = result) }
        }
    }

    private fun requote(amount: BigInteger?, address: String?) {
        quoteJob?.cancel()
        if (amount == null || address == null) {
            _state.update { it.copy(quote = null, quotedForRaw = null) }
            return
        }
        _state.update { it.copy(quote = Load.Loading, quotedForRaw = null) }
        quoteJob = viewModelScope.launch {
            val result = try {
                Load.Ready(actions.quoteSell(_state.value.target.mint, amount))
            } catch (e: Throwable) {
                Load.Failed(e.toTradeUiError())
            }
            _state.update { it.copy(quote = result, quotedForRaw = amount) }
        }
    }

    fun selectPercent(percent: Int) = _state.update { it.copy(percent = percent, stage = TxStage.Editing) }

    fun editCustom(text: String) = _state.update {
        it.copy(percent = null, customText = text.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(24), stage = TxStage.Editing)
    }

    fun retryQuote() = requote(_state.value.amountRaw, _state.value.wallet?.address)

    fun connect(host: ComponentActivity) {
        _state.update { it.copy(connecting = true, connectError = null) }
        viewModelScope.launch {
            val error = try {
                actions.connect(host)
                null
            } catch (e: Throwable) {
                e.toTradeUiError()
            }
            _state.update { it.copy(connecting = false, connectError = error) }
        }
    }

    /** Signs and executes once. After the wallet returns nothing is retried automatically. */
    fun sell(host: ComponentActivity) {
        val mint = _state.value.target.mint
        sell { amount, onSigned -> actions.sell(host, mint, amount, onSigned) }
    }

    /**
     * [sell] with the wallet step passed in as [execute] (tests have no Activity). Does nothing
     * unless the button could be tapped right now ([SellUiState.canSell]).
     */
    internal fun sell(execute: suspend (amountRaw: BigInteger, onSigned: () -> Unit) -> SellResult) {
        val s = _state.value
        val amount = s.amountRaw ?: return
        if (!s.canSell) return
        _state.update { it.copy(stage = TxStage.AwaitingWallet) }
        viewModelScope.launch {
            val stage = try {
                // The wallet signed: the button says the swap is on its way, as on the buy panel.
                val onSigned = { _state.update { it.copy(stage = TxStage.Sending) } }
                val r = execute(amount, onSigned)
                TxStage.Sold(r.signature, r.quotedOutSolUi)
            } catch (e: Throwable) {
                TxStage.Failed(e.toTradeUiError())
            }
            _state.update { it.copy(stage = stage) }
        }
    }

    /**
     * Back to the amount after a decline or a failure. The quote that was on screen is spent or
     * old, so it goes, and the holding is read again since a failed or unknown sell may have
     * changed it. While the holding loads there is no amount; once it is back the amount is quoted
     * like any newly chosen one (one request, for what the wallet holds now), and only then does
     * the button come back.
     */
    fun backToEditing() {
        quoteJob?.cancel()
        _state.update { it.copy(stage = TxStage.Editing, quote = null, quotedForRaw = null) }
        loadHolding()
    }
}
