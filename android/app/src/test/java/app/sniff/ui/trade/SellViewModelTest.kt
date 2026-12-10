package app.sniff.ui.trade

import app.sniff.core.model.WalletErrorKind
import app.sniff.core.model.WalletException
import app.sniff.trade.BONK
import app.sniff.trade.SellResult
import app.sniff.ui.components.Load
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.math.BigInteger

/** The Sell button: a quote for the amount it shows, and a stage that follows the wallet. */
@OptIn(ExperimentalCoroutinesApi::class)
class SellViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setMain() = Dispatchers.setMain(dispatcher)

    @After
    fun resetMain() = Dispatchers.resetMain()

    private val target = SellTarget(BONK, "BONK", decimals = 5)
    private val all = BigInteger.valueOf(1_000_000)
    private val half = BigInteger.valueOf(500_000)

    @Test
    fun theStageSaysSendingOnceTheWalletSigned() = runTest(dispatcher) {
        val actions = ConfirmActions()
        val vm = SellViewModel(target, actions)
        advanceUntilIdle()
        assertTrue(vm.state.value.canSell)

        val landed = CompletableDeferred<Unit>()
        val signed = CompletableDeferred<Unit>()
        var sold: BigInteger? = null
        vm.sell { amount, onSigned ->
            sold = amount
            signed.await()
            onSigned()
            landed.await()
            SellResult(BONK, "sig", quotedOutSolUi = "0.5", outLamportsRaw = null)
        }
        assertEquals(TxStage.AwaitingWallet, vm.state.value.stage)
        advanceUntilIdle()
        assertEquals("the wallet is still open", TxStage.AwaitingWallet, vm.state.value.stage)
        assertEquals(all, sold)

        signed.complete(Unit)
        advanceUntilIdle()
        assertEquals(TxStage.Sending, vm.state.value.stage)
        assertFalse(vm.state.value.canSell)

        landed.complete(Unit)
        advanceUntilIdle()
        assertEquals(TxStage.Sold("sig", "0.5"), vm.state.value.stage)
    }

    @Test
    fun aNewAmountHoldsTheButtonUntilItsOwnQuoteArrives() = runTest(dispatcher) {
        val actions = ConfirmActions()
        val vm = SellViewModel(target, actions)
        advanceUntilIdle()
        assertEquals(all, vm.state.value.quotedForRaw)

        vm.selectPercent(50)
        runCurrent()
        assertEquals(half, vm.state.value.amountRaw)
        assertTrue("the old amount's quote is still on screen", vm.state.value.quote is Load.Ready)
        assertFalse(vm.state.value.canSell)
        var runs = 0
        vm.sell { _, _ -> runs++; error("must not run") }
        runCurrent()
        assertEquals(0, runs)
        assertEquals(TxStage.Editing, vm.state.value.stage)

        advanceUntilIdle()
        assertEquals(listOf(all, half), actions.sellQuotes)
        assertEquals(half, vm.state.value.quotedForRaw)
        assertTrue(vm.state.value.canSell)
    }

    @Test
    fun afterADeclineAFreshQuoteLoadsBeforeTheButtonComesBack() = runTest(dispatcher) {
        val actions = ConfirmActions()
        val vm = SellViewModel(target, actions)
        advanceUntilIdle()

        vm.sell { _, _ -> throw WalletException(WalletErrorKind.DECLINED, "Declined in wallet") }
        advanceUntilIdle()
        assertTrue(vm.state.value.stage is TxStage.Failed)

        val gate = CompletableDeferred<Unit>()
        actions.quoteGate = gate
        val before = actions.sellQuotes.size
        vm.backToEditing()
        assertEquals(TxStage.Editing, vm.state.value.stage)
        assertFalse("the old quote is not offered again", vm.state.value.canSell)
        advanceUntilIdle()
        assertFalse("still loading", vm.state.value.canSell)
        assertTrue("a new quote was asked for", actions.sellQuotes.size > before)
        assertTrue(actions.sellQuotes.drop(before).all { it == all })

        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.state.value.quote is Load.Ready)
        assertEquals(all, vm.state.value.quotedForRaw)
        assertTrue(vm.state.value.canSell)
    }

    @Test
    fun aHoldingThatChangedIsQuotedAgain() = runTest(dispatcher) {
        val actions = ConfirmActions()
        val vm = SellViewModel(target, actions)
        advanceUntilIdle()
        vm.sell { _, _ -> throw WalletException(WalletErrorKind.SESSION_CLOSED, "Wallet closed") }
        advanceUntilIdle()

        // The sell landed after all: the wallet now holds half.
        actions.held = actions.held.copy(amountRaw = half)
        vm.backToEditing()
        advanceUntilIdle()
        assertEquals(half, vm.state.value.amountRaw)
        assertEquals("never the old amount's quote", half, vm.state.value.quotedForRaw)
        assertEquals(half, actions.sellQuotes.last())
        assertTrue(vm.state.value.canSell)
    }
}
