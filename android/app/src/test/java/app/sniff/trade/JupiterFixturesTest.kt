package app.sniff.trade

import app.sniff.core.model.SniffJson
import app.sniff.core.model.SwapOrderResponse
import com.funkatronics.encoders.Base58
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.math.BigInteger
import java.util.Base64

/** The public exchange hot wallet used as `taker` when the fixtures were recorded. */
const val FIXTURE_WALLET = "5tzFkiKscXHK5ZXCGbXZxdw7gTjjD1mBwuoFbhUvuAi9"

/**
 * A real `/v1/swap/order` (or `/sell`) response from the Sniff backend, with the lookup tables,
 * pre-state heads and `simulateTransaction` result read from mainnet when it was recorded
 * (src/test/resources/jupiter, recorded 2026-12-10; never signed or sent).
 */
class JupiterFixture(name: String) {
    private val root: JsonObject = Json.parseToJsonElement(
        checkNotNull(javaClass.classLoader!!.getResource("jupiter/$name.json")) { "missing fixture $name" }.readText(),
    ).jsonObject

    val wallet: String = root.getValue("wallet").jsonPrimitive.content
    val side: SwapSide = if (root.getValue("side").jsonPrimitive.content == "buy") SwapSide.BUY else SwapSide.SELL
    val mint: String = root.getValue("mint").jsonPrimitive.content
    val amount: String = root.getValue("amount").jsonPrimitive.content
    val order: SwapOrderResponse = SniffJson.decodeFromJsonElement(SwapOrderResponse.serializer(), root.getValue("order"))
    val transaction: ByteArray = Base64.getDecoder().decode(order.transaction)

    val tableAccounts: Map<String, AccountState> = root.getValue("lookupTables").jsonObject.mapValues { (_, v) ->
        AccountState(1, Programs.ADDRESS_LOOKUP_TABLE, Base64.getDecoder().decode(v.jsonPrimitive.content))
    }
    val tables: Map<String, List<ByteArray>> = tableAccounts.mapValues { AddressLookupTable.parse(it.value) }

    val pre: Map<String, AccountState?> = root.getValue("preAccounts").jsonObject.mapValues { account(it.value) }
    val simulationErr: String? = root.getValue("simulation").jsonObject["err"]?.takeUnless { it is JsonNull }?.toString()
    val post: Map<String, AccountState?> =
        root.getValue("simulation").jsonObject.getValue("accounts").jsonObject.mapValues { account(it.value) }

    /** RPC as it answered when recorded; requests for anything not recorded fail the test. */
    fun chain(simulationAvailable: Boolean = true) = FixtureChain(simulationAvailable)

    inner class FixtureChain(private val simulationAvailable: Boolean) : ChainReader {
        val simulated = mutableListOf<List<String>>()

        override suspend fun accounts(addresses: List<String>) = addresses.map { tableAccounts[it] ?: throw AssertionError("table $it not recorded") }

        override suspend fun accountHeads(addresses: List<String>) = addresses.map { a ->
            if (a == mint) null else if (a in pre) pre[a] else throw AssertionError("head $a not recorded")
        }

        override suspend fun simulate(transactionBase64: String, addresses: List<String>): SimulationResult {
            if (!simulationAvailable) throw java.io.IOException("simulation down")
            assertEquals(order.transaction, transactionBase64)
            simulated += addresses
            return SimulationResult(
                simulationErr,
                addresses.map { a -> if (a in post) post[a] else throw AssertionError("post $a not recorded") },
            )
        }
    }

    private fun account(e: kotlinx.serialization.json.JsonElement): AccountState? {
        if (e is JsonNull) return null
        val o = e.jsonObject
        return AccountState(
            o.getValue("lamports").jsonPrimitive.long,
            o.getValue("owner").jsonPrimitive.content,
            Base64.getDecoder().decode(o.getValue("data").jsonArray[0].jsonPrimitive.content),
        )
    }
}

class JupiterFixturesTest {
    private val passing = listOf(
        "buy_metis_wif" to "Jupiter",
        "buy_metis_pump_token2022" to "Jupiter",
        "buy_dflow_pengu" to "DFlow",
        "buy_okx_pengu" to "OKX",
        "buy_jupiterz_jup" to "Jupiter Z",
        "sell_metis_jup" to "Jupiter",
    )
    private val wallet = Base58.decode(FIXTURE_WALLET)

    private fun static(f: JupiterFixture, order: SwapOrderResponse = f.order) =
        PreSignCheck.check(f.transaction, wallet, f.side, f.mint, order, f.amount, f.tables)

    @Test
    fun realOrdersPassTheStaticChecks() {
        passing.forEach { (name, router) ->
            val f = JupiterFixture(name)
            assertEquals(FIXTURE_WALLET, f.wallet)
            val check = static(f)
            assertEquals(name, listOf(router), check.routers)
            assertTrue(name, check.maxFeeLamports < PreSignCheck.MAX_FEE_LAMPORTS)
        }
    }

    @Test
    fun realOrdersPassTheSimulation() = runTest {
        passing.forEach { (name, _) ->
            val f = JupiterFixture(name)
            val check = TxGuard(f.chain()).inspect(f.transaction, wallet, f.side, f.mint, f.order, f.amount)
            assertEquals(name, SimulationStatus.VERIFIED, check.simulation)
            assertTrue(name, check.minOutVerified)
            assertTrue(name, check.summary("TOKEN").startsWith("Simulated on Solana"))
        }
    }

    @Test
    fun simulationWatchesTheWalletsAccountsOnly() = runTest {
        val f = JupiterFixture("buy_metis_wif")
        val chain = f.chain()
        TxGuard(chain).inspect(f.transaction, wallet, f.side, f.mint, f.order, f.amount)
        val watched = chain.simulated.single()
        assertTrue(FIXTURE_WALLET in watched)
        assertTrue("wSOL account", "umiAsegEDQeKMAfqPhqNxxYDsXo8fuhQy7HHE7viKud" in watched)
        assertTrue("WIF account", "EdhM4qGK29P2X1GsRYZtF8E5v9rkd52NRXEh1d8BzUc8" in watched)
        // Pool accounts are not the wallet's: not requested.
        assertTrue(watched.size < f.pre.size)
    }

    @Test
    fun realBuyBalanceChanges() {
        // wallet + its wSOL account (closed, unwrapped back to the wallet) lose 0.01 SOL + fees; WIF arrives.
        val f = JupiterFixture("buy_metis_wif")
        val b = SimulationCheck.evaluate(
            f.side, FIXTURE_WALLET, f.mint, f.amount.toBigInteger(), f.order.minOutAmount!!.toBigInteger(), f.pre, f.post, f.simulationErr,
        )
        assertTrue(b.solDelta < BigInteger.valueOf(-10_000_000))
        assertTrue(b.solDelta > BigInteger.valueOf(-10_100_000))
        assertTrue(b.tokenDeltas.getValue(f.mint) >= f.order.minOutAmount!!.toBigInteger())
    }

    @Test
    fun realSellBalanceChanges() {
        val f = JupiterFixture("sell_metis_jup")
        val b = SimulationCheck.evaluate(
            f.side, FIXTURE_WALLET, f.mint, f.amount.toBigInteger(), f.order.minOutAmount!!.toBigInteger(), f.pre, f.post, f.simulationErr,
        )
        assertEquals(BigInteger(f.amount).negate(), b.tokenDeltas.getValue(f.mint))
        assertTrue(b.solDelta > BigInteger.ZERO)
    }

    @Test
    fun aRealOrderThatWouldFailIsRefused() = runTest {
        // Recorded while the price moved: the dry run hit Jupiter's slippage limit (custom error 6001).
        val f = JupiterFixture("buy_metis_pump_sim_fails")
        static(f) // statically fine
        val e = assertThrowsTrade { TxGuard(f.chain()).inspect(f.transaction, wallet, f.side, f.mint, f.order, f.amount) }
        assertTrue(e.message!!, e.message!!.contains("would fail"))
        assertTrue(e.message!!.contains("6001"))
    }

    @Test
    fun aBackendPromisingMoreThanTheTransactionDeliversIsRefused() = runTest {
        val f = JupiterFixture("buy_metis_wif")
        val inflated = f.order.copy(minOutAmount = (f.order.minOutAmount!!.toBigInteger() * BigInteger.TEN).toString(), minOutAmountUi = null)
        val e = assertThrowsTrade { TxGuard(f.chain()).inspect(f.transaction, wallet, f.side, f.mint, inflated, f.amount) }
        assertTrue(e.message!!.contains("less of the token"))
    }

    @Test
    fun aRealOrderForAnotherAmountIsRefused() = runTest {
        val f = JupiterFixture("buy_dflow_pengu")
        // The user chose 0.005 SOL: the transaction spends 0.01, and the order says so.
        assertThrowsTrade { TxGuard(f.chain()).inspect(f.transaction, wallet, f.side, f.mint, f.order, "5000000") }
        // Without the order's own fields, the simulation catches the overspend: the RFQ order spends
        // 5 SOL; a user who chose 1 SOL is stopped. (Overspends within the fee allowance would pass.)
        val rfq = JupiterFixture("buy_jupiterz_jup")
        val bare = rfq.order.copy(inputMint = null, outputMint = null, inAmount = null)
        val e = assertThrowsTrade { TxGuard(rfq.chain()).inspect(rfq.transaction, wallet, rfq.side, rfq.mint, bare, "1000000000") }
        assertTrue(e.message!!, e.message!!.contains("more than the"))
    }

    @Test
    fun realOrderForAnotherWalletIsRefused() {
        val f = JupiterFixture("buy_metis_wif")
        assertThrowsTrade { PreSignCheck.check(f.transaction, Base58.decode(WALLET), f.side, f.mint, f.order, f.amount, f.tables) }
    }

    @Test
    fun realOrderWithoutSimulationSaysSo() = runTest {
        val f = JupiterFixture("buy_okx_pengu")
        val check = TxGuard(f.chain(simulationAvailable = false)).inspect(f.transaction, wallet, f.side, f.mint, f.order, f.amount)
        assertEquals(SimulationStatus.UNAVAILABLE, check.simulation)
        assertEquals("Basic checks passed; simulation unavailable", check.summary("PENGU"))
        // ...and with neither the order's fields nor a simulation, it is refused.
        val bare = f.order.copy(inputMint = null, outputMint = null, inAmount = null)
        val e = assertThrowsTrade {
            TxGuard(f.chain(simulationAvailable = false)).inspect(f.transaction, wallet, f.side, f.mint, bare, f.amount)
        }
        assertTrue(e.message!!.contains("doesn't say what it swaps"))
    }

    @Test
    fun jupiterZNeedsJupiterToBroadcast() {
        val f = JupiterFixture("buy_jupiterz_jup")
        val check = static(f)
        assertEquals(2, check.requiredSignatures)
        assertEquals(1, check.walletSlot)
        assertFalse(check.feePayerIsWallet)
        assertEquals(Broadcast.JUPITER, BroadcastPlan.decide(true, true, f.order.router, check))
        val e = assertThrowsTrade { BroadcastPlan.decide(false, true, f.order.router, check) }
        assertEquals(TradeErrorKind.CANT_SIGN_SWAPS, e.kind)
    }

    @Test
    fun aggregatorRoutesCanBeSentByTheWallet() {
        listOf("buy_metis_wif", "buy_dflow_pengu", "buy_okx_pengu", "sell_metis_jup").forEach { name ->
            val f = JupiterFixture(name)
            assertEquals(name, Broadcast.WALLET, BroadcastPlan.decide(false, true, f.order.router, static(f)))
        }
    }

    @Test
    fun lookupTablesParse() {
        val f = JupiterFixture("buy_metis_wif")
        f.tables.values.forEach { assertTrue(it.isNotEmpty()) }
        assertThrowsIllegal { AddressLookupTable.parse(AccountState(1, Programs.SYSTEM, ByteArray(88))) }
        assertThrowsIllegal { AddressLookupTable.parse(AccountState(1, Programs.ADDRESS_LOOKUP_TABLE, ByteArray(57))) }
    }

    private fun assertThrowsIllegal(block: () -> Unit) {
        try {
            block()
        } catch (_: IllegalArgumentException) {
            return
        }
        fail("expected IllegalArgumentException")
    }
}
