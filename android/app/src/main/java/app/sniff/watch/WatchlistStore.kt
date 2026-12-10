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
     * background check just records a baseline. Returns true when the token was added; false when
     * it was already watched, the list is full ([MAX_WATCHED]) or the write failed.
     */
    suspend fun watch(
        mint: String,
        symbol: String? = null,
        name: String? = null,
        imageUrl: String? = null,
        level: VerdictLevel? = null,
    ): Boolean = add(WatchedToken(mint, symbol, name, imageUrl, level = level, addedAt = clock())) == WatchAdd.ADDED

    /** Adds the verdict's token with its signals as the baseline. Returns true when it was added. */
    suspend fun watch(verdict: VerdictResponse): Boolean = tryWatch(verdict) == WatchAdd.ADDED

    /** [watch] that says why nothing was added, so the UI can explain a full list. */
    suspend fun tryWatch(verdict: VerdictResponse): WatchAdd = add(WatchedToken.fromVerdict(verdict, clock()))

    /**
     * Adds every token not watched yet, up to [MAX_WATCHED] in all. [WatchAllResult.leftOut]
     * counts the new ones that did not fit.
     */
    suspend fun watchAll(tokens: List<WalletToken>): WatchAllResult {
        val now = clock()
        val candidates = tokens.map { WatchedToken(it.mint, it.symbol, it.name, it.imageUrl, level = it.level, headline = it.headline, addedAt = now) }
        var result = WatchAllResult(0, 0)
        val ok = edit { list ->
            val known = list.mapTo(HashSet()) { it.mint }
            val fresh = candidates.filter { known.add(it.mint) }
            val room = (MAX_WATCHED - list.size).coerceAtLeast(0)
            val fits = fresh.take(room)
            result = WatchAllResult(added = fits.size, leftOut = fresh.size - fits.size)
            fits + list
        }
        return if (ok) result else WatchAllResult(0, 0)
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

    private suspend fun add(token: WatchedToken): WatchAdd {
        var outcome = WatchAdd.FAILED
        val ok = edit { list ->
            when {
                list.any { it.mint == token.mint } -> list.also { outcome = WatchAdd.ALREADY_WATCHED }
                list.size >= MAX_WATCHED -> list.also { outcome = WatchAdd.FULL }
                else -> (listOf(token) + list).also { outcome = WatchAdd.ADDED }
            }
        }
        return if (ok) outcome else WatchAdd.FAILED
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

    companion object {
        /** The most tokens the watchlist holds: one background run checks at most this many. */
        const val MAX_WATCHED = WatchChecker.MAX_TOKENS

        /** Shown when an add is refused because the list is full. */
        const val FULL_MESSAGE = "Your watchlist is full ($MAX_WATCHED tokens). Remove one to watch another."

        private val KEY = stringPreferencesKey("watched_v1")
    }
}

/** Outcome of adding one token to the watchlist. */
enum class WatchAdd { ADDED, ALREADY_WATCHED, FULL, FAILED }

/** Outcome of [WatchlistStore.watchAll]: how many were added, and how many new ones did not fit. */
data class WatchAllResult(val added: Int, val leftOut: Int)

/** What the UI says after an add. Android-free for unit tests. */
object WatchAddMessages {
    fun single(outcome: WatchAdd, symbol: String): String = when (outcome) {
        WatchAdd.ADDED -> "Watching $symbol. Sniff alerts you if it gets worse."
        WatchAdd.ALREADY_WATCHED -> "Already watching $symbol"
        WatchAdd.FULL -> WatchlistStore.FULL_MESSAGE
        WatchAdd.FAILED -> "Couldn't add $symbol to your watchlist. Try again."
    }

    /** The success screen's line after a buy auto-added the token; null when there is nothing to say. */
    fun afterBuy(outcome: WatchAdd): String? = when (outcome) {
        WatchAdd.ADDED, WatchAdd.ALREADY_WATCHED -> "Added to your watchlist: Sniff re-checks it in the background"
        WatchAdd.FULL -> "Not added to your watchlist: it is full (${WatchlistStore.MAX_WATCHED} tokens). Remove one to watch this token."
        WatchAdd.FAILED -> null
    }

    fun all(result: WatchAllResult): String {
        val added = when (result.added) {
            0 -> if (result.leftOut == 0) "Already watching every risky token" else null
            1 -> "Watching 1 token. Sniff alerts you if it gets worse."
            else -> "Watching ${result.added} tokens. Sniff alerts you if one gets worse."
        }
        if (result.leftOut == 0) return added!!
        val full = "Watchlist full (${WatchlistStore.MAX_WATCHED} tokens): ${result.leftOut} not added. Remove some to watch more."
        return if (added == null) full else "$added $full"
    }
}
