package sh.hnet.dialer.data

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import sh.hnet.dialer.model.RememberedSim
import sh.hnet.dialer.model.SimAccount

// A damaged file starts over empty rather than taking the process down (it is read for the whole process)
private val Context.simMemory by preferencesDataStore("sim_memory", corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() })

/**
 * The SIM remembered for each contact (LOGIKA §5, SPEC §10.2): by the contact's lookup key, the
 * account's key with its slot and name. Data, not a setting: Restore defaults leaves it.
 */
class SimMemory(private val context: Context, scope: CoroutineScope) {
    private val flow: Flow<Map<String, RememberedSim>> = context.simMemory.data.map { prefs ->
        prefs.asMap().mapNotNull { (key, value) -> (value as? String)?.let { decode(key.name, it) } }.associateBy { it.lookupKey }
    }.distinctUntilChanged()

    /** The memory as last read, kept for the whole process: a call reads it at once (null until the first read). */
    val state: StateFlow<Map<String, RememberedSim>?> = flow.catch { emit(emptyMap()) }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Every entry, once read. */
    val all: Flow<Map<String, RememberedSim>> = state.filterNotNull()

    /** The SIM remembered for [lookupKey], from what was read (a call doesn't wait for the store). */
    fun of(lookupKey: String): RememberedSim? = state.value?.get(lookupKey)

    suspend fun remember(lookupKey: String, account: SimAccount) = put(RememberedSim(lookupKey, account.key, account.slot, account.name))

    /** Puts [sim] back as it was (Undo of a forget). */
    suspend fun put(sim: RememberedSim) = context.simMemory.edit { it[stringPreferencesKey(sim.lookupKey)] = encode(sim) }

    suspend fun forget(lookupKey: String) = context.simMemory.edit { it.remove(stringPreferencesKey(lookupKey)) }

    /**
     * Matches the memory with the contacts read ([known] lookup keys): a key the contacts no longer have
     * is looked up again (contacts joined give a new key, which the memory moves to); a contact that is
     * gone loses its entry (LOGIKA §5).
     */
    suspend fun tidy(known: Set<String>) = withContext(Dispatchers.IO) {
        for (key in all.first().keys - known) {
            val now = try {
                val contact = ContactsContract.Contacts.lookupContact(context.contentResolver, Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_LOOKUP_URI, key))
                contact?.let { uri ->
                    context.contentResolver.query(uri, arrayOf(ContactsContract.Contacts.LOOKUP_KEY), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                }
            } catch (_: RuntimeException) {
                // Unreadable now (no access): left as it is
                continue
            }
            if (now == null) forget(key) else if (now != key) move(key, now)
        }
    }

    /** A contact's new lookup key (contacts joined): its memory moves with it. */
    suspend fun move(from: String, to: String) = context.simMemory.edit { prefs ->
        val value = prefs[stringPreferencesKey(from)] ?: return@edit
        prefs.remove(stringPreferencesKey(from))
        prefs[stringPreferencesKey(to)] = value
    }

    internal companion object {
        /** Between the fields: a character no account key, slot or SIM name has. */
        const val SEPARATOR = '\u001F'

        fun encode(sim: RememberedSim) = listOf(sim.accountKey, sim.slot?.toString().orEmpty(), sim.name).joinToString(SEPARATOR.toString())

        fun decode(lookupKey: String, value: String): RememberedSim? {
            val parts = value.split(SEPARATOR)
            if (parts.size != 3 || parts[0].isEmpty()) return null
            return RememberedSim(lookupKey, parts[0], parts[1].toIntOrNull(), parts[2])
        }
    }
}
