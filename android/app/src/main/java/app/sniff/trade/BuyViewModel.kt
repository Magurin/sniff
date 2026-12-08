package app.sniff.trade

import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.sniff.AppContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface BuyState {
    /** Pick an amount: [PRESET_LAMPORTS] or a custom one (see [solToLamports]). */
    data object Idle : BuyState

    data class Quoting(val lamports: Long) : BuyState

    /**
     * Show "You get ≈ [BuyQuote.outAmountUi] <symbol>", [BuyQuote.priceImpactText], [BuyQuote.feeText]
     * and a Confirm button. [refreshed] = the old quote expired and this is a new one: say so.
     */
    data class Quoted(val quote: BuyQuote, val refreshed: Boolean = false) : BuyState

    /** Information, not an error: show [message] calmly with a smaller-amount option. */
    data class InsufficientSol(val lamports: Long, val message: String) : BuyState

    /** The wallet is open. */
    data class Signing(val quote: BuyQuote) : BuyState

    /** Signed; Jupiter is executing. */
    data class Executing(val quote: BuyQuote) : BuyState

    /** Show the signature and a "View on Solscan" link ([BuyResult.explorerUrl]). */
    data class Done(val result: BuyResult) : BuyState

    /**
     * [retryable] false (OUTCOME_UNKNOWN) means the swap may have landed: no "Try again", only "Close".
     * CANT_SIGN_SWAPS / NOT_CONNECTED: show [message] in place of the buy button.
     */
    data class Failed(val kind: TradeErrorKind, val message: String, val retryable: Boolean) : BuyState
}

/** Buy sheet logic: amount → quote → confirm in wallet → result. One instance per sheet. */
class BuyViewModel(
    private val trade: TradeService,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _state = MutableStateFlow<BuyState>(BuyState.Idle)
    val state: StateFlow<BuyState> = _state.asStateFlow()

    fun quote(mint: String, lamports: Long) {
        if (_state.value.isBusy()) return
        _state.value = BuyState.Quoting(lamports)
        viewModelScope.launch { _state.value = fetchQuote(mint, lamports, refreshed = false) }
    }

    /** Signs and executes the current quote; re-quotes first if it is older than [BuyQuote.QUOTE_TTL_MS]. */
    fun confirm(host: ComponentActivity) {
        val quoted = _state.value as? BuyState.Quoted ?: return
        val quote = quoted.quote
        if (quote.isStale(clock())) {
            _state.value = BuyState.Quoting(quote.lamports)
            viewModelScope.launch { _state.value = fetchQuote(quote.mint, quote.lamports, refreshed = true) }
            return
        }
        _state.value = BuyState.Signing(quote)
        viewModelScope.launch {
            _state.value = try {
                BuyState.Done(trade.executeBuy(host, quote) { _state.value = BuyState.Executing(quote) })
            } catch (e: TradeException) {
                e.toState(quote.lamports)
            }
        }
    }

    /** Back to amount selection (after Failed / InsufficientSol / Done, or to cancel a quote). */
    fun reset() {
        if (!_state.value.isBusy()) _state.value = BuyState.Idle
    }

    private suspend fun fetchQuote(mint: String, lamports: Long, refreshed: Boolean): BuyState = try {
        BuyState.Quoted(trade.quoteBuy(mint, lamports), refreshed)
    } catch (e: TradeException) {
        e.toState(lamports)
    }

    private fun TradeException.toState(lamports: Long): BuyState = when (kind) {
        TradeErrorKind.INSUFFICIENT_SOL -> BuyState.InsufficientSol(lamports, message.orEmpty())
        else -> BuyState.Failed(kind, message.orEmpty(), retryable = kind != TradeErrorKind.OUTCOME_UNKNOWN)
    }

    private fun BuyState.isBusy() =
        this is BuyState.Quoting || this is BuyState.Signing || this is BuyState.Executing

    companion object {
        /** 0.01 / 0.05 / 0.1 SOL. */
        val PRESET_LAMPORTS: List<Long> = listOf(10_000_000L, 50_000_000L, 100_000_000L)

        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { BuyViewModel(container.trade) }
        }
    }
}

/** "0.05" → 50_000_000; null for anything that is not a positive amount with ≤ 9 decimals. */
fun solToLamports(text: String): Long? {
    val value = text.trim().replace(',', '.').toBigDecimalOrNull() ?: return null
    if (value.signum() <= 0 || value.scale() > 9) return null
    return try {
        value.movePointRight(9).longValueExact()
    } catch (_: ArithmeticException) {
        null
    }
}
