package app.sniff.watch

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.sniff.core.model.SniffJson
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.WalletToken
import app.sniff.data.StoreSafety
import app.sniff.widget.SniffWidgetUpdater
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.watchlistDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "watchlist",
    corruptionHandler = StoreSafety.resetOnCorruption("watchlist"),
)

/**
 * Watched tokens on Preferences DataStore (one JSON list, newest added first). Every write is a
 * single atomic edit, so the background re-check and the UI can update it concurrently.
 *
 * To add a token after a buy: `container.watchlist.watch(verdict)` (seeds the snapshot so the
 * next background check can already alert) or `watch(mint, symbol, name, imageUrl)`.
 */
class WatchlistStore(
    private val store: DataStore<Preferences>,
    private val json: Json = SniffJson,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Called after every write; the app redraws the home-screen widget. */
    private val onChanged: () -> Unit = {},
) {
    constructor(context: Context) : this(context.applicationContext.watchlistDataStore, onChanged = { SniffWidgetUpdater.request(context) })

    private val listSerializer = ListSerializer(WatchedToken.serializer())

    /** Newest added first. */
    val items: Flow<List<WatchedToken>> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { decode(it[KEY]) }
        .distinctUntilChanged()

    fun isWatched(mint: String): Flow<Boolean> = items.map { list -> list.any { it.mint == mint } }.distinctUntilChanged()

    suspend fun current(): List<WatchedToken> = items.first()

    /**
     * Adds [mint] if it is not watched yet. [level] is display-only: without a verdict the first
     * background check just records a baseline. Returns true when the token was added.
     */
    suspend fun watch(
        mint: String,
        symbol: String? = null,
        name: String? = null,
        imageUrl: String? = null,
        level: VerdictLevel? = null,
    ): Boolean = add(WatchedToken(mint, symbol, name, imageUrl, level = level, addedAt = clock()))

    /** Adds the verdict's token with its signals as the baseline. Returns true when it was added. */
    suspend fun watch(verdict: VerdictResponse): Boolean = add(WatchedToken.fromVerdict(verdict, clock()))

    /** Adds every token not watched yet; returns how many were added. */
    suspend fun watchAll(tokens: List<WalletToken>): Int {
        val now = clock()
        val candidates = tokens.map { WatchedToken(it.mint, it.symbol, it.name, it.imageUrl, level = it.level, headline = it.headline, addedAt = now) }
        var added = 0
        val ok = edit { list ->
            val known = list.mapTo(HashSet()) { it.mint }
            val fresh = candidates.filter { known.add(it.mint) }
            added = fresh.size
            fresh + list
        }
        return if (ok) added else 0
    }

    /** Removes [mint]; returns the removed entry (for undo) or null. */
    suspend fun remove(mint: String): WatchedToken? {
        var removed: WatchedToken? = null
        val ok = edit { list ->
            removed = list.firstOrNull { it.mint == mint }
            list.filterNot { it.mint == mint }
        }
        return if (ok) removed else null
    }

    /** Puts back an entry removed with [remove], keeping its history. */
    suspend fun restore(token: WatchedToken) {
        edit { list -> if (list.any { it.mint == token.mint }) list else (listOf(token) + list).sortedByDescending { it.addedAt } }
    }

    /** Clears the "changed" marker once the user has looked at the token. */
    suspend fun markSeen(mint: String) {
        update(mint) { if (it.change == null) it else it.copy(change = null) }
    }

    /** Atomically replaces the entry for [mint]; returns the new value, or null if not watched. */
    suspend fun update(mint: String, transform: (WatchedToken) -> WatchedToken): WatchedToken? {
        var result: WatchedToken? = null
        val ok = edit { list ->
            list.map { if (it.mint == mint) transform(it).also { t -> result = t } else it }
        }
        return if (ok) result else null
    }

    private suspend fun add(token: WatchedToken): Boolean {
        var added = false
        val ok = edit { list ->
            if (list.any { it.mint == token.mint }) {
                list
            } else {
                added = true
                listOf(token) + list
            }
        }
        return ok && added
    }

    /**
     * One atomic edit. An IO failure is logged and dropped ([StoreSafety]): callers then report
     * "nothing changed" (false / null), never an exception into a UI coroutine.
     */
    private suspend fun edit(transform: (List<WatchedToken>) -> List<WatchedToken>): Boolean =
        StoreSafety.write("watchlist", false) {
            store.edit { prefs ->
                val before = decode(prefs[KEY])
                val after = transform(before)
                if (after != before) prefs[KEY] = json.encodeToString(listSerializer, after)
            }
            onChanged()
            true
        }

    private fun decode(raw: String?): List<WatchedToken> {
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
        val KEY = stringPreferencesKey("watched_v1")
    }
}
