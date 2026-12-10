package app.sniff.trade

import app.sniff.core.model.SwapOrderResponse
import app.sniff.trade.TestTx.ATA_KEY
import app.sniff.trade.TestTx.ATTACKER_KEY
import app.sniff.trade.TestTx.BONK_KEY
import app.sniff.trade.TestTx.COMPUTE_KEY
import app.sniff.trade.TestTx.Ix
import app.sniff.trade.TestTx.OTHER_KEY
import app.sniff.trade.TestTx.SYSTEM_KEY
import app.sniff.trade.TestTx.TOKEN_KEY
import app.sniff.trade.TestTx.WALLET_KEY
import app.sniff.trade.TestTx.WALLET_WSOL_ATA
import app.sniff.trade.TestTx.WSOL_KEY
import app.sniff.trade.TestTx.u32le
import app.sniff.trade.TestTx.u64le
import com.funkatronics.encoders.Base58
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
        router = "metis",
    )

    private fun buy(
        tx: ByteArray,
        o: SwapOrderResponse = order,
        wallet: ByteArray = WALLET_KEY,
        tables: Map<String, List<ByteArray>> = TestTx.tables(2),
    ) = PreSignCheck.check(tx, wallet, SwapSide.BUY, BONK, o, "10000000", tables)

    private fun refused(block: () -> Unit): TradeException {
        val e = assertThrowsTrade(block)
        assertEquals(TradeErrorKind.FAILED, e.kind)
        assertEquals(PreSignCheck.TITLE, e.title)
        assertTrue(e.message!!, e.message!!.contains("Sniff didn't open your wallet"))
        return e
    }

    /** A transaction: wallet signs, [accounts] writable, then [programs], running [ixs] and the default router call. */
    private fun txWith(accounts: List<ByteArray>, programs: List<ByteArray>, vararg ixs: Ix, lookupTables: Int = 1): ByteArray {
        val router = Ix(TestTx.PROGRAM_KEY, listOf(0, 1), byteArrayOf(1))
        return TestTx.build(
            accounts = listOf(BONK_KEY) + accounts,
            programs = listOf(TestTx.PROGRAM_KEY) + programs,
            instructions = ixs.toList() + router,
            lookupTables = lookupTables,
        )
    }

    private fun systemTransfer(lamports: Long) = byteArrayOf(2, 0, 0, 0) + u64le(lamports)

    // ---------------------------------------------------------------- decoding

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
        // Static: 2 signers + BONK writable, program read-only; then 2 writable and 2 read-only from tables.
        assertEquals(listOf(true, true, true, false, true, true, false, false), (0 until 8).map(m::isWritable))
        val keys = m.resolveKeys(TestTx.tables(2))
        assertEquals(8, keys.size)
        assertTrue(keys[4].contentEquals(TestTx.defaultEntries(0)[0]))
        assertTrue(keys[5].contentEquals(TestTx.defaultEntries(1)[0]))
        assertTrue(keys[6].contentEquals(TestTx.defaultEntries(0)[1]))
    }

    @Test
    fun decodesLegacyMessage() {
        val m = SolanaMessage.decode(SolanaTransaction.messageOf(TestTx.build(versioned = false)))
        assertNull(m.version)
        assertTrue(m.lookups.isEmpty())
        assertTrue(m.hasStaticKey(BONK_KEY))
    }

    @Test
    fun brokenBytesAreRefused() {
        refused { buy(byteArrayOf(1, 2, 3)) }
        refused { buy(TestTx.build() + byteArrayOf(0)) } // trailing byte
        refused { buy(ByteArray(0)) }
    }

    @Test
    fun signatureSlotsMustMatchTheHeader() {
        refused { buy(TestTx.build(slots = 2)) }
    }

    // ---------------------------------------------------------------- signer, order, mint

    @Test
    fun walletPaysAndMintIsVisible() {
        val check = buy(TestTx.build())
        assertTrue(check.feePayerIsWallet)
        assertEquals(0, check.walletSlot)
        assertEquals(listOf("Jupiter"), check.routers)
        assertEquals(SimulationStatus.NOT_RUN, check.simulation)
        assertEquals(TxCheck.BASIC_ONLY, check.summary("BONK"))
    }

    @Test
    fun legacyTransactionPasses() {
        assertEquals(0, buy(TestTx.build(versioned = false)).walletSlot)
    }

    @Test
    fun mintOnlyInALookupTableIsFoundOnceTheTableIsRead() {
        val tx = TestTx.build(accounts = listOf(OTHER_KEY), lookupTables = 1)
        val withMint = TestTx.tables(1) { listOf(OTHER_KEY, BONK_KEY) }
        assertEquals(0, buy(tx, tables = withMint).walletSlot)
        // The old check let any lookup table through; now the resolved accounts must hold the mint.
        val e = refused { buy(tx, tables = TestTx.tables(1)) }
        assertTrue(e.message!!.contains("doesn't touch the token"))
    }

    @Test
    fun unreadLookupTablesAreRefused() {
        val e = refused { buy(TestTx.build(lookupTables = 1), tables = emptyMap()) }
        assertTrue(e.message!!.contains("address tables"))
        refused { buy(TestTx.build(lookupTables = 1), tables = TestTx.tables(1) { listOf(BONK_KEY) }) } // index 1 missing
    }

    @Test
    fun mintMissingIsRefused() {
        refused { buy(TestTx.build(accounts = listOf(OTHER_KEY), lookupTables = 0)) }
        refused { buy(TestTx.build(accounts = listOf(OTHER_KEY), versioned = false)) }
    }

    @Test
    fun transactionForAnotherWalletIsRefused() {
        val e = refused { buy(TestTx.build(signers = listOf(OTHER_KEY))) }
        assertTrue(e.message!!.startsWith("This transaction isn't for your connected wallet."))
    }

    @Test
    fun walletAsSecondSignerIsAccepted() {
        // Jupiter Z / gasless routes: someone else pays the network fee and signs at /execute.
        val check = buy(TestTx.build(signers = listOf(OTHER_KEY, WALLET_KEY)))
        assertFalse(check.feePayerIsWallet)
        assertEquals(1, check.walletSlot)
        assertEquals(2, check.requiredSignatures)
        assertEquals(0L, check.maxFeeLamports)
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
    fun matchingOrderFieldsPass() {
        val o = order.copy(inputMint = PreSignCheck.WSOL_MINT, outputMint = BONK, inAmount = "10000000")
        assertEquals(0, buy(TestTx.build(), o).walletSlot)
    }

    @Test
    fun sellChecksTheInputSide() {
        val o = order.copy(inputMint = BONK, outputMint = PreSignCheck.WSOL_MINT, inAmount = "5000")
        val tx = TestTx.build(accounts = listOf(BONK_KEY, WSOL_KEY))
        val tables = TestTx.tables()
        assertEquals(SwapSide.SELL, PreSignCheck.check(tx, WALLET_KEY, SwapSide.SELL, BONK, o, "5000", tables).side)
        refused { PreSignCheck.check(tx, WALLET_KEY, SwapSide.SELL, BONK, o.copy(inputMint = PreSignCheck.WSOL_MINT, outputMint = BONK), "5000", tables) }
        refused { PreSignCheck.check(tx, WALLET_KEY, SwapSide.SELL, BONK, o, "4999", tables) }
    }

    // ---------------------------------------------------------------- programs

    @Test
    fun unknownProgramIsRefused() {
        val drainer = ByteArray(32) { 99 }
        val e = refused { buy(TestTx.build(programs = listOf(drainer))) }
        assertTrue(e.message!!.contains("program Sniff doesn't recognise"))
    }

    @Test
    fun unknownProgramNextToJupiterIsRefused() {
        val drainer = ByteArray(32) { 99 }
        refused { buy(txWith(emptyList(), listOf(drainer), Ix(drainer, listOf(0), byteArrayOf(0)))) }
    }

    @Test
    fun everyAllowedProgramIsKnown() {
        listOf(Programs.JUPITER_V6, Programs.JUPITER_ORDER_ENGINE, Programs.DFLOW, Programs.OKX_ROUTER, Programs.MEMO).forEach { p ->
            assertEquals(0, buy(TestTx.build(programs = listOf(Base58.decode(p)))).walletSlot)
        }
    }

    // ---------------------------------------------------------------- System

    @Test
    fun walletMayFundItsOwnWrappedSolAccount() {
        // keys: 0 wallet, 1 BONK, 2 wSOL ATA, 3 router, 4 System
        val tx = txWith(listOf(WALLET_WSOL_ATA), listOf(SYSTEM_KEY), Ix(SYSTEM_KEY, listOf(0, 2), systemTransfer(10_000_000)))
        assertEquals(0, buy(tx).walletSlot)
    }

    @Test
    fun extraSystemTransferFromTheWalletIsRefused() {
        val tx = txWith(listOf(ATTACKER_KEY), listOf(SYSTEM_KEY), Ix(SYSTEM_KEY, listOf(0, 2), systemTransfer(1)))
        val e = refused { buy(tx) }
        assertTrue(e.message!!.contains("move SOL from your wallet"))
    }

    @Test
    fun transferToAnAccountHiddenInALookupTableIsRefusedOnceResolved() {
        // keys: 0 wallet, 1 BONK, 2 router, 3 System, then table entries: 4 writable, 5 read-only.
        val tx = txWith(emptyList(), listOf(SYSTEM_KEY), Ix(SYSTEM_KEY, listOf(0, 4), systemTransfer(5_000_000_000)))
        refused { buy(tx, tables = TestTx.tables(1) { listOf(ATTACKER_KEY, OTHER_KEY) }) }
        // The same shape to the wallet's own wSOL account, loaded from a table, passes.
        assertEquals(0, buy(tx, tables = TestTx.tables(1) { listOf(WALLET_WSOL_ATA, OTHER_KEY) }).walletSlot)
    }

    @Test
    fun systemAssignOfTheWalletIsRefused() {
        val assign = byteArrayOf(1, 0, 0, 0) + ATTACKER_KEY
        refused { buy(txWith(emptyList(), listOf(SYSTEM_KEY), Ix(SYSTEM_KEY, listOf(0), assign))) }
    }

    @Test
    fun systemCallsThatDontTouchTheWalletPass() {
        val tx = txWith(listOf(OTHER_KEY, ATTACKER_KEY), listOf(SYSTEM_KEY), Ix(SYSTEM_KEY, listOf(2, 3), systemTransfer(1)))
        assertEquals(0, buy(tx).walletSlot)
    }

    // ---------------------------------------------------------------- Token

    @Test
    fun tokenApprovalIsRefusedOnAnyAccount() {
        // keys: 0 wallet, 1 BONK, 2 token account, 3 delegate, 4 router, 5 Token
        val accounts = listOf(OTHER_KEY, ATTACKER_KEY)
        refused { buy(txWith(accounts, listOf(TOKEN_KEY), Ix(TOKEN_KEY, listOf(2, 3, 0), byteArrayOf(4) + u64le(1)))) }
        refused { buy(txWith(accounts, listOf(TOKEN_KEY), Ix(TOKEN_KEY, listOf(2, 1, 3, 0), byteArrayOf(13) + u64le(1) + 5.toByte()))) }
        // Even when the wallet isn't the authority named.
        refused { buy(txWith(accounts, listOf(TOKEN_KEY), Ix(TOKEN_KEY, listOf(2, 3, 3), byteArrayOf(4) + u64le(1)))) }
    }

    @Test
    fun tokenSetAuthorityIsRefused() {
        val setOwner = byteArrayOf(6, 2, 1) + ATTACKER_KEY
        val e = refused { buy(txWith(listOf(OTHER_KEY), listOf(TOKEN_KEY), Ix(TOKEN_KEY, listOf(2, 0), setOwner))) }
        assertTrue(e.message!!.contains("change who controls"))
    }

    @Test
    fun closeAccountMustRefundTheWallet() {
        val accounts = listOf(WALLET_WSOL_ATA, ATTACKER_KEY)
        // keys: 0 wallet, 1 BONK, 2 wSOL ATA, 3 attacker, 4 router, 5 Token
        refused { buy(txWith(accounts, listOf(TOKEN_KEY), Ix(TOKEN_KEY, listOf(2, 3, 0), byteArrayOf(9)))) }
        assertEquals(0, buy(txWith(accounts, listOf(TOKEN_KEY), Ix(TOKEN_KEY, listOf(2, 0, 0), byteArrayOf(9)))).walletSlot)
    }

    @Test
    fun syncNativeAndRevokePass() {
        val tx = txWith(
            listOf(WALLET_WSOL_ATA),
            listOf(TOKEN_KEY),
            Ix(TOKEN_KEY, listOf(2), byteArrayOf(17)),
            Ix(TOKEN_KEY, listOf(2, 0), byteArrayOf(5)),
        )
        assertEquals(0, buy(tx).walletSlot)
    }

    @Test
    fun walletSignedTokenTransferIsRefused() {
        val accounts = listOf(OTHER_KEY, ATTACKER_KEY)
        refused { buy(txWith(accounts, listOf(TOKEN_KEY), Ix(TOKEN_KEY, listOf(2, 3, 0), byteArrayOf(3) + u64le(1)))) }
        refused { buy(txWith(accounts, listOf(TOKEN_KEY), Ix(TOKEN_KEY, listOf(2, 1, 3, 0), byteArrayOf(12) + u64le(1) + 5.toByte()))) }
        refused { buy(txWith(accounts, listOf(TOKEN_KEY), Ix(TOKEN_KEY, listOf(2, 1, 0), byteArrayOf(8) + u64le(1)))) }
    }

    @Test
    fun unexpectedTokenInstructionNamingTheWalletIsRefused() {
        refused { buy(txWith(listOf(OTHER_KEY), listOf(TOKEN_KEY), Ix(TOKEN_KEY, listOf(2, 1, 0), byteArrayOf(10)))) } // FreezeAccount
        refused { buy(txWith(listOf(OTHER_KEY), listOf(TOKEN_KEY), Ix(TOKEN_KEY, listOf(2), ByteArray(0)))) } // empty data
    }

    // ---------------------------------------------------------------- Associated Token

    @Test
    fun associatedAccountPaidByTheWalletMustBeTheWallets() {
        // keys: 0 wallet, 1 BONK, 2 new ATA, 3 attacker, 4 router, 5 ATA program, 6 System, 7 Token
        val programs = listOf(ATA_KEY, SYSTEM_KEY, TOKEN_KEY)
        val accounts = listOf(OTHER_KEY, ATTACKER_KEY)
        assertEquals(0, buy(txWith(accounts, programs, Ix(ATA_KEY, listOf(0, 2, 0, 1, 6, 7), byteArrayOf(1)))).walletSlot)
        refused { buy(txWith(accounts, programs, Ix(ATA_KEY, listOf(0, 2, 3, 1, 6, 7), byteArrayOf(1)))) }
        refused { buy(txWith(accounts, programs, Ix(ATA_KEY, listOf(0, 2, 0, 1, 6, 7), byteArrayOf(2)))) } // RecoverNested
    }

    // ---------------------------------------------------------------- fees

    @Test
    fun networkFeeIsBoundedFromComputeBudget() {
        // 200_000 units at 50_000 micro-lamports = 10_000 lamports priority + 5_000 base.
        val ok = txWith(
            emptyList(),
            listOf(COMPUTE_KEY),
            Ix(COMPUTE_KEY, emptyList(), byteArrayOf(2) + u32le(200_000)),
            Ix(COMPUTE_KEY, emptyList(), byteArrayOf(3) + u64le(50_000)),
        )
        assertEquals(15_000L, buy(ok).maxFeeLamports)
        // 1.4M units at 10 lamports each = 14 SOL of priority fee.
        val greedy = txWith(
            emptyList(),
            listOf(COMPUTE_KEY),
            Ix(COMPUTE_KEY, emptyList(), byteArrayOf(2) + u32le(1_400_000)),
            Ix(COMPUTE_KEY, emptyList(), byteArrayOf(3) + u64le(10_000_000)),
        )
        val e = refused { buy(greedy) }
        assertTrue(e.message!!.contains("network fee"))
    }

    // ---------------------------------------------------------------- after signing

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

    // ---------------------------------------------------------------- keys

    @Test
    fun associatedTokenAddressMatchesMainnet() {
        // A public exchange wallet's wSOL account, as seen in a recorded Jupiter order.
        val owner = Base58.decode(FIXTURE_WALLET)
        assertEquals("umiAsegEDQeKMAfqPhqNxxYDsXo8fuhQy7HHE7viKud", Pda.associatedTokenAccount(owner, WSOL_KEY).toBase58())
        assertEquals(
            "6xAckK4UWmaX4CKu27oPzHLxMKzaDMj73WA9xKpqSFQ1",
            Pda.associatedTokenAccount(owner, BONK_KEY).toBase58(),
        )
    }

    @Test
    fun curveCheck() {
        assertTrue(Ed25519.isOnCurve(WALLET_KEY)) // a real wallet key is a curve point
        assertFalse(Ed25519.isOnCurve(Base58.decode("umiAsegEDQeKMAfqPhqNxxYDsXo8fuhQy7HHE7viKud"))) // a PDA is not
    }
}
