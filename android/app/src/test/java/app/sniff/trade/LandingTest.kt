package app.sniff.trade

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class LandingTest {
    private val sig = "5sig"

    private fun watcher(statuses: List<SignatureStatus?>, heights: List<Long> = listOf(10L)): LandingWatcher {
        var s = 0
        var h = 0
        return LandingWatcher(
            statuses = { statuses[minOf(s++, statuses.lastIndex)] },
            heights = { heights[minOf(h++, heights.lastIndex)] },
        )
    }

    @Test
    fun confirmedIsLanded() = runTest {
        val w = watcher(listOf(null, SignatureStatus("processed", null), SignatureStatus("confirmed", null)))
        assertEquals(Landing.Landed(sig), w.await(sig, lastValidBlockHeight = 100))
    }

    @Test
    fun onChainErrorIsFailed() = runTest {
        val w = watcher(listOf(SignatureStatus("confirmed", """{"InstructionError":[2,{"Custom":6001}]}""")))
        assertEquals(Landing.FailedOnChain(sig, """{"InstructionError":[2,{"Custom":6001}]}"""), w.await(sig, 100))
    }

    @Test
    fun unseenPastLastValidBlockHeightIsNotLanded() = runTest {
        val w = watcher(listOf(null), heights = listOf(90, 99, 100, 101))
        assertEquals(Landing.NotLanded(sig), w.await(sig, 100))
    }

    @Test
    fun landedJustBeforeExpiryIsStillLanded() = runTest {
        // Not seen, height passes expiry, the final look finds it.
        val w = watcher(listOf(null, SignatureStatus("finalized", null)), heights = listOf(101))
        assertEquals(Landing.Landed(sig), w.await(sig, 100))
    }

    @Test
    fun noExpiryKnownEndsUnknown() = runTest {
        assertEquals(Landing.Unknown(sig), watcher(listOf(null)).await(sig, lastValidBlockHeight = null))
    }

    @Test
    fun rpcFailuresEndUnknownNotWrong() = runTest {
        val w = LandingWatcher(statuses = { throw IOException("429") }, heights = { throw IOException("429") })
        assertEquals(Landing.Unknown(sig), w.await(sig, 100))
    }
}

class BroadcastPlanTest {
    private val single = TxCheck(SwapSide.BUY, feePayerIsWallet = true, walletSlot = 0, requiredSignatures = 1)
    private val coSigned = TxCheck(SwapSide.BUY, feePayerIsWallet = false, walletSlot = 1, requiredSignatures = 2)

    @Test
    fun signOnlyWalletsAlwaysGoThroughJupiter() {
        assertEquals(Broadcast.JUPITER, BroadcastPlan.decide(true, false, "metis", single))
        assertEquals(Broadcast.JUPITER, BroadcastPlan.decide(true, true, "jupiterz", coSigned))
    }

    @Test
    fun sendOnlyWalletsSendSingleSignerAggregatorRoutes() {
        listOf("metis", "dflow", "okx", "iris").forEach {
            assertEquals(it, Broadcast.WALLET, BroadcastPlan.decide(false, true, it, single))
        }
    }

    @Test
    fun sendOnlyWalletsCantTakeCoSignedRoutes() {
        val rfq = assertThrowsTrade { BroadcastPlan.decide(false, true, "jupiterz", single) }
        assertEquals(TradeErrorKind.CANT_SIGN_SWAPS, rfq.kind)
        assertEquals("This route needs another wallet", rfq.title)
        // Gasless: Jupiter's payer signs slot 0.
        assertThrowsTrade { BroadcastPlan.decide(false, true, "metis", coSigned) }
    }

    @Test
    fun walletsThatCanDoNeitherAreRefused() {
        val e = assertThrowsTrade { BroadcastPlan.decide(false, false, "metis", single) }
        assertEquals(TradeErrorKind.CANT_SIGN_SWAPS, e.kind)
    }
}
