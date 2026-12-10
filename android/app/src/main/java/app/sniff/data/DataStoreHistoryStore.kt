package app.sniff.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.sniff.core.model.CaptureSource
import app.sniff.core.model.HistoryEntry
import app.sniff.core.model.HistoryStore
import app.sniff.core.model.SniffJson
import app.sniff.core.model.VerdictResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.historyDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "history",
    corruptionHandler = StoreSafety.resetOnCorruption("history"),
)

/**
 * [HistoryStore] on Preferences DataStore: the whole list is one JSON value, newest first,
 * capped at [maxEntries]. Only the address and verdict summary are stored, never source text.
 * IO errors read as an empty list and are logged and dropped on write ([StoreSafety]).
 */
class DataStoreHistoryStore(
    private val store: DataStore<Preferences>,
    private val json: Json = SniffJson,
    private val maxEntries: Int = 200,
) : HistoryStore {

    constructor(context: Context) : this(context.applicationContext.historyDataStore)

    private val listSerializer = ListSerializer(HistoryEntry.serializer())

    /** Decoded off the collector's thread: the home screen collects on the main thread. */
    override val entries: Flow<List<HistoryEntry>> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { decode(it[KEY]) }
        .flowOn(Dispatchers.Default)

    override suspend fun record(entry: HistoryEntry) {
        StoreSafety.tryWrite(NAME) {
            store.edit { prefs ->
                val rest = decode(prefs[KEY]).filterNot { it.address == entry.address }
                prefs[KEY] = json.encodeToString(listSerializer, (listOf(entry) + rest).take(maxEntries))
            }
        }
    }

    override suspend fun remove(address: String) {
        StoreSafety.tryWrite(NAME) {
            store.edit { prefs ->
                prefs[KEY] = json.encodeToString(listSerializer, decode(prefs[KEY]).filterNot { it.address == address })
            }
        }
    }

    override suspend fun clear() {
        StoreSafety.tryWrite(NAME) {
            store.edit { it.remove(KEY) }
        }
    }

    private fun decode(raw: String?): List<HistoryEntry> {
        if (raw.isNullOrEmpty()) return emptyList()
        return try {
            json.decodeFromString(listSerializer, raw)
        } catch (_: SerializationException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    private companion object {
        const val NAME = "history"
        val KEY = stringPreferencesKey("entries_v1")
    }
}

/**
 * Writes the verdict summary into the history entry for [address].
 *
 * Creates the entry only when [createAs] is given (an in-app capture). An existing entry is
 * rewritten (and so moved to the top) only when its summary actually changed.
 *
 * A partial verdict's level only means "not every check ran" (the same rule as the capture path,
 * capture/TokenCheck): it names the token but leaves the level and headline the entry had, so a
 * failed call does not turn a DANGER row into CAUTION. A new entry gets neither.
 */
suspend fun HistoryStore.recordVerdict(
    address: String,
    verdict: VerdictResponse,
    createAs: CaptureSource? = null,
    now: Long = System.currentTimeMillis(),
) {
    val existing = entries.first().firstOrNull { it.address == address }
    val base = existing
        ?: createAs?.let { HistoryEntry(address = address, source = it, capturedAtEpochMs = now) }
        ?: return
    val updated = base.copy(
        mint = verdict.mint,
        symbol = verdict.token.symbol,
        name = verdict.token.name,
        level = if (verdict.verdict.partial) base.level else verdict.verdict.level,
        headline = if (verdict.verdict.partial) base.headline else verdict.verdict.headline,
    )
    if (updated != existing) record(updated)
}
