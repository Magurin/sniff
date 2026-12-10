package app.sniff.ui.trade

import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.sniff.core.model.Community
import app.sniff.core.model.Skr
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.Vote
import app.sniff.core.model.WalletSession
import app.sniff.trade.BuyQuote
import app.sniff.trade.BuyResult
import app.sniff.trade.TokenBalance
import app.sniff.trade.TxCheck
import app.sniff.trade.uiToRaw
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
import java.math.BigInteger
import kotlin.coroutines.cancellation.CancellationException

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
    /** [watchNote]: what happened to the watchlist after the buy (e.g. full), or null to say nothing. */
    data class Bought(val signature: String, val outAmountUi: String?, val watchNote: String? = null) : TxStage

    /** A sell went through; [outSolUi] is what the quote promised, in SOL. */
    data class Sold(val signature: String, val outSolUi: String?) : TxStage
    data class Failed(val error: UiError) : TxStage
}

/** What a buy pays with. */
enum class PayAsset { SOL, SKR }

/** The amount a buy spends: lamports of SOL, or raw SKR units. */
sealed interface PayAmount {
    data class Sol(val lamports: Long) : PayAmount
    data class InSkr(val raw: BigInteger) : PayAmount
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
    /**
     * The amount [quote] was asked for. A new amount is quoted after a short pause, and until then
     * the quote on screen is still the old amount's: [canBuy] holds the button back meanwhile.
     */
    val quotedFor: PayAmount? = null,
    val stage: TxStage = TxStage.Editing,
    val connecting: Boolean = false,
    val connectError: UiError? = null,
    /** What the pre-sign check confirmed for the quote on screen. */
    val check: TxCheck? = null,
    val payWith: PayAsset = PayAsset.SOL,
    /** The wallet's SKR, read from Solana; null until known or when it can't be read. */
    val skr: TokenBalance? = null,
    /** Chosen SKR preset in whole SKR, or null when the custom field is active. */
    val skrPreset: Long? = SKR_PRESETS.first(),
    val skrCustomText: String = "",
) {
    val lamports: Long? get() = preset ?: Format.lamportsOf(customText)

    /** Paying with SKR needs some SKR in the wallet, and can't buy SKR itself. */
    val skrAvailable: Boolean get() = skr != null && !skr.isEmpty && target.mint != Skr.MINT

    /** The SOL | SKR switch is offered for every token but SKR itself. */
    val showPayWith: Boolean get() = wallet != null && target.mint != Skr.MINT

    private val skrDecimals: Int get() = skr?.decimals ?: Skr.DECIMALS

    /** Raw SKR units of the chosen preset or custom amount. */
    val skrRaw: BigInteger?
        get() = skrPreset?.let { BigInteger.valueOf(it).multiply(BigInteger.TEN.pow(skrDecimals)) } ?: uiToRaw(skrCustomText, skrDecimals)

    /** More SKR than the wallet holds (the quote would be refused anyway). */
    val skrExceedsBalance: Boolean get() = skr != null && skrRaw?.let { it > skr.amountRaw } == true

    /** "1,500.25 SKR in your wallet". */
    val skrBalanceText: String? get() = skr?.let { "${skrText(java.math.BigDecimal(it.amountRaw, skrDecimals))} SKR in your wallet" }

    /** The amount to quote, or null when there is none. */
    val amount: PayAmount?
        get() = when (payWith) {
            PayAsset.SOL -> lamports?.let { PayAmount.Sol(it) }
            PayAsset.SKR -> skrRaw?.takeIf { skrAvailable }?.let { PayAmount.InSkr(it) }
        }

    /** "0.05 SOL" or "500 SKR" for the buy button. */
    val payText: String
        get() = when (payWith) {
            PayAsset.SOL -> "${lamports?.let(Format::sol) ?: "—"} SOL"
            PayAsset.SKR -> "${skrRaw?.let { skrText(java.math.BigDecimal(it, skrDecimals)) } ?: "—"} SKR"
        }

    /** A wallet, an amount, and a quote that is for exactly that amount. */
    val canBuy: Boolean
        get() = wallet != null && amount != null && stage == TxStage.Editing && quote is Load.Ready && quotedFor == amount

    companion object {
        val PRESETS = listOf(10_000_000L, 50_000_000L, 100_000_000L)

        /** Whole SKR. */
        val SKR_PRESETS = listOf(100L, 500L, 1_000L)

        /** 1000 → "1,000", 1500.25 → "1,500.25": grouped, at most 2 decimals, rounded down. */
        fun skrText(whole: java.math.BigDecimal): String =
            java.text.DecimalFormat("#,##0.##", java.text.DecimalFormatSymbols(java.util.Locale.US))
                .apply { roundingMode = java.math.RoundingMode.DOWN }
                .format(whole)
    }
}

/** Buy flow state. Logic lives behind [TradeActions]. */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class BuyViewModel(
    target: BuyTarget,
    private val actions: TradeActions,
    defaultLamports: Long = BuyUiState.PRESETS.first(),
    /**
     * Called once after a successful buy, e.g. to add the token to the watchlist; returns a line
     * for the success screen (or null). Failures are ignored.
     */
    private val onBought: suspend (BuyTarget) -> String? = { null },
) : ViewModel() {
    private val _state = MutableStateFlow(
        BuyUiState(target = target, preset = defaultLamports.takeIf { it in BuyUiState.PRESETS } ?: BuyUiState.PRESETS.first()),
    )
    val state: StateFlow<BuyUiState> = _state.asStateFlow()
    private var quoteJob: Job? = null

    init {
        viewModelScope.launch { actions.session.collect { s -> _state.update { it.copy(wallet = s) } } }
        viewModelScope.launch {
            actions.session.map { it?.address }.distinctUntilChanged().collect { address -> loadSkr(address) }
        }
        viewModelScope.launch {
            combine(_state.map { it.amount }.distinctUntilChanged(), actions.session.map { it?.address }.distinctUntilChanged()) { a, w -> a to w }
                .debounce(350)
                .collect { (amount, address) -> requote(amount, address) }
        }
    }

    /** SKR held by the connected wallet (Solana RPC). Unreadable counts as none: SOL stays the only option. */
    private suspend fun loadSkr(address: String?) {
        if (address == null || _state.value.target.mint == Skr.MINT) {
            _state.update { it.copy(skr = null, payWith = PayAsset.SOL) }
            return
        }
        val skr = try {
            actions.holding(Skr.MINT)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        _state.update { s ->
            val next = s.copy(skr = skr)
            if (next.skrAvailable) next else next.copy(payWith = PayAsset.SOL)
        }
    }

    private fun requote(amount: PayAmount?, address: String?) {
        quoteJob?.cancel()
        if (amount == null || address == null) {
            _state.update { it.copy(quote = null, quotedFor = null, check = null) }
            return
        }
        _state.update { it.copy(quote = Load.Loading, quotedFor = null, check = null) }
        quoteJob = viewModelScope.launch {
            val (result, check) = try {
                val mint = _state.value.target.mint
                val q: BuyQuote = when (amount) {
                    is PayAmount.Sol -> actions.quote(mint, amount.lamports)
                    is PayAmount.InSkr -> actions.quoteSkr(mint, amount.raw)
                }
                Load.Ready(q.order) to q.check
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Load.Failed(e.toTradeUiError()) to null
            }
            _state.update { it.copy(quote = result, quotedFor = amount, check = check) }
        }
    }

    /** Switches between paying with SOL and SKR; SKR only when the wallet holds some. */
    fun selectPay(asset: PayAsset) = _state.update {
        if (asset == PayAsset.SKR && !it.skrAvailable) it else it.copy(payWith = asset, stage = TxStage.Editing)
    }

    fun selectSkrPreset(whole: Long) = _state.update { it.copy(skrPreset = whole, stage = TxStage.Editing) }

    fun editSkrCustom(text: String) = _state.update {
        it.copy(skrPreset = null, skrCustomText = text.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(14), stage = TxStage.Editing)
    }

    fun selectPreset(lamports: Long) = _state.update { it.copy(preset = lamports, stage = TxStage.Editing) }

    fun editCustom(text: String) = _state.update {
        it.copy(preset = null, customText = text.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(12), stage = TxStage.Editing)
    }

    fun retryQuote() = requote(_state.value.amount, _state.value.wallet?.address)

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
        val mint = _state.value.target.mint
        buy { amount, onSigned ->
            when (amount) {
                is PayAmount.Sol -> actions.buy(host, mint, amount.lamports, onSigned)
                is PayAmount.InSkr -> actions.buySkr(host, mint, amount.raw, onSigned)
            }
        }
    }

    /**
     * [buy] with the wallet step passed in as [execute] (tests have no Activity). Does nothing
     * unless the button could be tapped right now ([BuyUiState.canBuy]): a quote for the amount
     * on screen.
     */
    internal fun buy(execute: suspend (amount: PayAmount, onSigned: () -> Unit) -> BuyResult) {
        val s = _state.value
        val amount = s.amount ?: return
        if (!s.canBuy) return
        _state.update { it.copy(stage = TxStage.AwaitingWallet) }
        viewModelScope.launch {
            val stage = try {
                val onSigned = { _state.update { it.copy(stage = TxStage.Sending) } }
                val r = execute(amount, onSigned)
                val note = try {
                    onBought(s.target)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
                // What the executed order promised: the quote on screen may have expired and been
                // replaced by a fresh one just before signing.
                TxStage.Bought(r.signature, r.quotedOutAmountUi, note)
            } catch (e: Throwable) {
                TxStage.Failed(e.toTradeUiError())
            }
            _state.update { it.copy(stage = stage) }
        }
    }

    /**
     * Back to the amount after a decline or a failure. The quote that was on screen is spent or
     * old (a Jupiter order is single-use), so a fresh one loads before the button comes back.
     */
    fun backToEditing() {
        _state.update { it.copy(stage = TxStage.Editing) }
        retryQuote()
    }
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
    /** The connected wallet holds a Seeker Genesis Token: its vote counts as Seeker-verified. */
    val seekerVerified: Boolean = false,
)

/**
 * Vote flow state. Logic lives behind [TradeActions].
 *
 * @param genesisHolder whether a wallet holds a Seeker Genesis Token (v1.3 Seeker status); false
 *   when unknown, so nothing is promised.
 */
class VoteViewModel(
    verdict: VerdictResponse,
    private val actions: TradeActions,
    initialChoice: Vote? = null,
    private val genesisHolder: suspend (wallet: String) -> Boolean = { false },
) : ViewModel() {
    private val _state = MutableStateFlow(VoteUiState(verdict.mint, verdict.token.symbol, verdict.community, initialChoice))
    val state: StateFlow<VoteUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { actions.session.collect { s -> _state.update { it.copy(wallet = s) } } }
        viewModelScope.launch {
            actions.session.map { it?.address }.distinctUntilChanged().collect { address ->
                _state.update { it.copy(seekerVerified = false) }
                if (address == null) return@collect
                val holder = try {
                    genesisHolder(address)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    false
                }
                if (actions.session.value?.address == address) _state.update { it.copy(seekerVerified = holder) }
            }
        }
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
        // A second tap while the wallet is open must not start a second sign request.
        if (s.stage == VoteStage.AwaitingWallet) return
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
