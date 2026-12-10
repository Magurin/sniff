package app.sniff.watch

import app.sniff.core.model.Depth
import app.sniff.core.model.Severity
import app.sniff.core.model.SignalIds
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.WalletToken
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchlistStoreTest {

    private var now = 1_000L
    private val store = WatchlistStore(memoryStore(), clock = { now })

    @Test
    fun watchAddsOnceNewestFirst() = runBlocking {
        assertTrue(store.watch("A", symbol = "AAA"))
        now = 2_000
        assertTrue(store.watch("B"))
        assertFalse(store.watch("A", symbol = "other"))
        val items = store.items.first()
        assertEquals(listOf("B", "A"), items.map { it.mint })
        assertEquals("AAA", items[1].symbol)
        assertEquals(1_000L, items[1].addedAt)
        assertNull(items[1].lastCheckedAt)
        assertTrue(store.isWatched("A").first())
        assertFalse(store.isWatched("C").first())
    }

    @Test
    fun watchVerdictSeedsTheBaseline() = runBlocking {
        val v = verdict(VerdictLevel.CAUTION, signal(SignalIds.TOP10_SHARE, Severity.DANGER), signal(SignalIds.LIQUIDITY, Severity.WARN), depth = Depth.FULL, mint = "M")
        store.watch(v)
        val t = store.current().single()
        assertEquals("M", t.mint)
        assertEquals("WIF", t.symbol)
        assertEquals(VerdictLevel.CAUTION, t.level)
        assertEquals(listOf(SignalIds.TOP10_SHARE), t.dangerSignalIds)
        assertEquals(listOf(SignalIds.LIQUIDITY), t.warnSignalIds)
        assertEquals(Depth.FULL, t.lastDepth)
        assertEquals(now, t.lastCheckedAt)
        assertNotNull(t.snapshot)
    }

    @Test
    fun removeRestoreAndMarkSeen() = runBlocking {
        store.watch("A")
        now = 2_000
        store.watch("B")
        store.update("A") { it.copy(change = WatchChange(VerdictLevel.CAUTION, VerdictLevel.DANGER, true, at = 5)) }

        val removed = store.remove("A")
        assertEquals("A", removed?.mint)
        assertEquals(listOf("B"), store.current().map { it.mint })
        assertNull(store.remove("missing"))

        store.restore(removed!!)
        assertEquals(listOf("B", "A"), store.current().map { it.mint })
        assertNotNull(store.current().last().change)

        store.markSeen("A")
        assertNull(store.current().last().change)
    }

    @Test
    fun updateMissingReturnsNull() = runBlocking {
        assertNull(store.update("nope") { it })
    }

    @Test
    fun watchAllSkipsKnownAndDuplicates() = runBlocking {
        store.watch("A")
        val tokens = listOf(walletToken("A"), walletToken("B", VerdictLevel.DANGER), walletToken("B"), walletToken("C", VerdictLevel.CAUTION))
        assertEquals(WatchAllResult(added = 2, leftOut = 0), store.watchAll(tokens))
        val items = store.current()
        assertEquals(setOf("A", "B", "C"), items.map { it.mint }.toSet())
        val b = items.first { it.mint == "B" }
        assertEquals(VerdictLevel.DANGER, b.level)
        // A list level is display-only: the first check still records a baseline without alerting.
        assertNull(b.snapshot)
    }

    @Test
    fun addsStopAtTheCapWithAClearMessage() = runBlocking {
        repeat(WatchlistStore.MAX_WATCHED - 1) { assertTrue(store.watch("M$it")) }
        assertEquals(WatchAdd.ADDED, store.tryWatch(verdict(VerdictLevel.CAUTION, mint = "LAST")))
        assertEquals(WatchlistStore.MAX_WATCHED, store.current().size)

        // Full: nothing is added, whichever way.
        assertEquals(WatchAdd.FULL, store.tryWatch(verdict(VerdictLevel.CAUTION, mint = "ONE_MORE")))
        assertFalse(store.watch("ONE_MORE"))
        assertFalse(store.watch(verdict(VerdictLevel.DANGER, mint = "ONE_MORE")))
        assertEquals(WatchAdd.ALREADY_WATCHED, store.tryWatch(verdict(VerdictLevel.CAUTION, mint = "LAST")))
        assertEquals(WatchAllResult(added = 0, leftOut = 2), store.watchAll(listOf(walletToken("X"), walletToken("Y"), walletToken("M0"))))
        assertEquals(WatchlistStore.MAX_WATCHED, store.current().size)

        assertTrue(WatchAddMessages.single(WatchAdd.FULL, "WIF").contains("full (50 tokens)"))
        assertTrue(WatchAddMessages.afterBuy(WatchAdd.FULL)!!.startsWith("Not added to your watchlist"))
        assertEquals("Watching WIF. Sniff alerts you if it gets worse.", WatchAddMessages.single(WatchAdd.ADDED, "WIF"))
    }

    @Test
    fun watchAllFillsUpToTheCap() = runBlocking {
        repeat(WatchlistStore.MAX_WATCHED - 2) { store.watch("M$it") }
        val r = store.watchAll(listOf(walletToken("A"), walletToken("B"), walletToken("C"), walletToken("D")))
        assertEquals(WatchAllResult(added = 2, leftOut = 2), r)
        assertEquals(WatchlistStore.MAX_WATCHED, store.current().size)
        assertEquals(
            "Watching 2 tokens. Sniff alerts you if one gets worse. Watchlist full (50 tokens): 2 not added. Remove some to watch more.",
            WatchAddMessages.all(r),
        )
        assertEquals("Already watching every risky token", WatchAddMessages.all(WatchAllResult(0, 0)))
        assertTrue(WatchAddMessages.all(WatchAllResult(0, 3)).startsWith("Watchlist full"))
    }

    @Test
    fun partialVerdictIsNoBaseline() = runBlocking {
        val v = verdict(VerdictLevel.CAUTION, mint = "P", headline = "Some checks could not run right now")
        store.watch(v.copy(verdict = v.verdict.copy(partial = true)))
        val t = store.current().single()
        assertEquals("WIF", t.symbol)
        assertNull("waits for its first real check", t.lastCheckedAt)
        assertNull(t.snapshot)
        assertNull(t.level)
    }

    private fun walletToken(mint: String, level: VerdictLevel? = null) = WalletToken(
        mint = mint, name = "$mint name", symbol = mint, level = level, amountUi = "1", amountRaw = "1", decimals = 0,
    )
}
