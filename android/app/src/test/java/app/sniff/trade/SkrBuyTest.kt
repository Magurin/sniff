package app.sniff.trade

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.Skr
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.SwapExecuteResponse
import app.sniff.core.model.SwapOrderResponse
import app.sniff.trade.TestTx.BONK_KEY
import app.sniff.trade.TestTx.Ix
import app.sniff.trade.TestTx.PROGRAM_KEY
import app.sniff.trade.TestTx.SYSTEM_KEY
import app.sniff.trade.TestTx.WALLET_KEY
import app.sniff.trade.TestTx.WALLET_WSOL_ATA
import app.sniff.trade.TestTx.systemAccount
import app.sniff.trade.TestTx.tokenAccount
import app.sniff.trade.TestTx.u64le
import com.funkatronics.encoders.Base58
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.math.BigInteger
import java.util.Base64

/**
 * Buys paid with SKR (contract v1.3 `inputMint`): the pre-sign check, the dry run and the buy flow
 * treat SKR as the input asset; SOL may only pay fees and rent. The SOL checks stay as they were.
 */
class SkrBuyTest {
    private val wallet = WALLET_KEY.toBase58()
    private val skrKey: ByteArray = Base58.decode(Skr.MINT)

    /** The wallet's SKR account. */
    private val skrAta: ByteArray = Pda.associatedTokenAccount(WALLET_KEY, skrKey)
    private val skrAtaAddress = skrAta.toBase58()

    private val skrRaw = 500_000_000L // 500 SKR
    private val start = 1_000_000_000L
    private val rent = SimulationCheck.ATA_RENT_LAMPORTS

    private val tx = TestTx.build(accounts = listOf(BONK_KEY, skrAta))
    private val skrOrder = SwapOrderResponse(
        requestId = "req-skr",
        transaction = Base64.getEncoder().encodeToString(tx),
        lastValidBlockHeight = "1000",
        inLamports = "0",
        outAmount = "123456",
        outAmountUi = "1.23456",
        feeBps = 50,
        router = "iris",
        inputMint = Skr.MINT,
        outputMint = BONK,
        inAmount = skrRaw.toString(),
        minOutAmount = "100000",
        slippageBps = 50,
    )

    private inline fun refused(block: () -> Unit): TradeException {
        val e = assertThrowsTrade(block)
        assertEquals(PreSignCheck.TITLE, e.title)
        return e
    }

    private fun static(order: SwapOrderResponse = skrOrder, transaction: ByteArray = tx, mint: String = BONK, inAmount: String = skrRaw.toString(), payMint: String = Skr.MINT) =
        PreSignCheck.check(transaction, WALLET_KEY, SwapSide.BUY, mint, order, inAmount, TestTx.tables(), payMint)

    // ---------------------------------------------------------------- static check

    @Test
    fun honestSkrOrderPasses() {
        val check = static()
        assertEquals(Skr.MINT, check.payMint)
        assertTrue(check.paysWithSkr)
        assertEquals(TxCheck.BASIC_ONLY, check.summary("BONK"))
        val simulated = check.copy(simulation = SimulationStatus.VERIFIED, minOutVerified = true)
        assertEquals("Simulated on Solana: spends only the SKR you chose and SOL for fees, gets at least the minimum BONK", simulated.summary("BONK"))
        assertTrue(!simulated.summary("BONK").contains("safe", ignoreCase = true))
    }

    @Test
    fun tamperedOrderThatSpendsSolIsRefused() {
        // The backend (or anyone in between) swaps the input back to SOL.
        refused { static(skrOrder.copy(inputMint = PreSignCheck.WSOL_MINT)) }
        refused { static(skrOrder.copy(inLamports = "10000000")) }
        refused { static(skrOrder.copy(inLamports = "")) }
    }

    @Test
    fun skrOrderMustStateItsInput() {
        val e = refused { static(skrOrder.copy(inputMint = null)) }
        assertTrue(e.message!!.contains("pays with SKR"))
        refused { static(skrOrder.copy(inAmount = null)) }
    }

    @Test
    fun skrOrderForAnotherAmountOrTokenIsRefused() {
        refused { static(skrOrder.copy(inAmount = "500000001")) }
        refused { static(skrOrder.copy(outputMint = Skr.MINT)) }
        refused { static(mint = Skr.MINT, order = skrOrder.copy(outputMint = Skr.MINT)) }
    }

    @Test
    fun onlySolAndSkrArePayAssets() {
        refused { static(payMint = BONK) }
    }

    @Test
    fun solOrderStaysASolOrder() {
        // Paying with SOL (default) never accepts an order that spends SKR.
        refused { PreSignCheck.check(tx, WALLET_KEY, SwapSide.BUY, BONK, skrOrder, skrRaw.toString(), TestTx.tables()) }
    }

    @Test
    fun skrBuyMayNotMoveSolEvenToTheWalletsOwnWrappedSol() {
        val transfer = TestTx.build(
            accounts = listOf(BONK_KEY, WALLET_WSOL_ATA),
            programs = listOf(PROGRAM_KEY, SYSTEM_KEY),
            instructions = listOf(
                Ix(SYSTEM_KEY, listOf(0, 2), byteArrayOf(2, 0, 0, 0) + u64le(10_000_000)),
                Ix(PROGRAM_KEY, listOf(0, 1), byteArrayOf(1)),
            ),
        )
        val solOrder = skrOrder.copy(inputMint = PreSignCheck.WSOL_MINT, inLamports = "10000000", inAmount = "10000000")
        // Allowed when paying with SOL (wrapping the amount) ...
        PreSignCheck.check(transfer, WALLET_KEY, SwapSide.BUY, BONK, solOrder, "10000000", TestTx.tables())
        // ... refused when paying with SKR: SOL only pays fees.
        val e = refused { static(transaction = transfer) }
        assertTrue(e.message!!.contains("move SOL"))
    }

    // ---------------------------------------------------------------- dry run

    private val pre = mapOf(
        wallet to systemAccount(start),
        skrAtaAddress to tokenAccount(skrKey, WALLET_KEY, 2_000_000_000),
        "bonk" to null,
    )

    private fun post(
        walletLamports: Long = start - 5_000 - rent,
        skrLeft: Long = 2_000_000_000 - skrRaw,
        bonk: Long = 100_000,
    ) = mapOf(
        wallet to systemAccount(walletLamports),
        skrAtaAddress to tokenAccount(skrKey, WALLET_KEY, skrLeft),
        "bonk" to tokenAccount(BONK_KEY, WALLET_KEY, bonk),
    )

    private fun evaluate(post: Map<String, AccountState?>, payMint: String = Skr.MINT, minOut: Long? = 100_000) =
        SimulationCheck.evaluate(SwapSide.BUY, wallet, BONK, BigInteger.valueOf(skrRaw), minOut?.let(BigInteger::valueOf), pre, post, null, payMint)

    @Test
    fun honestSkrDryRunPasses() {
        val b = evaluate(post())
        assertEquals(BigInteger.valueOf(-skrRaw), b.tokenDeltas[Skr.MINT])
        assertEquals(BigInteger.valueOf(100_000), b.tokenDeltas[BONK])
        assertEquals(BigInteger.valueOf(-5_000), b.solDelta) // new account rent stays the wallet's
    }

    @Test
    fun tamperedDryRunTakingMoreSkrIsRefused() {
        val e = refused { evaluate(post(skrLeft = 2_000_000_000 - skrRaw - 1)) }
        assertTrue(e.message!!.contains("more SKR"))
        refused { evaluate(post(skrLeft = 0)) }
    }

    @Test
    fun skrBuyTakingSolBeyondFeesIsRefused() {
        // Fees and rent up to the allowance pass ...
        // (the new BONK account's rent stays the wallet's, so it doesn't count).
        evaluate(post(walletLamports = start - SimulationCheck.ALLOWANCE_LAMPORTS - rent))
        // ... one lamport more (e.g. a hidden SOL leg of the swap) does not.
        val e = refused { evaluate(post(walletLamports = start - SimulationCheck.ALLOWANCE_LAMPORTS - rent - 1)) }
        assertTrue(e.message!!.contains("more than network fees"))
    }

    @Test
    fun skrBuyBelowTheMinimumIsRefused() {
        refused { evaluate(post(bonk = 99_999)) }
        refused { evaluate(post(bonk = 0), minOut = null) }
    }

    @Test
    fun skrLeavingOnASolBuyIsAnotherTokenLeaving() {
        // The SOL checks are unchanged: on a SOL buy, SKR may not move at all.
        val e = refused { evaluate(post(walletLamports = start - skrRaw - 5_000 - rent), payMint = PreSignCheck.WSOL_MINT) }
        assertTrue(e.message!!.contains("another token"))
    }

    // ---------------------------------------------------------------- buy flow

    private val api = FakeApi()

    /** Heads and a dry run for [tx]: the wallet's SKR account pays, the BONK account (new) receives. */
    private fun skrChain(skrAfter: Long = 2_000_000_000 - skrRaw, bonkAfter: Long = 123_456, walletAfter: Long = start - 5_000 - rent) = FakeChain(
        heads = { addresses ->
            addresses.map {
                when (it) {
                    wallet -> systemAccount(start)
                    skrAtaAddress -> tokenAccount(skrKey, WALLET_KEY, 2_000_000_000)
                    else -> null
                }
            }
        },
        simulation = { _, addresses ->
            SimulationResult(
                null,
                addresses.map {
                    when (it) {
                        wallet -> systemAccount(walletAfter)
                        skrAtaAddress -> tokenAccount(skrKey, WALLET_KEY, skrAfter)
                        BONK -> tokenAccount(BONK_KEY, WALLET_KEY, bonkAfter)
                        else -> null
                    }
                },
            )
        },
    )

    private fun service(
        chain: ChainReader = skrChain(),
        skrHeld: Long? = 2_000_000_000,
        sol: Long = start,
    ) = TradeService(
        api,
        FakeWallet(session()),
        balances = { sol },
        tokens = { _, mint ->
            assertEquals(Skr.MINT, mint)
            skrHeld?.let { TokenBalance(mint, BigInteger.valueOf(it), Skr.DECIMALS) } ?: throw IOException("rpc down")
        },
        chain = chain,
    ) { 1_000L }

    @Test
    fun skrQuoteAsksForAnSkrOrderAndSimulatesIt() = runTest {
        api.payOrderResult = { skrOrder }
        val quote = service().quoteBuyWithSkr(BONK, BigInteger.valueOf(skrRaw))
        assertEquals(listOf(Triple(BONK, Skr.MINT, "500000000")), api.payOrderCalls)
        assertTrue(api.orderCalls.isEmpty())
        assertTrue(quote.paysWithSkr)
        assertEquals("500 SKR", quote.payText)
        assertEquals(SimulationStatus.VERIFIED, quote.check!!.simulation)
        assertTrue(quote.check!!.minOutVerified)
        assertEquals(Skr.MINT, quote.check!!.payMint)
    }

    @Test
    fun drainingSkrDryRunIsRefusedAtQuote() = runTest {
        api.payOrderResult = { skrOrder }
        refused { service(chain = skrChain(skrAfter = 0)).quoteBuyWithSkr(BONK, BigInteger.valueOf(skrRaw)) }
    }

    @Test
    fun notEnoughSkrIsStoppedBeforeTheOrder() = runTest {
        val e = assertThrowsTrade { service(skrHeld = 400_000_000).quoteBuyWithSkr(BONK, BigInteger.valueOf(skrRaw)) }
        assertEquals(TradeErrorKind.INSUFFICIENT_SOL, e.kind)
        assertEquals("Not enough SKR", e.title)
        assertTrue(e.message!!.contains("500 SKR"))
        assertTrue(e.message!!.contains("400 SKR"))
        assertTrue(api.payOrderCalls.isEmpty())
    }

    @Test
    fun noSolForFeesIsStoppedBeforeTheOrder() = runTest {
        val e = assertThrowsTrade { service(sol = 1_000).quoteBuyWithSkr(BONK, BigInteger.valueOf(skrRaw)) }
        assertEquals(TradeErrorKind.INSUFFICIENT_SOL, e.kind)
        assertTrue(api.payOrderCalls.isEmpty())
    }

    @Test
    fun unreadableSkrBalanceDoesNotBlockTheOrder() = runTest {
        api.payOrderResult = { skrOrder }
        service(skrHeld = null).quoteBuyWithSkr(BONK, BigInteger.valueOf(skrRaw))
        assertEquals(1, api.payOrderCalls.size)
    }

    @Test
    fun backendWithoutSkrPaymentIsAFriendlyFailure() = runTest {
        api.payOrderResult = { throw SniffApiException(ApiErrorCode.BAD_REQUEST, "inputMint not allowed", 400) }
        val e = assertThrowsTrade { service().quoteBuyWithSkr(BONK, BigInteger.valueOf(skrRaw)) }
        assertEquals(TradeErrorKind.FAILED, e.kind)
        assertTrue(e.message!!.contains("Pay with SOL"))

        api.payOrderResult = { throw SniffApiException(ApiErrorCode.INSUFFICIENT_SOL, "Not enough SKR", 409) }
        val short = assertThrowsTrade { service().quoteBuyWithSkr(BONK, BigInteger.valueOf(skrRaw)) }
        assertEquals(TradeErrorKind.INSUFFICIENT_SOL, short.kind)
        assertEquals("Not enough SKR. Nothing was sent.", short.message)
    }

    @Test
    fun cantBuySkrWithSkr() = runTest {
        val e = assertThrowsTrade { service().quoteBuyWithSkr(Skr.MINT, BigInteger.valueOf(skrRaw)) }
        assertTrue(e.message!!.contains("pay with SOL"))
        assertTrue(api.payOrderCalls.isEmpty())
    }

    @Test
    fun signsTheSkrOrderUnchangedAndExecutes() = runTest {
        api.payOrderResult = { skrOrder }
        api.executeResult = { SwapExecuteResponse("Success", "5ig", "123456") }
        val s = service()
        val quote = s.quoteBuyWithSkr(BONK, BigInteger.valueOf(skrRaw))
        var signedBytes: ByteArray? = null
        val r = s.executeWith(quote) { unsigned ->
            assertArrayEquals(tx, unsigned)
            TestTx.sign(unsigned).also { signedBytes = it }
        }
        assertEquals("5ig", r.signature)
        assertEquals(Base64.getEncoder().encodeToString(signedBytes), api.executeCalls.single().signedTransaction)
    }

    @Test
    fun swappedTransactionBeforeSigningIsRecheckedAsSkr() = runTest {
        api.payOrderResult = { skrOrder }
        val s = service()
        val quote = s.quoteBuyWithSkr(BONK, BigInteger.valueOf(skrRaw))
        // Same quote, but the order now carries a transaction that funds wrapped SOL from the wallet.
        val transfer = TestTx.build(
            accounts = listOf(BONK_KEY, WALLET_WSOL_ATA),
            programs = listOf(PROGRAM_KEY, SYSTEM_KEY),
            instructions = listOf(
                Ix(SYSTEM_KEY, listOf(0, 2), byteArrayOf(2, 0, 0, 0) + u64le(10_000_000)),
                Ix(PROGRAM_KEY, listOf(0, 1), byteArrayOf(1)),
            ),
        )
        val tampered = quote.copy(order = skrOrder.copy(transaction = Base64.getEncoder().encodeToString(transfer)))
        var walletOpened = false
        refused { s.executeWith(tampered) { walletOpened = true; it } }
        assertTrue(!walletOpened)
        assertTrue(api.executeCalls.isEmpty())
    }

    @Test
    fun solCheckIsNotReusedForSkr() = runTest {
        // A previous check of the same bytes as a SOL buy proves nothing for an SKR buy: everything runs again.
        val guard = TxGuard(skrChain(skrAfter = 0))
        val solCheck = static().copy(payMint = PreSignCheck.WSOL_MINT, simulation = SimulationStatus.VERIFIED)
        refused { guard.recheck(tx, WALLET_KEY, SwapSide.BUY, BONK, skrOrder, skrRaw.toString(), solCheck, Skr.MINT) }
    }
}
