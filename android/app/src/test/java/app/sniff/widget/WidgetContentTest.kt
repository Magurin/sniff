package app.sniff.widget

import app.sniff.core.model.CaptureSource
import app.sniff.core.model.HistoryEntry
import app.sniff.core.model.HistoryStore
import app.sniff.core.model.VerdictLevel
import app.sniff.watch.WatchChange
import app.sniff.watch.WatchedToken
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetContentTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    private fun mint(i: Int) = "Mint${i.toString().padStart(3, '0')}" + "1".repeat(36)

    private fun watched(
        i: Int,
        symbol: String? = "T$i",
        level: VerdictLevel? = VerdictLevel.CAUTION,
        checkedAgo: Long? = 5 * minute,
        change: WatchChange? = null,
    ) = WatchedToken(
        mint = mint(i),
        symbol = symbol,
        level = level,
        addedAt = now - 1_000L * i,
        lastCheckedAt = checkedAgo?.let { now - it },
        change = change,
    )

    private fun entry(
        address: String,
        mint: String? = address,
        symbol: String? = "H",
        level: VerdictLevel? = VerdictLevel.NO_RED_FLAGS,
        ago: Long = minute,
    ) = HistoryEntry(
        address = address,
        mint = mint,
        symbol = symbol,
        level = level,
        source = CaptureSource.NOTIFICATION,
        capturedAtEpochMs = now - ago,
    )

    @Test
    fun emptyStoresGiveEmptyState() {
        val content = WidgetContentMapper.map(emptyList(), emptyList(), now)
        assertEquals(WidgetMode.EMPTY, content.mode)
        assertTrue(content.rows.isEmpty())
        assertEquals(0, content.more)
    }

    @Test
    fun watchlistShowsAtMostFourAndCountsTheRest() {
        val content = WidgetContentMapper.map((1..6).map { watched(it) }, listOf(entry(mint(99))), now)
        assertEquals(WidgetMode.WATCHLIST, content.mode)
        assertEquals(listOf("T1", "T2", "T3", "T4"), content.rows.map { it.symbol })
        assertEquals(2, content.more)
    }

    @Test
    fun watchlistRespectsRowsThatFit() {
        val content = WidgetContentMapper.map((1..6).map { watched(it) }, emptyList(), now, maxRows = 2)
        assertEquals(2, content.rows.size)
        assertEquals(4, content.more)
    }

    @Test
    fun riskiestFirstThenLatestChangeThenWatchlistOrder() {
        val older = WatchChange(VerdictLevel.NO_RED_FLAGS, VerdictLevel.CAUTION, worse = true, at = now - 30 * minute)
        val newer = WatchChange(VerdictLevel.CAUTION, VerdictLevel.NO_RED_FLAGS, worse = false, at = now - minute)
        val list = listOf(
            watched(1, level = VerdictLevel.NO_RED_FLAGS),
            watched(2, change = older, level = VerdictLevel.CAUTION),
            watched(3, level = VerdictLevel.CAUTION),
            watched(4, change = newer, level = VerdictLevel.NO_RED_FLAGS),
            watched(5, level = VerdictLevel.DANGER),
            watched(6, level = null),
        )
        val content = WidgetContentMapper.map(list, emptyList(), now)
        val rows = content.rows
        // Danger, Caution (changed one first), then the rest (changed one first).
        assertEquals(listOf("T5", "T2", "T3", "T4"), rows.map { it.symbol })
        assertEquals(2, content.more)
        assertTrue(rows[1].changed)
        assertTrue(rows[1].worse)
        assertFalse(rows[2].changed)
        assertTrue(rows[3].changed)
        assertFalse(rows[3].worse)
    }

    @Test
    fun dangerNeverFallsOffASmallWidget() {
        val list = (1..5).map { watched(it, level = VerdictLevel.NO_RED_FLAGS) } +
            watched(9, level = VerdictLevel.DANGER)
        val rows = WidgetContentMapper.map(list, emptyList(), now, maxRows = 1).rows
        assertEquals(listOf("T9"), rows.map { it.symbol })
    }

    @Test
    fun riskRankOrdersDangerCautionThenTheRest() {
        assertEquals(0, WidgetContentMapper.riskRank(VerdictLevel.DANGER))
        assertEquals(1, WidgetContentMapper.riskRank(VerdictLevel.CAUTION))
        assertEquals(2, WidgetContentMapper.riskRank(VerdictLevel.NO_RED_FLAGS))
        assertEquals(2, WidgetContentMapper.riskRank(VerdictLevel.UNKNOWN))
        assertEquals(2, WidgetContentMapper.riskRank(null))
    }

    @Test
    fun ageColumnHasOneWidthAndGrowsWithFontScale() {
        assertEquals(WidgetLayout.AGE_COLUMN, WidgetLayout.ageColumnWidth(1f))
        assertEquals(WidgetLayout.AGE_COLUMN, WidgetLayout.ageColumnWidth(0.85f))
        assertEquals(54, WidgetLayout.ageColumnWidth(1.5f))
        assertEquals(72, WidgetLayout.ageColumnWidth(2f))
    }

    @Test
    fun watchedRowCarriesLevelTargetAgeAndSpokenDescription() {
        val change = WatchChange(VerdictLevel.CAUTION, VerdictLevel.DANGER, worse = true, at = now - minute)
        val row = WidgetContentMapper.map(
            listOf(watched(1, symbol = "BONK", level = VerdictLevel.DANGER, checkedAgo = 5 * minute, change = change)),
            emptyList(),
            now,
        ).rows.single()
        assertEquals(mint(1), row.target)
        assertEquals(VerdictLevel.DANGER, row.level)
        assertEquals("Danger", row.levelLabel)
        assertEquals("5m", row.age)
        assertEquals("BONK, Danger, got worse, checked 5 minutes ago", row.contentDescription)
    }

    @Test
    fun neverCheckedTokenHasNoAgeAndFallsBackToShortMint() {
        val row = WidgetContentMapper.map(
            listOf(watched(1, symbol = " ", level = null, checkedAgo = null)),
            emptyList(),
            now,
        ).rows.single()
        assertNull(row.age)
        assertEquals(WatchedToken.shortMint(mint(1)), row.symbol)
        assertEquals("Unknown", row.levelLabel)
        assertTrue(row.contentDescription.endsWith("not checked yet"))
    }

    @Test
    fun emptyWatchlistFallsBackToLastThreeDistinctChecks() {
        val pool = "Pool" + "2".repeat(40)
        val history = listOf(
            entry(mint(1), symbol = "A", ago = minute),
            // A pool address that resolved to the same mint: one row per token.
            entry(pool, mint = mint(1), symbol = "A", ago = 2 * minute),
            entry(mint(2), symbol = "B", level = VerdictLevel.DANGER, ago = 3 * 60 * minute),
            entry(mint(3), symbol = null, level = null, ago = 2 * 24 * 60 * minute),
            entry(mint(4), symbol = "D"),
        )
        val content = WidgetContentMapper.map(emptyList(), history, now)
        assertEquals(WidgetMode.RECENT, content.mode)
        // The three latest checks, Danger first, then newest first.
        assertEquals(listOf("B", "A", WatchedToken.shortMint(mint(3))), content.rows.map { it.symbol })
        assertEquals(listOf("3h", "1m", "2d"), content.rows.map { it.age })
        assertEquals(listOf(mint(2), mint(1), mint(3)), content.rows.map { it.target })
        assertTrue(content.rows.none { it.changed })
        assertEquals(0, content.more)
    }

    @Test
    fun failedCheckWithoutMintOpensTheCapturedAddress() {
        val address = "Addr" + "3".repeat(40)
        val row = WidgetContentMapper.map(emptyList(), listOf(entry(address, mint = null, symbol = null, level = null)), now)
            .rows.single()
        assertEquals(address, row.target)
        assertEquals("Unknown", row.levelLabel)
    }

    @Test
    fun recentRowsAlsoRespectRowsThatFit() {
        val history = (1..5).map { entry(mint(it)) }
        assertEquals(1, WidgetContentMapper.map(emptyList(), history, now, maxRows = 1).rows.size)
        assertEquals(3, WidgetContentMapper.map(emptyList(), history, now, maxRows = 4).rows.size)
    }

    @Test
    fun spokenAgoUsesWords() {
        assertEquals("just now", WidgetContentMapper.spokenAgo(now - 10_000, now))
        assertEquals("1 minute ago", WidgetContentMapper.spokenAgo(now - minute, now))
        assertEquals("2 hours ago", WidgetContentMapper.spokenAgo(now - 120 * minute, now))
        assertEquals("3 days ago", WidgetContentMapper.spokenAgo(now - 3 * 24 * 60 * minute, now))
        // Clock skew never reads as the future.
        assertEquals("just now", WidgetContentMapper.spokenAgo(now + minute, now))
    }

    @Test
    fun rowsForFollowsTheWidgetHeight() {
        assertEquals(1, WidgetLayout.rowsFor(60f))
        assertEquals(2, WidgetLayout.rowsFor(110f))
        assertEquals(4, WidgetLayout.rowsFor(180f))
        assertEquals(4, WidgetLayout.rowsFor(600f))
        assertEquals(3, WidgetLayout.rowsFor(150f))
        assertEquals(2, WidgetLayout.rowsFor(150f, withSectionLabel = true))
    }

    @Test
    fun refreshingHistoryStoreSignalsEveryWrite() = runTest {
        val delegate = object : HistoryStore {
            val list = MutableStateFlow<List<HistoryEntry>>(emptyList())
            override val entries: Flow<List<HistoryEntry>> = list
            override suspend fun record(entry: HistoryEntry) {
                list.value = listOf(entry) + list.value.filterNot { it.address == entry.address }
            }
            override suspend fun remove(address: String) {
                list.value = list.value.filterNot { it.address == address }
            }
            override suspend fun clear() {
                list.value = emptyList()
            }
        }
        var signals = 0
        val store = WidgetRefreshingHistoryStore(delegate) { signals++ }
        store.record(entry(mint(1)))
        store.remove(mint(1))
        store.record(entry(mint(2)))
        store.clear()
        assertEquals(4, signals)
        assertTrue(delegate.list.value.isEmpty())
    }
}
