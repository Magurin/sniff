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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Base64

class BuyFlowTest {
    private val api = FakeApi()
    private val unsigned = TestTx.build()
    private val order = SwapOrderResponse(
        requestId = "req-1",
        transaction = Base64.getEncoder().encodeToString(unsigned),
        lastValidBlockHeight = "1000",
        inLamports = "10000000",
        outAmount = "123456789",
        outAmountUi = "1234.56789",
        priceImpactPct = "0.0123",
        feeBps = 50,
        router = "iris",
    )

    private fun service(
        balance: BalanceSource = BalanceSource { 1_000_000_000L },
        canSign: Boolean = true,
        blockHeight: BlockHeightSource? = null,
    ) = TradeService(api, FakeWallet(session(canSign)), balance, blockHeights = blockHeight) { 1_000L }

    /** What a wallet does: fills our signature slot and nothing else. */
    private fun sign(tx: ByteArray): ByteArray = TestTx.sign(tx)

    private fun orderWith(tx: ByteArray) = order.copy(transaction = Base64.getEncoder().encodeToString(tx))

    @Test
    fun quoteCarriesThePreSignCheck() = runTest {
        api.orderResult = { order }
        val quote = service().quoteBuy(BONK, 10_000_000L)
        assertEquals("Checked: pays from your wallet, buys BONK", quote.check!!.summary("BONK"))
    }

    @Test
    fun transactionForAnotherWalletIsRefusedAtQuote() = runTest {
        api.orderResult = { orderWith(TestTx.build(signers = listOf(TestTx.OTHER_KEY))) }
        val e = assertThrowsTrade { service().quoteBuy(BONK, 10_000_000L) }
        assertEquals(PreSignCheck.TITLE, e.title)
    }

    @Test
    fun wrongTransactionNeverReachesTheWallet() = runTest {
        api.orderResult = { order }
        val s = service()
        val quote = s.quoteBuy(BONK, 10_000_000L)
        // The backend's order changed under a quote built for it: refused before signing.
        val swapped = quote.copy(order = orderWith(TestTx.build(accounts = listOf(TestTx.OTHER_KEY), lookupTables = 0)))
        var walletOpened = false
        assertThrowsTrade { s.executeWith(swapped) { walletOpened = true; sign(it) } }
        assertFalse(walletOpened)
        assertTrue(api.executeCalls.isEmpty())
    }

    @Test
    fun expiredBlockhashIsRefusedBeforeTheWallet() = runTest {
        api.orderResult = { order }
        val s = service(blockHeight = { 1_001L })
        val quote = s.quoteBuy(BONK, 10_000_000L)
        var walletOpened = false
        val e = assertThrowsTrade { s.executeWith(quote) { walletOpened = true; sign(it) } }
        assertEquals("Quote expired", e.title)
        assertFalse(walletOpened)
    }

    @Test
    fun unknownBlockHeightDoesNotBlock() = runTest {
        api.orderResult = { order }
        api.executeResult = { SwapExecuteResponse("Success", "5sig", null) }
        val s = service(blockHeight = { throw IOException("rpc down") })
        assertEquals("5sig", s.executeWith(s.quoteBuy(BONK, 10_000_000L)) { sign(it) }.signature)
    }

    @Test
    fun worstCaseFromOrderOrSlippage() = runTest {
        api.orderResult = { order.copy(minOutAmountUi = "1200.5") }
        assertEquals("1200.5", service().quoteBuy(BONK, 10_000_000L).minOutAmountUi)
        api.orderResult = { order.copy(slippageBps = 100) }
        assertEquals("1222.2222111", service().quoteBuy(BONK, 10_000_000L).minOutAmountUi)
        api.orderResult = { order }
        assertNull(service().quoteBuy(BONK, 10_000_000L).minOutAmountUi)
    }

    @Test
    fun quoteShowsAmountImpactAndFee() = runTest {
        api.orderResult = { order }
        val quote = service().quoteBuy(BONK, 10_000_000L)
        assertEquals(listOf(Triple(BONK, 10_000_000L, WALLET)), api.orderCalls)
        assertEquals("1234.56789", quote.outAmountUi)
        assertEquals("0.01%", quote.priceImpactText)
        assertEquals("0.5%", quote.feeText)
        assertEquals("0.01", quote.amountSolText)
        assertEquals(1_000_000_000L, quote.balanceLamports)
    }

    @Test
    fun emptyWalletIsStoppedBeforeTheOrder() = runTest {
        val e = assertThrowsTrade { service(balance = { 0L }).quoteBuy(BONK, 10_000_000L) }
        assertEquals(TradeErrorKind.INSUFFICIENT_SOL, e.kind)
        assertEquals(
            "Not enough SOL. This buy needs 0.01 SOL plus network fees; your wallet has 0 SOL. " +
                "Add SOL or pick a smaller amount.",
            e.message,
        )
        assertTrue(api.orderCalls.isEmpty())
    }

    @Test
    fun backendInsufficientSolIsInformation() = runTest {
        api.orderResult = { throw SniffApiException(ApiErrorCode.INSUFFICIENT_SOL, "Insufficient funds", 409) }
        val e = assertThrowsTrade { service(balance = { 10_500_000L }).quoteBuy(BONK, 10_000_000L) }
        assertEquals(TradeErrorKind.INSUFFICIENT_SOL, e.kind)
        assertTrue(e.message!!.contains("your wallet has 0.0105 SOL"))
    }

    @Test
    fun unreachableRpcDoesNotBlockTheOrder() = runTest {
        api.orderResult = { order }
        val quote = service(balance = { throw IOException("rpc down") }).quoteBuy(BONK, 10_000_000L)
        assertNull(quote.balanceLamports)
        assertEquals(1, api.orderCalls.size)
    }

    @Test
    fun walletWithoutSignTransactionsCantBuy() = runTest {
        val e = assertThrowsTrade { service(canSign = false).quoteBuy(BONK, 10_000_000L) }
        assertEquals(TradeErrorKind.CANT_SIGN_SWAPS, e.kind)
        assertEquals("This wallet can't sign swap transactions. Try another wallet app.", e.message)
        assertTrue(api.orderCalls.isEmpty())
    }

    @Test
    fun signsJupitersTransactionUnchangedAndExecutes() = runTest {
        api.orderResult = { order }
        api.executeResult = { SwapExecuteResponse("Success", "5sig", "123000000") }
        val s = service()
        val quote = s.quoteBuy(BONK, 10_000_000L)
        var handedToWallet: ByteArray? = null
        var signedCallback = false

        val result = s.executeWith(quote, onSigned = { signedCallback = true }) { tx ->
            handedToWallet = tx
            sign(tx)
        }

        assertArrayEquals("wallet gets Jupiter's bytes untouched", unsigned, handedToWallet)
        assertTrue(signedCallback)
        val request = api.executeCalls.single()
        assertEquals("req-1", request.requestId)
        assertArrayEquals(sign(unsigned), Base64.getDecoder().decode(request.signedTransaction))
        assertEquals("5sig", result.signature)
        assertEquals("https://solscan.io/tx/5sig", result.explorerUrl)
        assertEquals("1234.56789", result.quotedOutAmountUi)
    }

    @Test
    fun walletThatChangesTheMessageIsRefused() = runTest {
        api.orderResult = { order }
        val s = service()
        val quote = s.quoteBuy(BONK, 10_000_000L)
        val e = assertThrowsTrade {
            s.executeWith(quote) { tx -> sign(tx).also { it[it.size - 1] = (it.last() + 1).toByte() } }
        }
        assertEquals(TradeErrorKind.FAILED, e.kind)
        assertTrue(api.executeCalls.isEmpty())
    }

    @Test
    fun unsignedReturnIsRefused() = runTest {
        api.orderResult = { order }
        val s = service()
        val quote = s.quoteBuy(BONK, 10_000_000L)
        assertThrowsTrade { s.executeWith(quote) { tx -> tx } }
        assertTrue(api.executeCalls.isEmpty())
    }

    @Test
    fun declinedInWallet() = runTest {
        api.orderResult = { order }
        val s = service()
        val quote = s.quoteBuy(BONK, 10_000_000L)
        val e = assertThrowsTrade {
            s.executeWith(quote) { throw WalletException(WalletErrorKind.DECLINED, "declined") }
        }
        assertEquals(TradeErrorKind.DECLINED, e.kind)
        assertTrue(api.executeCalls.isEmpty())
    }

    @Test
    fun swapFailedIsRetryable() = runTest {
        api.orderResult = { order }
        api.executeResult = { throw SniffApiException(ApiErrorCode.SWAP_FAILED, "Slippage exceeded", 502) }
        val s = service()
        val e = assertThrowsTrade { s.executeWith(s.quoteBuy(BONK, 10_000_000L)) { sign(it) } }
        assertEquals(TradeErrorKind.FAILED, e.kind)
        assertTrue(e.message!!.contains("Slippage exceeded"))
    }

    @Test
    fun lostExecuteResponseIsOutcomeUnknown() = runTest {
        api.orderResult = { order }
        api.executeResult = { throw SniffApiException(ApiErrorCode.NETWORK, "timeout") }
        val s = service()
        val e = assertThrowsTrade { s.executeWith(s.quoteBuy(BONK, 10_000_000L)) { sign(it) } }
        assertEquals(TradeErrorKind.OUTCOME_UNKNOWN, e.kind)
    }

    @Test
    fun quoteGoesStaleAfterTtl() {
        val quote = BuyQuote(BONK, 1, order, null, quotedAtMs = 1_000L)
        assertFalse(quote.isStale(1_000L + BuyQuote.QUOTE_TTL_MS))
        assertTrue(quote.isStale(1_001L + BuyQuote.QUOTE_TTL_MS))
    }
}
