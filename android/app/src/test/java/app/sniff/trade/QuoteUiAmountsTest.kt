package app.sniff.trade

import app.sniff.core.model.SwapOrderResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.util.Base64

/**
 * The backend sends `outAmountUi`/`minOutAmountUi` as null when it does not know the output
 * mint's decimals. The app then computes them from the raw amounts and the decimals it read on
 * Solana, holds any UI amount it was sent to those decimals, and never shows raw units.
 */
class QuoteUiAmountsTest {
    private val api = FakeApi()
    private val unsigned = TestTx.build()
    private val order = SwapOrderResponse(
        requestId = "req-1",
        transaction = Base64.getEncoder().encodeToString(unsigned),
        lastValidBlockHeight = "1000",
        inLamports = "10000000",
        outAmount = "123456789",
        outAmountUi = null,
        feeBps = 50,
        router = "iris",
        inputMint = PreSignCheck.WSOL_MINT,
        outputMint = BONK,
        inAmount = "10000000",
        minOutAmount = "122222222",
        minOutAmountUi = null,
        slippageBps = 100,
    )

    /** An SPL mint account with [decimals]. */
    private fun mintAccount(decimals: Int) = AccountState(1_461_600, Programs.TOKEN, ByteArray(82).also { it[44] = decimals.toByte() })

    /** The RPC reads the BONK mint (5 decimals) but cannot simulate. */
    private fun chainWithMint(decimals: Int = 5) = FakeChain(heads = { addresses -> addresses.map { if (it == BONK) mintAccount(decimals) else null } })

    private fun service(chain: ChainReader) =
        TradeService(api, FakeWallet(session()), { 1_000_000_000L }, chain = chain) { 1_000L }

    @Test
    fun fillsMissingUiAmountsFromTheDecimalsReadOnSolana() = runTest {
        api.orderResult = { order }
        val quote = service(chainWithMint()).quoteBuy(BONK, 10_000_000L)
        assertEquals(5, quote.check!!.outDecimals)
        assertEquals("1234.56789", quote.outAmountUi)
        assertEquals("1222.22222", quote.minOutAmountUi)
        assertEquals("1234.56789", quote.order.outAmountUi)
    }

    @Test
    fun withoutDecimalsNoAmountIsShownRatherThanRawUnits() = runTest {
        api.orderResult = { order }
        val quote = service(FakeChain()).quoteBuy(BONK, 10_000_000L)
        assertNull(quote.check!!.outDecimals)
        assertNull(quote.outAmountUi)
        assertNull(quote.minOutAmountUi)
        assertNull(worstCaseOutUi(quote.order))
    }

    @Test
    fun rawUnitsSentAsTheUiAmountAreRefused() = runTest {
        // An older backend sent the raw amount as `outAmountUi` when it did not know the decimals.
        api.orderResult = { order.copy(outAmountUi = "123456789") }
        val e = assertThrowsTrade { service(chainWithMint()).quoteBuy(BONK, 10_000_000L) }
        assertEquals(PreSignCheck.TITLE, e.title)
        assertTrue(e.message!!.contains("don't add up"))
    }

    @Test
    fun matchingUiAmountsAreKept() = runTest {
        api.orderResult = { order.copy(outAmountUi = "1234.56789", minOutAmountUi = "1222.22222") }
        val quote = service(chainWithMint()).quoteBuy(BONK, 10_000_000L)
        assertEquals("1234.56789", quote.outAmountUi)
        assertEquals("1222.22222", quote.minOutAmountUi)
    }

    @Test
    fun sellComputesSolFromLamports() = runTest {
        val sellTx = TestTx.build(accounts = listOf(TestTx.BONK_KEY, TestTx.WSOL_KEY))
        api.sellResult = {
            order.copy(
                transaction = Base64.getEncoder().encodeToString(sellTx),
                inLamports = "0",
                outAmount = "52000000",
                minOutAmount = "51480000",
                inputMint = BONK,
                outputMint = PreSignCheck.WSOL_MINT,
                inAmount = "500000",
            )
        }
        val tokens = TokenBalanceSource { _, mint -> TokenBalance(mint, BigInteger.valueOf(1_000_000), 5) }
        val q = TradeService(api, FakeWallet(session()), { 0L }, tokens, chain = FakeChain()) { 1_000L }
            .quoteSell(BONK, BigInteger.valueOf(500_000))
        assertEquals(SOL_DECIMALS, q.check.outDecimals)
        assertEquals("0.052", q.outSolUi)
        assertEquals("0.05148", q.minOutSolUi)

        // Lamports sent as SOL: refused.
        api.sellResult = { order.copy(transaction = Base64.getEncoder().encodeToString(sellTx), inLamports = "0", outAmount = "52000000", outAmountUi = "52000000", inputMint = BONK, outputMint = PreSignCheck.WSOL_MINT, inAmount = "500000") }
        assertThrowsTrade {
            TradeService(api, FakeWallet(session()), { 0L }, tokens, chain = FakeChain()) { 1_000L }.quoteSell(BONK, BigInteger.valueOf(500_000))
        }
    }

    @Test
    fun withUiAmountsOnlyFillsGaps() {
        val filled = order.withUiAmounts(5)
        assertEquals("1234.56789", filled.outAmountUi)
        assertEquals("1222.22222", filled.minOutAmountUi)
        assertSame(order, order.withUiAmounts(null))
        val sent = order.copy(outAmountUi = "1234.56789", minOutAmountUi = "1222.22222")
        assertSame(sent, sent.withUiAmounts(5))
        assertEquals("0", order.copy(outAmount = "0").withUiAmounts(6).outAmountUi)
        // A malformed raw amount stays unknown.
        assertNull(order.copy(outAmount = "n/a").withUiAmounts(6).outAmountUi)
    }
}
