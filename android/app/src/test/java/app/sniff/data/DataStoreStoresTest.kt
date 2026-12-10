package app.sniff.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import app.sniff.core.model.AlertFilter
import app.sniff.core.model.CaptureSource
import app.sniff.core.model.HistoryEntry
import app.sniff.core.model.Settings
import app.sniff.core.model.VerdictLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DataStoreStoresTest {

    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    /**
     * In-memory store: DataStore's java.io file storage cannot replace an existing file on
     * Windows JVMs, so these tests cover our mapping and ordering logic, not file IO.
     */
    private fun newStore(): DataStore<Preferences> = object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        private val mutex = Mutex()
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            mutex.withLock { transform(state.value).also { state.value = it } }
    }

    private fun entry(address: String, at: Long = 0) =
        HistoryEntry(address = address, source = CaptureSource.PASTE, capturedAtEpochMs = at)

    @Test
    fun historyRecordsNewestFirstAndDeduplicates() = runBlocking {
        val history = DataStoreHistoryStore(newStore())
        assertTrue(history.entries.first().isEmpty())
        history.record(entry("A", 1))
        history.record(entry("B", 2))
        history.record(entry("A", 3))
        val list = history.entries.first()
        assertEquals(listOf("A", "B"), list.map { it.address })
        assertEquals(3L, list.first().capturedAtEpochMs)
    }

    @Test
    fun historyRemoveClearAndCap() = runBlocking {
        val history = DataStoreHistoryStore(newStore(), maxEntries = 3)
        listOf("A", "B", "C", "D").forEach { history.record(entry(it)) }
        assertEquals(listOf("D", "C", "B"), history.entries.first().map { it.address })
        history.remove("C")
        assertEquals(listOf("D", "B"), history.entries.first().map { it.address })
        history.clear()
        assertTrue(history.entries.first().isEmpty())
    }

    @Test
    fun recordVerdictEnrichesOnlyExistingUnlessAsked() = runBlocking {
        val history = DataStoreHistoryStore(newStore())
        history.recordVerdict("X", Fixtures.danger)
        assertTrue("does not create without createAs", history.entries.first().isEmpty())

        history.recordVerdict("X", Fixtures.danger, createAs = CaptureSource.PASTE, now = 42)
        val created = history.entries.first().single()
        assertEquals(VerdictLevel.DANGER, created.level)
        assertEquals("MFROG", created.symbol)
        assertEquals(Fixtures.danger.mint, created.mint)
        assertEquals(42L, created.capturedAtEpochMs)

        history.record(entry("Y"))
        history.recordVerdict("X", Fixtures.danger)
        assertEquals("unchanged summary keeps order", listOf("Y", "X"), history.entries.first().map { it.address })
        history.recordVerdict("X", Fixtures.caution)
        assertEquals(listOf("X", "Y"), history.entries.first().map { it.address })
        assertEquals(CaptureSource.PASTE, history.entries.first().first().source)
    }

    @Test
    fun partialVerdictKeepsTheLevelTheEntryHad() = runBlocking {
        val history = DataStoreHistoryStore(newStore())
        history.recordVerdict("X", Fixtures.danger, createAs = CaptureSource.PASTE, now = 1)
        val partial = Fixtures.caution.copy(
            mint = Fixtures.danger.mint,
            token = Fixtures.danger.token.copy(name = "Moon Frog (renamed)"),
            verdict = Fixtures.caution.verdict.copy(partial = true, headline = "Some checks could not run right now"),
        )
        history.recordVerdict("X", partial)
        val kept = history.entries.first().single()
        assertEquals("a failed call does not turn Danger into Caution", VerdictLevel.DANGER, kept.level)
        assertEquals(Fixtures.danger.verdict.headline, kept.headline)
        assertEquals("the token is still updated", "Moon Frog (renamed)", kept.name)

        // A new entry from a partial verdict names the token and has no level: "Tap to check".
        history.recordVerdict("Z", partial, createAs = CaptureSource.SHARE_TEXT, now = 2)
        val created = history.entries.first().first { it.address == "Z" }
        assertNull(created.level)
        assertNull(created.headline)
        assertEquals(partial.mint, created.mint)
        assertEquals(partial.token.symbol, created.symbol)

        // The next complete verdict fills it in.
        history.recordVerdict("Z", Fixtures.caution.copy(mint = partial.mint))
        assertEquals(VerdictLevel.CAUTION, history.entries.first().first { it.address == "Z" }.level)
    }

    @Test
    fun settingsDefaultsAndUpdates() = runBlocking {
        val settings = DataStoreSettingsStore(newStore())
        assertEquals(Settings(), settings.settings.first())
        assertEquals(ThemeMode.DARK, settings.themeMode.first())

        settings.update { it.copy(notificationCaptureEnabled = false, allowedPackages = setOf("com.discord"), onboardingDone = true) }
        val s = settings.settings.first()
        assertFalse(s.notificationCaptureEnabled)
        assertEquals(setOf("com.discord"), s.allowedPackages)
        assertTrue(s.onboardingDone)
        assertEquals(Settings().defaultBuyLamports, s.defaultBuyLamports)

        settings.update { it.copy(allowedPackages = emptySet()) }
        assertTrue("empty set is kept, not reset to defaults", settings.settings.first().allowedPackages.isEmpty())

        settings.setThemeMode(ThemeMode.LIGHT)
        assertEquals(ThemeMode.LIGHT, settings.themeMode.first())
    }

    @Test
    fun alertFilterPersists() = runBlocking {
        val store = newStore()
        val settings = DataStoreSettingsStore(store)
        assertEquals(AlertFilter.ALL, settings.settings.first().alertFilter)
        settings.update { it.copy(alertFilter = AlertFilter.RISKY_ONLY) }
        assertEquals(AlertFilter.RISKY_ONLY, DataStoreSettingsStore(store).settings.first().alertFilter)
        settings.update { it.copy(onboardingDone = true) }
        assertEquals("other updates keep the filter", AlertFilter.RISKY_ONLY, settings.settings.first().alertFilter)
    }

    @Test
    fun unknownAlertFilterFallsBackToDefault() = runBlocking {
        val store = newStore()
        store.edit { it[androidx.datastore.preferences.core.stringPreferencesKey("alert_filter")] = "SOMETHING_NEW" }
        assertEquals(AlertFilter.ALL, DataStoreSettingsStore(store).settings.first().alertFilter)
    }

    @Test
    fun muteRemovesFromAllowListAndAllowingAgainUnmutes() = runBlocking {
        val settings = DataStoreSettingsStore(newStore())
        assertTrue(settings.mutedPackages.first().isEmpty())
        settings.muteApp("com.discord")
        settings.muteApp("com.android.shell")
        assertFalse("com.discord" in settings.settings.first().allowedPackages)
        assertTrue("org.telegram.messenger" in settings.settings.first().allowedPackages)
        assertEquals(setOf("com.discord", "com.android.shell"), settings.mutedPackages.first())

        settings.update { it.copy(allowedPackages = it.allowedPackages + "com.discord") }
        assertEquals(setOf("com.android.shell"), settings.mutedPackages.first())
        settings.update { it.copy(onboardingDone = true) }
        assertEquals("unrelated updates keep mutes", setOf("com.android.shell"), settings.mutedPackages.first())
    }

    @Test
    fun corruptHistoryReadsAsEmpty() = runBlocking {
        val store = newStore()
        store.edit {
            it[androidx.datastore.preferences.core.stringPreferencesKey("entries_v1")] = "{not json"
        }
        val history = DataStoreHistoryStore(store)
        assertTrue(history.entries.first().isEmpty())
        history.record(entry("A"))
        assertEquals("A", history.entries.first().single().address)
        assertNull(history.entries.first().single().level)
    }
}
