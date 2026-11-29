package sh.hnet.dialer

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import sh.hnet.dialer.data.UserUnlock
import sh.hnet.dialer.model.BlockingRules
import sh.hnet.dialer.model.ListSettings
import sh.hnet.dialer.model.NumberRule
import sh.hnet.dialer.model.RuleAction
import sh.hnet.dialer.ui.Tab

// A damaged file starts over with the defaults rather than taking the app (and a call's notification) down on every start
private val Context.settings by preferencesDataStore("settings", corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() })

/** Choices the user made in the UI that outlive the process (app-private, not backed up by the system). */
class Preferences(private val context: Context, private val unlock: UserUnlock) {
    /** The store once the phone was unlocked; before that the defaults, never read from the locked file. */
    private val data: Flow<androidx.datastore.preferences.core.Preferences> = unlock.gate(context.settings.data.catch { emit(emptyPreferences()) }, emptyPreferences())

    private val lastDestinationKey = stringPreferencesKey("last_destination")

    /** The destination used last, which the launcher opens (SPEC §3.2); null before any. A memory, not a setting. */
    val lastDestination: Flow<Tab?> = data.map { prefs ->
        prefs[lastDestinationKey]?.let { name -> Tab.entries.firstOrNull { it.name == name } }
    }

    suspend fun setLastDestination(tab: Tab) = context.settings.edit { it[lastDestinationKey] = tab.name }

    /** Settings › Appearance: Contacts' Settings › List, with its keys and defaults. */
    val listSettings: Flow<ListSettings> = data.map {
        ListSettings(sortByLast = it[SORT_BY_LAST] ?: true, lastFirst = it[LAST_FIRST] ?: false, avatarColors = it[AVATAR_COLORS] ?: true)
    }.distinctUntilChanged()

    suspend fun setSortByLast(on: Boolean) = context.settings.edit { it[SORT_BY_LAST] = on }

    suspend fun setLastFirst(on: Boolean) = context.settings.edit { it[LAST_FIRST] = on }

    suspend fun setAvatarColors(many: Boolean) = context.settings.edit { it[AVATAR_COLORS] = many }

    /** Settings › Blocking's rules (LOGIKA §19.2): settings, so Restore defaults turns them off; the screening service reads them for every call. */
    val blockingRules: Flow<BlockingRules> = data.map {
        BlockingRules(BlockingRules.action(it[RULE_HIDDEN]), BlockingRules.action(it[RULE_UNKNOWN]), BlockingRules.decode(it[RULE_NUMBERS]))
    }.distinctUntilChanged()

    /**
     * The same for the process's whole life (the screening service's copy): a read that fails is tried
     * again a second later instead of ending the flow, which would leave the calls without rules until
     * the process went.
     */
    val blockingRulesKept: Flow<BlockingRules> = unlock.gate(
        context.settings.data.retryWhen { cause, _ ->
            if (cause is CancellationException) return@retryWhen false
            delay(RETRY_MS)
            true
        },
        emptyPreferences(),
    ).map {
        BlockingRules(BlockingRules.action(it[RULE_HIDDEN]), BlockingRules.action(it[RULE_UNKNOWN]), BlockingRules.decode(it[RULE_NUMBERS]))
    }.distinctUntilChanged()

    suspend fun setHiddenRule(action: RuleAction) = context.settings.edit { it[RULE_HIDDEN] = action.name }

    suspend fun setUnknownRule(action: RuleAction) = context.settings.edit { it[RULE_UNKNOWN] = action.name }

    /** Adds [rule], or changes the action of the same prefix or country; [at] puts it back where it was (Undo). */
    suspend fun putNumberRule(rule: NumberRule, at: Int? = null) = context.settings.edit {
        it[RULE_NUMBERS] = BlockingRules.encode(BlockingRules(numbers = BlockingRules.decode(it[RULE_NUMBERS])).with(rule, at).numbers)
    }

    /** Undo of a delete: [rule] back at [at], unless the same prefix or country was added again meanwhile (the newer one stays). */
    suspend fun restoreNumberRule(rule: NumberRule, at: Int) = context.settings.edit {
        val numbers = BlockingRules.decode(it[RULE_NUMBERS])
        if (numbers.none { stored -> stored.sameTarget(rule) }) it[RULE_NUMBERS] = BlockingRules.encode(BlockingRules(numbers = numbers).with(rule, at).numbers)
    }

    /** Takes [rule] off; returns where it stood (for Undo), or null when it wasn't there. */
    suspend fun removeNumberRule(rule: NumberRule): Int? {
        var index: Int? = null
        context.settings.edit {
            val numbers = BlockingRules.decode(it[RULE_NUMBERS])
            index = numbers.indexOfFirst { stored -> stored.sameTarget(rule) }.takeIf { found -> found >= 0 }
            it[RULE_NUMBERS] = BlockingRules.encode(BlockingRules(numbers = numbers).without(rule).numbers)
        }
        return index
    }

    /** A backup restored (LOGIKA §21.3): the settings and the blocking rules become the backup's, in one write. */
    suspend fun replace(list: ListSettings, rules: BlockingRules) = context.settings.edit {
        it[SORT_BY_LAST] = list.sortByLast
        it[LAST_FIRST] = list.lastFirst
        it[AVATAR_COLORS] = list.avatarColors
        it[RULE_HIDDEN] = rules.hidden.name
        it[RULE_UNKNOWN] = rules.unknown.name
        it[RULE_NUMBERS] = BlockingRules.encode(rules.numbers)
    }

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
        val RULE_HIDDEN = stringPreferencesKey("rule_hidden")
        val RULE_UNKNOWN = stringPreferencesKey("rule_unknown")
        val RULE_NUMBERS = stringPreferencesKey("rule_numbers")
        const val RETRY_MS = 1_000L
    }
}
