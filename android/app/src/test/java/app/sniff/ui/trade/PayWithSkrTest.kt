package app.sniff.ui.trade

import androidx.activity.ComponentActivity
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.Skr
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.Vote
import app.sniff.core.model.WalletSession
import app.sniff.data.Fixtures
import app.sniff.trade.BONK
import app.sniff.trade.BuyQuote
import app.sniff.trade.BuyResult
import app.sniff.trade.SellQuote
import app.sniff.trade.SellResult
import app.sniff.trade.TokenBalance
import app.sniff.trade.session
import app.sniff.ui.components.Load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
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

/** "Pay with: SOL | SKR" in the buy panel, and the Seeker-verified line on votes. */
@OptIn(ExperimentalCoroutinesApi::class)
class PayWithSkrTest {
    private val target = BuyTarget(BONK, "BONK", VerdictLevel.NO_RED_FLAGS, "No red flags")
    private fun skr(whole: Long) = TokenBalance(Skr.MINT, BigInteger.valueOf(whole).multiply(BigInteger.TEN.pow(6)), Skr.DECIMALS)

    // ---------------------------------------------------------------- state

    @Test
    fun skrNeedsABalanceAndAnotherToken() {
        val base = BuyUiState(target, wallet = session())
        assertFalse(base.skrAvailable) // balance unknown
        assertFalse(base.copy(skr = TokenBalance(Skr.MINT, BigInteger.ZERO, 6)).skrAvailable)
        assertTrue(base.copy(skr = skr(10)).skrAvailable)
        val skrItself = BuyUiState(target.copy(mint = Skr.MINT, symbol = "SKR"), wallet = session(), skr = skr(10))
        assertFalse(skrItself.skrAvailable)
        assertFalse(skrItself.showPayWith)
        assertTrue(base.showPayWith)
        assertFalse(BuyUiState(target).showPayWith) // no wallet
    }

    @Test
    fun skrAmountsAreRawUnits() {
        val s = BuyUiState(target, wallet = session(), skr = skr(2_000), payWith = PayAsset.SKR)
        assertEquals(BigInteger.valueOf(100_000_000), s.skrRaw) // default preset: 100 SKR
        assertEquals(PayAmount.InSkr(BigInteger.valueOf(1_000_000_000)), s.copy(skrPreset = 1_000).amount)
        assertEquals(BigInteger.valueOf(2_500_000), s.copy(skrPreset = null, skrCustomText = "2.5").skrRaw)
        assertNull(s.copy(skrPreset = null, skrCustomText = "1.0000001").skrRaw) // more decimals than SKR has
        assertEquals("1,000 SKR", s.copy(skrPreset = 1_000).payText)
        assertEquals("2,000 SKR in your wallet", s.skrBalanceText)
        assertTrue(s.copy(skrPreset = null, skrCustomText = "2000.5").skrExceedsBalance)
        assertFalse(s.copy(skrPreset = 1_000).skrExceedsBalance)
        // Paying with SOL keeps the SOL amount.
        assertEquals(PayAmount.Sol(10_000_000L), s.copy(payWith = PayAsset.SOL).amount)
        // SKR chosen but no longer held: nothing to quote.
        assertNull(s.copy(skr = null).amount)
    }

    // ---------------------------------------------------------------- view model

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setMain() = Dispatchers.setMain(dispatcher)

    @After
    fun resetMain() = Dispatchers.resetMain()

    private class FakeActions(var skrHeld: TokenBalance?) : TradeActions {
        override val session: StateFlow<WalletSession?> = MutableStateFlow(session())
        val solQuotes = mutableListOf<Long>()
        val skrQuotes = mutableListOf<BigInteger>()
        val skrBuys = mutableListOf<BigInteger>()

        private fun quoteOf(mint: String, lamports: Long, skrRaw: BigInteger?) = BuyQuote(
            mint, lamports,
            SwapOrderResponse("r", "", "0", if (skrRaw == null) lamports.toString() else "0", "1", "1", feeBps = 0, router = "metis"),
            balanceLamports = null, quotedAtMs = 0, skrRaw = skrRaw,
        )

        override suspend fun connect(host: ComponentActivity): WalletSession = error("unused")
        override suspend fun quote(mint: String, lamports: Long): BuyQuote = quoteOf(mint, lamports, null).also { solQuotes += lamports }
        override suspend fun buy(host: ComponentActivity, mint: String, lamports: Long, onSigned: () -> Unit): BuyResult = error("unused")
        override suspend fun quoteSkr(mint: String, skrRaw: BigInteger): BuyQuote = quoteOf(mint, 0, skrRaw).also { skrQuotes += skrRaw }
        override suspend fun buySkr(host: ComponentActivity, mint: String, skrRaw: BigInteger, onSigned: () -> Unit): BuyResult {
            skrBuys += skrRaw
            onSigned()
            return BuyResult(mint, "sig", "1", null)
        }
        override suspend fun holding(mint: String): TokenBalance {
            assertEquals(Skr.MINT, mint)
            return skrHeld ?: throw IOException("rpc down")
        }
        override suspend fun quoteSell(mint: String, amountRaw: BigInteger): SellQuote = error("unused")
        override suspend fun sell(host: ComponentActivity, mint: String, amountRaw: BigInteger, onSigned: () -> Unit): SellResult = error("unused")
        override suspend fun vote(host: ComponentActivity, mint: String, vote: Vote): FlagResponse = error("unused")
    }

    @Test
    fun payingWithSkrQuotesInSkr() = runTest(dispatcher) {
        val actions = FakeActions(skr(1_500))
        val vm = BuyViewModel(target, actions)
        advanceUntilIdle()
        assertTrue(vm.state.value.skrAvailable)
        assertEquals(listOf(10_000_000L), actions.solQuotes)

        vm.selectPay(PayAsset.SKR)
        advanceUntilIdle()
        assertEquals(listOf(BigInteger.valueOf(100_000_000)), actions.skrQuotes)
        assertTrue(vm.state.value.quote is Load.Ready)

        vm.selectSkrPreset(500)
        advanceUntilIdle()
        assertEquals(BigInteger.valueOf(500_000_000), actions.skrQuotes.last())
        assertTrue(vm.state.value.canBuy)
        assertEquals(listOf(10_000_000L), actions.solQuotes) // no SOL quote while paying with SKR
    }

    @Test
    fun noSkrKeepsSol() = runTest(dispatcher) {
        val actions = FakeActions(null) // RPC can't read SKR
        val vm = BuyViewModel(target, actions)
        advanceUntilIdle()
        vm.selectPay(PayAsset.SKR)
        advanceUntilIdle()
        assertEquals(PayAsset.SOL, vm.state.value.payWith)
        assertTrue(actions.skrQuotes.isEmpty())

        val empty = FakeActions(TokenBalance(Skr.MINT, BigInteger.ZERO, 6))
        val vm2 = BuyViewModel(target, empty)
        advanceUntilIdle()
        vm2.selectPay(PayAsset.SKR)
        assertEquals(PayAsset.SOL, vm2.state.value.payWith)
    }

    @Test
    fun genesisHolderSeesSeekerVerifiedVote() = runTest(dispatcher) {
        val actions = FakeActions(null)
        val holder = VoteViewModel(Fixtures.danger, actions, genesisHolder = { true })
        val other = VoteViewModel(Fixtures.danger, actions, genesisHolder = { false })
        val failing = VoteViewModel(Fixtures.danger, actions, genesisHolder = { throw IOException("offline") })
        val unknown = VoteViewModel(Fixtures.danger, actions)
        advanceUntilIdle()
        assertTrue(holder.state.value.seekerVerified)
        assertFalse(other.state.value.seekerVerified)
        assertFalse(failing.state.value.seekerVerified)
        assertFalse(unknown.state.value.seekerVerified)
    }
}
