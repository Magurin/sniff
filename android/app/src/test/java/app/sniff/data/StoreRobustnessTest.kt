package app.sniff.data

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.sniff.core.model.CaptureSource
import app.sniff.core.model.HistoryEntry
import app.sniff.core.model.Settings
import app.sniff.watch.WatchlistStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Corrupt files and failing disks must never reach the UI as exceptions. */
class StoreRobustnessTest {

    private lateinit var scope: CoroutineScope
    private lateinit var dir: File

    @Before
    fun setUp() {
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        dir = Files.createTempDirectory("sniff-store").toFile()
    }

    @After
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    /** A real file-backed store whose file holds bytes that are not a preferences protobuf. */
    private fun garbageStore(name: String, withHandler: Boolean = true): DataStore<Preferences> {
        val file = File(dir, "$name.preferences_pb")
        // 'g' = field 12 with wire type 7, which does not exist: an invalid protobuf.
        file.writeBytes("garbage, not a protobuf".toByteArray())
        return PreferenceDataStoreFactory.create(
            corruptionHandler = if (withHandler) StoreSafety.resetOnCorruption(name) else null,
            scope = scope,
            produceFile = { file },
        )
    }

    /** A store that reads empty and fails every write, like a full disk. */
    private fun failingStore(): DataStore<Preferences> = object : DataStore<Preferences> {
        override val data: Flow<Preferences> = flow { emit(emptyPreferences()) }
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            throw IOException("No space left on device")
    }

    /**
     * DataStore replaces its file by renaming a temp file over it, which java.io cannot do on a
     * Windows JVM (Android is POSIX). On Windows the write-after-reset assertions are skipped;
     * the no-crash assertions still run.
     */
    private val canReplaceFiles = !System.getProperty("os.name").orEmpty().startsWith("Windows")

    @Test
    fun handlerResetsToEmptyPreferences() = runBlocking {
        val reset = StoreSafety.resetOnCorruption("t").handleCorruption(CorruptionException("bad bytes"))
        assertEquals(emptyPreferences(), reset)
    }

    @Test
    fun corruptSettingsFileReadsAsDefaultsAndStaysWritable() = runBlocking {
        val settings = DataStoreSettingsStore(garbageStore("settings"))
        assertEquals(Settings(), settings.settings.first())
        settings.update { it.copy(onboardingDone = true) }
        if (canReplaceFiles) {
            assertTrue(
                "the corruption handler replaced the file, so writes work again",
                settings.settings.first().onboardingDone,
            )
        }
    }

    @Test
    fun corruptWatchlistAndHistoryFilesStartOverEmpty() = runBlocking {
        val watchlist = WatchlistStore(garbageStore("watchlist"))
        assertTrue(watchlist.current().isEmpty())
        val added = watchlist.watch("A")
        if (canReplaceFiles) {
            assertTrue(added)
            assertEquals(listOf("A"), watchlist.current().map { it.mint })
        }

        val history = DataStoreHistoryStore(garbageStore("history"))
        assertTrue(history.entries.first().isEmpty())
        history.record(HistoryEntry(address = "A", source = CaptureSource.PASTE, capturedAtEpochMs = 1))
        if (canReplaceFiles) assertEquals(listOf("A"), history.entries.first().map { it.address })
    }

    @Test
    fun withoutTheHandlerWritesToACorruptFileAreDroppedNotThrown() = runBlocking {
        // What the handler protects against: DataStore throws CorruptionException on every edit.
        val settings = DataStoreSettingsStore(garbageStore("settings", withHandler = false))
        assertEquals(Settings(), settings.settings.first())
        settings.update { it.copy(onboardingDone = true) }
        settings.setThemeMode(ThemeMode.LIGHT)
        settings.muteApp("com.discord")
    }

    @Test
    fun failedWritesAreDroppedNotThrown() = runBlocking {
        val settings = DataStoreSettingsStore(failingStore())
        settings.update { it.copy(onboardingDone = true) }
        settings.muteApp("com.discord")
        settings.setThemeMode(ThemeMode.LIGHT)

        val history = DataStoreHistoryStore(failingStore())
        history.record(HistoryEntry(address = "A", source = CaptureSource.PASTE, capturedAtEpochMs = 1))
        history.remove("A")
        history.clear()

        val watchlist = WatchlistStore(failingStore())
        assertFalse(watchlist.watch("A"))
        assertEquals(0, watchlist.watchAll(emptyList()).added)
        assertNull(watchlist.remove("A"))
        assertNull(watchlist.update("A") { it })
        watchlist.markSeen("A")
    }
}
