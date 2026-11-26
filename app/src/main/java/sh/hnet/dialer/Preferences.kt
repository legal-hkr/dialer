package sh.hnet.dialer

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import sh.hnet.dialer.ui.Tab

private val Context.settings by preferencesDataStore("settings")

/** Choices the user made in the UI that outlive the process (app-private, not backed up by the system). */
class Preferences(private val context: Context) {
    private val lastDestinationKey = stringPreferencesKey("last_destination")

    /** The destination used last, which the launcher opens (SPEC §3.2); null before any. A memory, not a setting. */
    val lastDestination: Flow<Tab?> = context.settings.data.map { prefs ->
        prefs[lastDestinationKey]?.let { name -> Tab.entries.firstOrNull { it.name == name } }
    }

    suspend fun setLastDestination(tab: Tab) = context.settings.edit { it[lastDestinationKey] = tab.name }

    /** Restore defaults (Settings › Reset): every setting back to its default; the destination used last is a memory and stays. */
    suspend fun restoreDefaults() = context.settings.edit { prefs ->
        val last = prefs[lastDestinationKey]
        prefs.clear()
        last?.let { prefs[lastDestinationKey] = it }
    }
}
