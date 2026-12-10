package app.sniff.ui.trade

import androidx.activity.ComponentActivity
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.Skr
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.Vote
import app.sniff.core.model.WalletErrorKind
import app.sniff.core.model.WalletException
import app.sniff.core.model.WalletSession
import app.sniff.trade.BONK
import app.sniff.trade.BuyQuote
import app.sniff.trade.BuyResult
import app.sniff.trade.SellQuote
import app.sniff.trade.SellResult
import app.sniff.trade.SwapSide
import app.sniff.trade.TokenBalance
import app.sniff.trade.TxCheck
import app.sniff.trade.session as connectedSession
import app.sniff.ui.components.Load
import app.sniff.ui.components.UiError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.math.BigInteger

/**
 * Quotes on demand and records what was asked. The wallet step never runs here: the view models
 * take it as a lambda (`buy { }`, `sell { }`), so no Activity is needed.
 */
internal class ConfirmActions(wallet: WalletSession? = connectedSession()) : TradeActions {
    override val session: StateFlow<WalletSession?> = MutableStateFlow(wallet)
    val buyQuotes = mutableListOf<Long>()
    val sellQuotes = mutableListOf<BigInteger>()

    /** What the quote on screen promises, in whole tokens. */
    var outUi = "100"

    /** When set, every quote waits for it: the quote stays "loading". */
    var quoteGate: CompletableDeferred<Unit>? = null

    /** What the wallet holds of the token being sold. */
    var held = TokenBalance(BONK, BigInteger.valueOf(1_000_000), 5)

    /** When true the holding cannot be read. */
    var holdingFails = false

    private fun order(inLamports: String, out: String) =
        SwapOrderResponse("r", "", "0", inLamports, "1", out, feeBps = 0, router = "metis")

    override suspend fun connect(host: ComponentActivity): WalletSession = error("needs an Activity")

    override suspend fun quote(mint: String, lamports: Long): BuyQuote {
        buyQuotes += lamports
        quoteGate?.await()
        return BuyQuote(mint, lamports, order(lamports.toString(), outUi), balanceLamports = null, quotedAtMs = 0)
    }

    override suspend fun buy(host: ComponentActivity, mint: String, lamports: Long, onSigned: () -> Unit): BuyResult =
        error("needs an Activity")

    override suspend fun holding(mint: String): TokenBalance =
        if (mint == Skr.MINT || holdingFails) throw IOException("no balance here") else held

    override suspend fun quoteSell(mint: String, amountRaw: BigInteger): SellQuote {
        sellQuotes += amountRaw
        quoteGate?.await()
        return SellQuote(mint, amountRaw, order("0", "0.5"), quotedAtMs = 0, check = TxCheck(SwapSide.SELL, true, 0, 1))
    }

    override suspend fun sell(host: ComponentActivity, mint: String, amountRaw: BigInteger, onSigned: () -> Unit): SellResult =
        error("needs an Activity")

    override suspend fun vote(host: ComponentActivity, mint: String, vote: Vote): FlagResponse = error("unused")
}

/** The Buy button only ever acts on a quote for the amount it shows. */
@OptIn(ExperimentalCoroutinesApi::class)
class BuyViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setMain() = Dispatchers.setMain(dispatcher)

    @After
    fun resetMain() = Dispatchers.resetMain()

    private val target = BuyTarget(BONK, "BONK", VerdictLevel.NO_RED_FLAGS, "No red flags")
    private val small = PayAmount.Sol(10_000_000L)
    private val large = PayAmount.Sol(50_000_000L)

    @Test
    fun aNewAmountHoldsTheButtonUntilItsOwnQuoteArrives() = runTest(dispatcher) {
        val actions = ConfirmActions()
        val vm = BuyViewModel(target, actions)
        advanceUntilIdle()
        assertTrue(vm.state.value.canBuy)
        assertEquals(small, vm.state.value.quotedFor)

        vm.selectPreset(large.lamports)
        runCurrent()
        val changed = vm.state.value
        assertEquals("the button already shows the new amount", large, changed.amount)
        assertTrue("over the old amount's quote", changed.quote is Load.Ready)
        assertEquals(small, changed.quotedFor)
        assertFalse(changed.canBuy)

        advanceTimeBy(349)
        runCurrent()
        assertFalse("still inside the 350 ms pause", vm.state.value.canBuy)
        assertEquals(listOf(small.lamports), actions.buyQuotes)

        advanceUntilIdle()
        assertEquals(listOf(small.lamports, large.lamports), actions.buyQuotes)
        assertEquals(large, vm.state.value.quotedFor)
        assertTrue(vm.state.value.canBuy)
    }

    @Test
    fun afterADeclineAFreshQuoteLoadsBeforeTheButtonComesBack() = runTest(dispatcher) {
        val actions = ConfirmActions()
        val vm = BuyViewModel(target, actions)
        advanceUntilIdle()

        vm.buy { _, _ -> throw WalletException(WalletErrorKind.DECLINED, "Declined in wallet") }
        advanceUntilIdle()
        val failed = vm.state.value.stage as TxStage.Failed
        assertEquals(UiError.Kind.DECLINED, failed.error.kind)

        val gate = CompletableDeferred<Unit>()
        actions.quoteGate = gate
        vm.backToEditing()
        assertEquals(TxStage.Editing, vm.state.value.stage)
        assertFalse("the old quote is not offered again", vm.state.value.canBuy)
        advanceUntilIdle()
        assertEquals(Load.Loading, vm.state.value.quote)
        assertNull(vm.state.value.quotedFor)
        assertFalse(vm.state.value.canBuy)
        assertEquals("one new quote for the same amount", listOf(small.lamports, small.lamports), actions.buyQuotes)

        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.state.value.quote is Load.Ready)
        assertTrue(vm.state.value.canBuy)
    }

    @Test
    fun theSuccessScreenShowsWhatTheExecutedOrderPromised() = runTest(dispatcher) {
        val actions = ConfirmActions().apply { outUi = "100" }
        var watched: BuyTarget? = null
        val vm = BuyViewModel(target, actions, onBought = { watched = it; "Added to your watchlist" })
        advanceUntilIdle()
        assertEquals("100", (vm.state.value.quote as Load.Ready).value.outAmountUi)

        val landed = CompletableDeferred<Unit>()
        var paid: PayAmount? = null
        vm.buy { amount, onSigned ->
            paid = amount
            onSigned()
            landed.await()
            // The quote on screen had expired: the order that was signed promised less.
            BuyResult(BONK, "sig", quotedOutAmountUi = "80", outAmountRaw = null)
        }
        assertEquals(TxStage.AwaitingWallet, vm.state.value.stage)
        advanceUntilIdle()
        assertEquals(small, paid)
        assertEquals("the wallet signed", TxStage.Sending, vm.state.value.stage)

        landed.complete(Unit)
        advanceUntilIdle()
        assertEquals(TxStage.Bought("sig", "80", "Added to your watchlist"), vm.state.value.stage)
        assertEquals(target, watched)
    }

    @Test
    fun buyDoesNothingUnlessTheButtonCouldBeTapped() = runTest(dispatcher) {
        val actions = ConfirmActions()
        var runs = 0
        val vm = BuyViewModel(target, actions)
        runCurrent()
        assertNull("no quote yet", vm.state.value.quote)
        vm.buy { _, _ -> runs++; error("must not run") }
        advanceUntilIdle()
        assertEquals(TxStage.Editing, vm.state.value.stage)

        // Inside the pause after a new amount.
        vm.selectPreset(large.lamports)
        runCurrent()
        vm.buy { _, _ -> runs++; error("must not run") }
        runCurrent()
        assertEquals(TxStage.Editing, vm.state.value.stage)
        advanceUntilIdle()

        // While the quote is loading.
        actions.quoteGate = CompletableDeferred()
        vm.retryQuote()
        vm.buy { _, _ -> runs++; error("must not run") }
        advanceUntilIdle()
        assertEquals(0, runs)
        actions.quoteGate?.complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.state.value.canBuy)

        // A second tap while the wallet is open.
        val wallet = CompletableDeferred<Unit>()
        vm.buy { _, _ -> runs++; wallet.await(); BuyResult(BONK, "sig", "100", null) }
        vm.buy { _, _ -> runs++; error("must not run") }
        advanceUntilIdle()
        assertEquals(1, runs)
        wallet.complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.state.value.stage is TxStage.Bought)
    }

    @Test
    fun noWalletNoBuy() = runTest(dispatcher) {
        val actions = ConfirmActions(wallet = null)
        var runs = 0
        val vm = BuyViewModel(target, actions)
        advanceUntilIdle()
        assertFalse(vm.state.value.canBuy)
        vm.buy { _, _ -> runs++; error("must not run") }
        advanceUntilIdle()
        assertEquals(0, runs)
        assertTrue(actions.buyQuotes.isEmpty())
    }
}
