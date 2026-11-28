package sh.hnet.dialer

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import sh.hnet.dialer.model.ListSettings
import sh.hnet.dialer.ui.Tab

// A damaged file starts over with the defaults rather than taking the app (and a call's notification) down on every start
private val Context.settings by preferencesDataStore("settings", corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() })

/** Choices the user made in the UI that outlive the process (app-private, not backed up by the system). */
class Preferences(private val context: Context) {
    private val lastDestinationKey = stringPreferencesKey("last_destination")

    /** The destination used last, which the launcher opens (SPEC §3.2); null before any. A memory, not a setting. */
    val lastDestination: Flow<Tab?> = context.settings.data.catch { emit(emptyPreferences()) }.map { prefs ->
        prefs[lastDestinationKey]?.let { name -> Tab.entries.firstOrNull { it.name == name } }
    }

    suspend fun setLastDestination(tab: Tab) = context.settings.edit { it[lastDestinationKey] = tab.name }

    /** Settings › Appearance: Contacts' Settings › List, with its keys and defaults. */
    val listSettings: Flow<ListSettings> = context.settings.data.catch { emit(emptyPreferences()) }.map {
        ListSettings(sortByLast = it[SORT_BY_LAST] ?: true, lastFirst = it[LAST_FIRST] ?: false, avatarColors = it[AVATAR_COLORS] ?: true)
    }.distinctUntilChanged()

    suspend fun setSortByLast(on: Boolean) = context.settings.edit { it[SORT_BY_LAST] = on }

    suspend fun setLastFirst(on: Boolean) = context.settings.edit { it[LAST_FIRST] = on }

    suspend fun setAvatarColors(many: Boolean) = context.settings.edit { it[AVATAR_COLORS] = many }

    /** Restore defaults (Settings › Reset): every setting back to its default; the destination used last is a memory and stays. */
    suspend fun restoreDefaults() = context.settings.edit { prefs ->
        val last = prefs[lastDestinationKey]
        prefs.clear()
        last?.let { prefs[lastDestinationKey] = it }
    }

    private companion object {
        val SORT_BY_LAST = booleanPreferencesKey("sort_by_last")
        val LAST_FIRST = booleanPreferencesKey("last_first")
        val AVATAR_COLORS = booleanPreferencesKey("avatar_colors")
    }
}
