package app.sniff.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.sniff.core.model.AlertFilter
import app.sniff.core.model.Settings
import app.sniff.core.model.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler = StoreSafety.resetOnCorruption("settings"),
)

/** App appearance. UI-only preference, kept next to [Settings] but outside the shared model. */
enum class ThemeMode { DARK, LIGHT, SYSTEM }

/**
 * [SettingsStore] on Preferences DataStore. Missing keys fall back to [Settings] defaults.
 * Reads fall back to defaults on IO errors; writes log and drop IO errors ([StoreSafety]).
 */
class DataStoreSettingsStore(private val store: DataStore<Preferences>) : SettingsStore {

    constructor(context: Context) : this(context.applicationContext.settingsDataStore)

    private val prefs: Flow<Preferences> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }

    override val settings: Flow<Settings> = prefs.map(::read).distinctUntilChanged()

    val themeMode: Flow<ThemeMode> = prefs
        .map { p -> p[THEME]?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } } ?: ThemeMode.DARK }
        .distinctUntilChanged()

    /**
     * Apps muted from an alert's "Mute" action. UI-only, like [themeMode]: lets the debug build's
     * always-allowed `com.android.shell` be muted too. Allowing an app again in [update] unmutes it.
     */
    val mutedPackages: Flow<Set<String>> = prefs.map { it[MUTED] ?: emptySet() }.distinctUntilChanged()

    override suspend fun update(transform: (Settings) -> Settings) {
        StoreSafety.tryWrite(NAME) {
            store.edit { p ->
                val before = read(p)
                val after = transform(before)
                write(p, after)
                val reallowed = after.allowedPackages - before.allowedPackages
                val muted = p[MUTED]
                if (muted != null && reallowed.isNotEmpty()) p[MUTED] = muted - reallowed
            }
        }
    }

    /** Stops reading [pkg]'s notifications: removes it from the allow-list and remembers the mute. */
    suspend fun muteApp(pkg: String) {
        StoreSafety.tryWrite(NAME) {
            store.edit { p ->
                val current = read(p)
                write(p, current.copy(allowedPackages = current.allowedPackages - pkg))
                p[MUTED] = (p[MUTED] ?: emptySet()) + pkg
            }
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        StoreSafety.tryWrite(NAME) {
            store.edit { it[THEME] = mode.name }
        }
    }

    private fun read(p: Preferences): Settings {
        val defaults = Settings()
        return Settings(
            notificationCaptureEnabled = p[CAPTURE] ?: defaults.notificationCaptureEnabled,
            allowedPackages = p[PACKAGES] ?: defaults.allowedPackages,
            onboardingDone = p[ONBOARDING] ?: defaults.onboardingDone,
            defaultBuyLamports = p[BUY_LAMPORTS] ?: defaults.defaultBuyLamports,
            alertFilter = p[ALERT_FILTER]?.let { name -> AlertFilter.entries.firstOrNull { it.name == name } }
                ?: defaults.alertFilter,
        )
    }

    private fun write(p: MutablePreferences, s: Settings) {
        p[CAPTURE] = s.notificationCaptureEnabled
        p[PACKAGES] = s.allowedPackages
        p[ONBOARDING] = s.onboardingDone
        p[BUY_LAMPORTS] = s.defaultBuyLamports
        p[ALERT_FILTER] = s.alertFilter.name
    }

    private companion object {
        const val NAME = "settings"
        val CAPTURE = booleanPreferencesKey("notification_capture_enabled")
        val PACKAGES = stringSetPreferencesKey("allowed_packages")
        val ONBOARDING = booleanPreferencesKey("onboarding_done")
        val BUY_LAMPORTS = longPreferencesKey("default_buy_lamports")
        val THEME = stringPreferencesKey("theme_mode")
        val ALERT_FILTER = stringPreferencesKey("alert_filter")
        val MUTED = stringSetPreferencesKey("muted_packages")
    }
}
