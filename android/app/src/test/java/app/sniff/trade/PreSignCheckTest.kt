package app.sniff.trade

import app.sniff.core.model.SwapOrderResponse
import app.sniff.trade.TestTx.BONK_KEY
import app.sniff.trade.TestTx.OTHER_KEY
import app.sniff.trade.TestTx.WALLET_KEY
import app.sniff.trade.TestTx.WSOL_KEY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreSignCheckTest {
    private val order = SwapOrderResponse(
        requestId = "r",
        transaction = "",
        lastValidBlockHeight = "100",
        inLamports = "10000000",
        outAmount = "1",
        outAmountUi = "1",
        feeBps = 0,
        router = "iris",
    )

    private fun buy(tx: ByteArray, o: SwapOrderResponse = order, wallet: ByteArray = WALLET_KEY) =
        PreSignCheck.check(tx, wallet, SwapSide.BUY, BONK, o, "10000000")

    private fun refused(block: () -> Unit): TradeException {
        val e = assertThrowsTrade(block)
        assertEquals(TradeErrorKind.FAILED, e.kind)
        assertEquals(PreSignCheck.TITLE, e.title)
        assertTrue(e.message!!, e.message!!.contains("Sniff didn't open your wallet"))
        return e
    }

    @Test
    fun decodesV0MessageWithLookupTables() {
        val tx = TestTx.build(signers = listOf(WALLET_KEY, OTHER_KEY), lookupTables = 2)
        val m = SolanaMessage.decode(SolanaTransaction.messageOf(tx))
        assertEquals(0, m.version)
        assertEquals(2, m.numRequiredSignatures)
        assertEquals(4, m.staticKeys.size)
        assertTrue(m.feePayer.contentEquals(WALLET_KEY))
        assertEquals(2, m.lookups.size)
        assertEquals(4, m.lookupAccountCount)
        assertEquals(1, m.instructions.size)
    }

    @Test
    fun decodesLegacyMessage() {
        val m = SolanaMessage.decode(SolanaTransaction.messageOf(TestTx.build(versioned = false)))
        assertNull(m.version)
        assertTrue(m.lookups.isEmpty())
        assertTrue(m.hasStaticKey(BONK_KEY))
    }

    @Test
    fun walletPaysAndMintIsVisible() {
        val check = buy(TestTx.build())
        assertTrue(check.feePayerIsWallet)
        assertEquals(0, check.walletSlot)
        assertEquals(MintCheck.SEEN, check.mint)
        assertEquals("Checked: pays from your wallet, buys BONK", check.summary("BONK"))
    }

    @Test
    fun legacyTransactionPasses() {
        assertEquals(MintCheck.SEEN, buy(TestTx.build(versioned = false)).mint)
    }

    @Test
    fun mintOnlyReachableThroughLookupTableIsNotVerifiable() {
        val check = buy(TestTx.build(accounts = listOf(OTHER_KEY), lookupTables = 1))
        assertEquals(MintCheck.NOT_VERIFIABLE, check.mint)
        assertEquals(
            "Checked: pays from your wallet, BONK is in a lookup table, not checked on this device",
            check.summary("BONK"),
        )
    }

    @Test
    fun mintMissingWithoutLookupTablesIsRefused() {
        refused { buy(TestTx.build(accounts = listOf(OTHER_KEY), lookupTables = 0)) }
        refused { buy(TestTx.build(accounts = listOf(OTHER_KEY), versioned = false)) }
    }

    @Test
    fun transactionForAnotherWalletIsRefused() {
        val e = refused { buy(TestTx.build(signers = listOf(OTHER_KEY))) }
        assertTrue(e.message!!.startsWith("This transaction isn't for your connected wallet."))
    }

    @Test
    fun walletAsSecondSignerIsAcceptedAndSaysWhoPaysTheFee() {
        // Jupiter Z / gasless routes: someone else pays the network fee and signs at /execute.
        val check = buy(TestTx.build(signers = listOf(OTHER_KEY, WALLET_KEY)))
        assertFalse(check.feePayerIsWallet)
        assertEquals(1, check.walletSlot)
        assertEquals(2, check.requiredSignatures)
        assertTrue(check.summary("BONK").startsWith("Checked: signed by your wallet, network fee paid by the route"))
    }

    @Test
    fun signatureSlotsMustMatchTheHeader() {
        refused { buy(TestTx.build(slots = 2)) }
    }

    @Test
    fun brokenBytesAreRefused() {
        refused { buy(byteArrayOf(1, 2, 3)) }
        refused { buy(TestTx.build() + byteArrayOf(0)) } // trailing byte
        refused { buy(ByteArray(0)) }
    }

    @Test
    fun orderForAnotherTokenIsRefused() {
        refused { buy(TestTx.build(), order.copy(outputMint = PreSignCheck.WSOL_MINT)) }
        refused { buy(TestTx.build(), order.copy(inputMint = BONK)) }
    }

    @Test
    fun orderSpendingAnotherAmountIsRefused() {
        val e = refused { buy(TestTx.build(), order.copy(inAmount = "20000000")) }
        assertTrue(e.message!!.contains("different amount"))
    }

    @Test
    fun matchingV11OrderFieldsPass() {
        val o = order.copy(inputMint = PreSignCheck.WSOL_MINT, outputMint = BONK, inAmount = "10000000")
        assertEquals(MintCheck.SEEN, buy(TestTx.build(), o).mint)
    }

    @Test
    fun sellChecksTheInputSide() {
        val o = order.copy(inputMint = BONK, outputMint = PreSignCheck.WSOL_MINT, inAmount = "5000")
        val tx = TestTx.build(accounts = listOf(BONK_KEY, WSOL_KEY))
        val check = PreSignCheck.check(tx, WALLET_KEY, SwapSide.SELL, BONK, o, "5000")
        assertEquals("Checked: pays from your wallet, sells BONK", check.summary("BONK"))
        refused { PreSignCheck.check(tx, WALLET_KEY, SwapSide.SELL, BONK, o.copy(inputMint = PreSignCheck.WSOL_MINT, outputMint = BONK), "5000") }
        refused { PreSignCheck.check(tx, WALLET_KEY, SwapSide.SELL, BONK, o, "4999") }
    }

    @Test
    fun signedMayOnlyFillTheWalletSlot() {
        val tx = TestTx.build(signers = listOf(OTHER_KEY, WALLET_KEY))
        PreSignCheck.verifySigned(tx, TestTx.sign(tx, slot = 1), walletSlot = 1)
        assertThrowsTrade { PreSignCheck.verifySigned(tx, TestTx.sign(tx, slot = 0), walletSlot = 1) }
        assertThrowsTrade { PreSignCheck.verifySigned(tx, TestTx.sign(TestTx.sign(tx, 0), 1), walletSlot = 1) }
        assertThrowsTrade { PreSignCheck.verifySigned(tx, tx, walletSlot = 1) }
        val changedMessage = TestTx.sign(tx, 1).also { it[it.size - 1] = 42 }
        assertThrowsTrade { PreSignCheck.verifySigned(tx, changedMessage, walletSlot = 1) }
    }
}
