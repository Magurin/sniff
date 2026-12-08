package app.sniff.data

import android.content.Context
import app.sniff.core.model.Settings
import app.sniff.core.model.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** [SettingsStore] on DataStore. Stub; owner: stream U. */
class DataStoreSettingsStore(private val context: Context) : SettingsStore {
    override val settings: Flow<Settings> = flowOf(Settings())
    override suspend fun update(transform: (Settings) -> Settings) = TODO("Stream U")
}
