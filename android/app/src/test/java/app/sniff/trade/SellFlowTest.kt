package app.sniff.trade

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.SwapExecuteResponse
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.WalletErrorKind
import app.sniff.core.model.WalletException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.math.BigInteger
import java.util.Base64

class SellFlowTest {
    private val api = FakeApi()
    private val unsigned = TestTx.build(accounts = listOf(TestTx.BONK_KEY, TestTx.WSOL_KEY))
    private val order = SwapOrderResponse(
        requestId = "sell-1",
        transaction = Base64.getEncoder().encodeToString(unsigned),
        lastValidBlockHeight = "1000",
        inLamports = "0",
        outAmount = "52000000",
        outAmountUi = "0.052",
        priceImpactPct = "1.5",
        feeBps = 10,
        router = "iris",
        inputMint = BONK,
        outputMint = PreSignCheck.WSOL_MINT,
        inAmount = "500000",
        minOutAmountUi = "0.0515",
        slippageBps = 100,
    )
    private val amount = BigInteger.valueOf(500_000)

    private fun service(tokens: TokenBalanceSource = TokenBalanceSource { _, mint -> TokenBalance(mint, BigInteger.valueOf(1_000_000), 5) }) =
        TradeService(api, FakeWallet(session()), { 0L }, tokens, chain = FakeChain()) { 1_000L }

    @Test
    fun holdingComesFromRpc() = runTest {
        val h = service().holding(BONK)
        assertEquals(BigInteger.valueOf(1_000_000), h.amountRaw)
        assertEquals("10", h.amountUi)
    }

    @Test
    fun unreadableHoldingIsAReadableError() = runTest {
        val e = assertThrowsTrade { service(tokens = { _, _ -> throw IOException("429") }).holding(BONK) }
        assertEquals(TradeErrorKind.FAILED, e.kind)
        assertTrue(e.message!!.contains("token balance"))
    }

    @Test
    fun quoteShowsSolOutAndWorstCase() = runTest {
        api.sellResult = { order }
        val q = service().quoteSell(BONK, amount)
        assertEquals(listOf(Triple(BONK, "500000", WALLET)), api.sellCalls)
        assertEquals("0.052", q.outSolUi)
        assertEquals("0.0515", q.minOutSolUi)
        assertEquals("1.5%", q.priceImpactText)
        assertEquals("Basic checks passed; simulation unavailable", q.check.summary("BONK"))
    }

    @Test
    fun sellOrderForAnotherAmountIsRefused() = runTest {
        api.sellResult = { order.copy(inAmount = "999999") }
        val e = assertThrowsTrade { service().quoteSell(BONK, amount) }
        assertEquals(PreSignCheck.TITLE, e.title)
    }

    @Test
    fun signsUnchangedAndExecutes() = runTest {
        api.sellResult = { order }
        api.executeResult = { SwapExecuteResponse("Success", "7sig", "51900000") }
        val s = service()
        var handed: ByteArray? = null
        val r = s.executeSellWith(s.quoteSell(BONK, amount)) { tx -> handed = tx; TestTx.sign(tx) }
        assertArrayEquals(unsigned, handed)
        assertEquals("sell-1", api.executeCalls.single().requestId)
        assertEquals("7sig", r.signature)
        assertEquals("https://solscan.io/tx/7sig", r.explorerUrl)
        assertEquals("0.052", r.quotedOutSolUi)
    }

    @Test
    fun insufficientBalanceUsesTheBackendsWords() = runTest {
        api.sellResult = { throw SniffApiException(ApiErrorCode.INSUFFICIENT_SOL, "Not enough BONK in the wallet", 409) }
        val e = assertThrowsTrade { service().quoteSell(BONK, amount) }
        assertEquals(TradeErrorKind.INSUFFICIENT_SOL, e.kind)
        assertEquals("Can't sell this amount", e.title)
        assertEquals("Not enough BONK in the wallet. Nothing was sent.", e.message)
    }

    @Test
    fun declinedSendsNothing() = runTest {
        api.sellResult = { order }
        val s = service()
        val e = assertThrowsTrade {
            s.executeSellWith(s.quoteSell(BONK, amount)) { throw WalletException(WalletErrorKind.DECLINED, "declined") }
        }
        assertEquals(TradeErrorKind.DECLINED, e.kind)
        assertTrue(api.executeCalls.isEmpty())
    }

    @Test
    fun lostExecuteResponseIsOutcomeUnknownAndNotRetried() = runTest {
        api.sellResult = { order }
        api.executeResult = { throw SniffApiException(ApiErrorCode.NETWORK, "timeout") }
        val s = service()
        val e = assertThrowsTrade { s.executeSellWith(s.quoteSell(BONK, amount)) { TestTx.sign(it) } }
        assertEquals(TradeErrorKind.OUTCOME_UNKNOWN, e.kind)
        assertTrue(e.message!!.contains("before selling again"))
        assertEquals(1, api.executeCalls.size)
    }

    @Test
    fun backendWithoutSellIsReadable() = runTest {
        val s = TradeService(object : app.sniff.core.model.SniffApi by api {
            override suspend fun swapSell(mint: String, amountRaw: String, taker: String): SwapOrderResponse =
                throw NotImplementedError()
        }, FakeWallet(session()), { 0L })
        val e = assertThrowsTrade { s.quoteSell(BONK, amount) }
        assertTrue(e.message!!.contains("isn't available"))
    }
}
