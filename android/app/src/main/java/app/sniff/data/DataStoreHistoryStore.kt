package app.sniff.data

import android.content.Context
import app.sniff.core.model.HistoryEntry
import app.sniff.core.model.HistoryStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** [HistoryStore] on DataStore. Stub; owner: stream U. */
class DataStoreHistoryStore(private val context: Context) : HistoryStore {
    override val entries: Flow<List<HistoryEntry>> = flowOf(emptyList())
    override suspend fun record(entry: HistoryEntry) = TODO("Stream U")
    override suspend fun remove(address: String) = TODO("Stream U")
    override suspend fun clear() = TODO("Stream U")
}
