package app.sniff.trade

import app.sniff.core.model.SwapOrderResponse
import app.sniff.trade.TestTx.ATTACKER_KEY
import app.sniff.trade.TestTx.BONK_KEY
import app.sniff.trade.TestTx.WALLET_KEY
import app.sniff.trade.TestTx.WSOL_KEY
import app.sniff.trade.TestTx.systemAccount
import app.sniff.trade.TestTx.tokenAccount
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.util.Base64

/** Balance-delta rules over simulated account states. */
class SimulationCheckTest {
    private val wallet = WALLET_KEY.toBase58()
    private val usdc = ByteArray(32) { 21 }
    private val start = 5_000_000_000L
    private val rent = SimulationCheck.ATA_RENT_LAMPORTS

    // Accounts: the wallet, its wSOL account, its BONK account (new), its USDC account.
    private val wsolAcc = "wsol"
    private val bonkAcc = "bonk"
    private val usdcAcc = "usdc"

    private val pre = mapOf(
        wallet to systemAccount(start),
        wsolAcc to null,
        bonkAcc to null,
        usdcAcc to tokenAccount(usdc, WALLET_KEY, 1_000),
    )

    private fun post(
        walletLamports: Long = start - 10_000_000 - rent - 5_000,
        bonk: AccountState? = tokenAccount(BONK_KEY, WALLET_KEY, 500),
        usdcAccount: AccountState? = tokenAccount(usdc, WALLET_KEY, 1_000),
        walletAccount: AccountState = systemAccount(walletLamports),
    ) = mapOf(wallet to walletAccount, wsolAcc to null, bonkAcc to bonk, usdcAcc to usdcAccount)

    private fun buy(post: Map<String, AccountState?>, minOut: Long? = 400, err: String? = null, inAmount: Long = 10_000_000) =
        SimulationCheck.evaluate(SwapSide.BUY, wallet, BONK, BigInteger.valueOf(inAmount), minOut?.let(BigInteger::valueOf), pre, post, err)

    private fun refused(block: () -> Unit): TradeException {
        val e = assertThrowsTrade(block)
        assertEquals(PreSignCheck.TITLE, e.title)
        return e
    }

    @Test
    fun honestBuyPasses() {
        val b = buy(post())
        // New token account rent stays the wallet's: only the swap amount and fee count.
        assertEquals(BigInteger.valueOf(-10_005_000), b.solDelta)
        assertEquals(BigInteger.valueOf(500), b.tokenDeltas[BONK])
    }

    @Test
    fun buyTakingMoreSolIsRefused() {
        val e = refused { buy(post(walletLamports = start - 1_000_000_000)) }
        assertTrue(e.message!!.contains("more than the 0.01 SOL"))
    }

    @Test
    fun buyWithinTheFeeAllowancePasses() {
        buy(post(walletLamports = start - 10_000_000 - rent - SimulationCheck.ALLOWANCE_LAMPORTS + rent))
    }

    @Test
    fun buyBelowTheMinimumIsRefused() {
        val e = refused { buy(post(bonk = tokenAccount(BONK_KEY, WALLET_KEY, 399))) }
        assertTrue(e.message!!.contains("less of the token"))
        refused { buy(post(bonk = null, walletLamports = start - 10_005_000), minOut = null) } // nothing arrives
    }

    @Test
    fun tokenArrivingInSomeoneElsesAccountDoesNotCount() {
        refused { buy(post(bonk = tokenAccount(BONK_KEY, ATTACKER_KEY, 500))) }
    }

    @Test
    fun anotherTokenLeavingIsRefused() {
        val e = refused { buy(post(usdcAccount = tokenAccount(usdc, WALLET_KEY, 0))) }
        assertTrue(e.message!!.contains("another token"))
    }

    @Test
    fun handingATokenAccountAwayIsRefused() {
        refused { buy(post(usdcAccount = tokenAccount(usdc, ATTACKER_KEY, 1_000))) }
    }

    @Test
    fun newDelegateOrCloseAuthorityIsRefused() {
        val e = refused { buy(post(usdcAccount = tokenAccount(usdc, WALLET_KEY, 1_000, delegate = ATTACKER_KEY))) }
        assertTrue(e.message!!.contains("spend your tokens"))
        refused { buy(post(usdcAccount = tokenAccount(usdc, WALLET_KEY, 1_000, closeAuthority = ATTACKER_KEY))) }
    }

    @Test
    fun assigningTheWalletIsRefused() {
        val e = refused { buy(post(walletAccount = AccountState(start, Programs.TOKEN, ByteArray(0)))) }
        assertTrue(e.message!!.contains("control of your wallet"))
    }

    @Test
    fun failedSimulationIsRefused() {
        val e = refused { buy(post(), err = """{"InstructionError":[5,{"Custom":6001}]}""") }
        assertTrue(e.message!!.contains("would fail"))
    }

    @Test
    fun wrappedSolCountsAsSol() {
        // Wrap 0.01 SOL into the wSOL account and leave it open: value stays the wallet's.
        val p = post(walletLamports = start - 10_000_000 - rent - 5_000 - rent).toMutableMap()
        p[wsolAcc] = tokenAccount(WSOL_KEY, WALLET_KEY, 0, lamports = rent)
        assertEquals(BigInteger.valueOf(-10_005_000), buy(p).solDelta)
    }

    // ---------------------------------------------------------------- sell

    private val sellPre = mapOf(
        wallet to systemAccount(start),
        bonkAcc to tokenAccount(BONK_KEY, WALLET_KEY, 1_000),
        wsolAcc to null,
    )

    private fun sell(walletAfter: Long, bonkAfter: Long, minOut: Long = 50_000_000, inAmount: Long = 600) =
        SimulationCheck.evaluate(
            SwapSide.SELL, wallet, BONK, BigInteger.valueOf(inAmount), BigInteger.valueOf(minOut), sellPre,
            mapOf(wallet to systemAccount(walletAfter), bonkAcc to tokenAccount(BONK_KEY, WALLET_KEY, bonkAfter), wsolAcc to null),
            null,
        )

    @Test
    fun honestSellPasses() {
        val b = sell(start + 51_000_000, 400)
        assertEquals(BigInteger.valueOf(-600), b.tokenDeltas[BONK])
    }

    @Test
    fun sellingMoreThanChosenIsRefused() {
        val e = refused { sell(start + 51_000_000, 0) }
        assertTrue(e.message!!.contains("more of the token leaving"))
    }

    @Test
    fun sellPayingLessThanTheMinimumIsRefused() {
        val e = refused { sell(start + 1_000, 400) }
        assertTrue(e.message!!.contains("less SOL"))
    }

    @Test
    fun uiAmountsMustMatchRaw() {
        SimulationCheck.checkUiAmounts(listOf("320550556620" to "320550.55662"), 6)
        refused { SimulationCheck.checkUiAmounts(listOf("1" to "320550.55662"), 6) }
        SimulationCheck.checkUiAmounts(listOf(null to "5", "5" to null), 6) // missing fields are skipped
    }
}

/** [TxGuard]: lookup tables, simulation availability and the order-field rule, with fakes. */
class TxGuardTest {
    private val order = SwapOrderResponse(
        requestId = "r",
        transaction = "",
        lastValidBlockHeight = "100",
        inLamports = "10000000",
        outAmount = "500",
        outAmountUi = "0.005",
        feeBps = 0,
        router = "metis",
        inputMint = PreSignCheck.WSOL_MINT,
        outputMint = BONK,
        inAmount = "10000000",
        minOutAmount = "400",
    )
    private val tx = TestTx.build()

    private suspend fun inspect(chain: ChainReader?, o: SwapOrderResponse = order) =
        TxGuard(chain).inspect(tx, WALLET_KEY, SwapSide.BUY, BONK, o, "10000000")

    @Test
    fun simulatedBuyIsVerified() = runTest {
        val check = inspect(simulatedChain(-10_005_000, BONK_KEY, 500))
        assertEquals(SimulationStatus.VERIFIED, check.simulation)
        assertEquals("Simulated on Solana: spends your SOL amount plus fees, gets at least the minimum BONK", check.summary("BONK"))
    }

    @Test
    fun simulationShowingADrainIsRefused() = runTest {
        assertThrowsTrade { inspect(simulatedChain(-900_000_000, BONK_KEY, 500)) }
        assertThrowsTrade { inspect(simulatedChain(-10_005_000, BONK_KEY, 1)) }
    }

    @Test
    fun unavailableSimulationDowngradesTheLine() = runTest {
        val check = inspect(FakeChain())
        assertEquals(SimulationStatus.UNAVAILABLE, check.simulation)
        assertEquals("Basic checks passed; simulation unavailable", check.summary("BONK"))
    }

    @Test
    fun slowSimulationCountsAsUnavailable() = runTest {
        val slow = FakeChain(heads = { error("unused") })
        val guard = TxGuard(
            object : ChainReader by slow {
                override suspend fun accountHeads(addresses: List<String>): List<AccountState?> {
                    kotlinx.coroutines.delay(60_000)
                    return emptyList()
                }
            },
        )
        assertEquals(SimulationStatus.UNAVAILABLE, guard.inspect(tx, WALLET_KEY, SwapSide.BUY, BONK, order, "10000000").simulation)
    }

    @Test
    fun missingOrderFieldsNeedTheSimulation() = runTest {
        val bare = order.copy(inputMint = null, outputMint = null, inAmount = null)
        val e = assertThrowsTrade { inspect(FakeChain(), bare) }
        assertTrue(e.message!!.contains("doesn't say what it swaps"))
        // With a dry run the transaction itself shows what it does.
        assertEquals(SimulationStatus.VERIFIED, inspect(simulatedChain(-10_005_000, BONK_KEY, 500), bare).simulation)
        assertEquals(SimulationStatus.VERIFIED, inspect(simulatedChain(-10_005_000, BONK_KEY, 500), order.copy(outputMint = null)).simulation)
    }

    @Test
    fun unreadableLookupTablesRefuse() = runTest {
        val chain = FakeChain().apply { tablesFail = true }
        val e = assertThrowsTrade { inspect(chain) }
        assertTrue(e.message!!.contains("address tables"))
        assertEquals("retried once", 2, chain.tableCalls.size)
        assertThrowsTrade { inspect(null) }
        assertThrowsTrade { inspect(FakeChain(tables = emptyMap())) } // table doesn't exist
    }

    @Test
    fun lookupTablesAreReadOnce() = runTest {
        val chain = FakeChain()
        val guard = TxGuard(chain)
        val first = guard.inspect(tx, WALLET_KEY, SwapSide.BUY, BONK, order, "10000000")
        guard.recheck(tx, WALLET_KEY, SwapSide.BUY, BONK, order, "10000000", first)
        guard.inspect(tx, WALLET_KEY, SwapSide.BUY, BONK, order, "10000000")
        assertEquals(1, chain.tableCalls.size)
    }

    @Test
    fun recheckReusesTheSimulationOnlyForTheSameBytes() = runTest {
        val chain = simulatedChain(-10_005_000, BONK_KEY, 500)
        val guard = TxGuard(chain)
        val first = guard.inspect(tx, WALLET_KEY, SwapSide.BUY, BONK, order, "10000000")
        assertEquals(1, chain.simulateCalls.size)
        assertEquals(SimulationStatus.VERIFIED, guard.recheck(tx, WALLET_KEY, SwapSide.BUY, BONK, order, "10000000", first).simulation)
        assertEquals(1, chain.simulateCalls.size)
        val other = TestTx.build(accounts = listOf(BONK_KEY, TestTx.OTHER_KEY))
        guard.recheck(other, WALLET_KEY, SwapSide.BUY, BONK, order, "10000000", first)
        assertEquals(2, chain.simulateCalls.size)
    }

    @Test
    fun sellUiMinimumMustMatchRawLamports() = runTest {
        val sellOrder = order.copy(
            inputMint = BONK, outputMint = PreSignCheck.WSOL_MINT, inAmount = "600",
            outAmount = "6000000", outAmountUi = "0.006", minOutAmount = "5000000", minOutAmountUi = "0.005",
        )
        val tx = TestTx.build(accounts = listOf(BONK_KEY, TestTx.WSOL_KEY))
        TxGuard(FakeChain()).inspect(tx, WALLET_KEY, SwapSide.SELL, BONK, sellOrder, "600")
        assertThrowsTrade { TxGuard(FakeChain()).inspect(tx, WALLET_KEY, SwapSide.SELL, BONK, sellOrder.copy(minOutAmountUi = "5"), "600") }
        // The quoted amount is held to the lamports too: raw units never pass as SOL.
        assertThrowsTrade { TxGuard(FakeChain()).inspect(tx, WALLET_KEY, SwapSide.SELL, BONK, sellOrder.copy(outAmountUi = "6000000"), "600") }
    }

    @Test
    fun rpcParsing() {
        val data = Base64.getEncoder().encodeToString(TestTx.tokenAccount(BONK_KEY, WALLET_KEY, 7).data)
        val accounts = SolanaRpc.parseAccounts(
            """{"jsonrpc":"2.0","result":{"context":{"slot":1},"value":[null,{"data":["$data","base64"],"executable":false,"lamports":2039280,"owner":"${Programs.TOKEN}","rentEpoch":0,"space":165}]},"id":1}""",
        )
        assertEquals(null, accounts[0])
        assertEquals(BigInteger.valueOf(7), TokenAccount.parse(accounts[1])!!.amount)

        val ok = SolanaRpc.parseSimulation(
            """{"jsonrpc":"2.0","result":{"context":{"slot":1},"value":{"err":null,"accounts":[{"data":["","base64"],"executable":false,"lamports":5,"owner":"11111111111111111111111111111111","rentEpoch":0,"space":0},null],"logs":[],"unitsConsumed":1}},"id":1}""",
        )
        assertEquals(null, ok.err)
        assertEquals(5L, ok.accounts[0]!!.lamports)
        val failed = SolanaRpc.parseSimulation(
            """{"jsonrpc":"2.0","result":{"context":{"slot":1},"value":{"err":{"InstructionError":[3,{"Custom":2506}]},"accounts":null,"logs":[]}},"id":1}""",
        )
        assertEquals("""{"InstructionError":[3,{"Custom":2506}]}""", failed.err)
        assertTrue(failed.accounts.isEmpty())

        val status = SolanaRpc.parseSignatureStatus(
            """{"jsonrpc":"2.0","result":{"context":{"slot":1},"value":[{"slot":9,"confirmations":null,"err":null,"status":{"Ok":null},"confirmationStatus":"finalized"}]},"id":1}""",
        )
        assertEquals(SignatureStatus("finalized", null), status)
        assertEquals(null, SolanaRpc.parseSignatureStatus("""{"jsonrpc":"2.0","result":{"context":{"slot":1},"value":[null]},"id":1}"""))
    }
}
