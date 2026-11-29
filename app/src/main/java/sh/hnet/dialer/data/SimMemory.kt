package sh.hnet.dialer.data

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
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
class SimMemory(private val context: Context, scope: CoroutineScope, unlock: UserUnlock) {
    private val flow: Flow<Map<String, RememberedSim>> = context.simMemory.data.map { prefs ->
        prefs.asMap().mapNotNull { (key, value) -> (value as? String)?.let { decode(key.name, it) } }.associateBy { it.lookupKey }
    }.distinctUntilChanged()

    /** Whether a read came through: until one does, a failing read counts as an empty memory (a call doesn't wait on it), then is tried again. */
    @Volatile
    private var read = false

    /**
     * The memory as last read, kept for the whole process: a call reads it at once (null until the first read); a failed read is tried again,
     * as the settings are. Before the phone's first unlock it is empty, the file not read (UserUnlock).
     */
    val state: StateFlow<Map<String, RememberedSim>?> = unlock.gate(
        flow.onEach { read = true }.retryWhen { cause, _ ->
            if (cause is CancellationException) return@retryWhen false
            if (!read) emit(emptyMap())
            delay(RETRY_MS)
            true
        },
        emptyMap(),
    ).stateIn(scope, SharingStarted.Eagerly, null)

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
     * is looked up again (contacts joined give a new key, which the memory moves to). One not found stays:
     * a deleted contact and one out of GrapheneOS's Contact Scopes look the same, and the scope may widen again.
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
            if (now != null && now != key) move(key, now)
        }
    }

    /** A contact's new lookup key (contacts joined): its memory moves with it. */
    suspend fun move(from: String, to: String) = context.simMemory.edit { prefs ->
        val value = prefs[stringPreferencesKey(from)] ?: return@edit
        prefs.remove(stringPreferencesKey(from))
        prefs[stringPreferencesKey(to)] = value
    }

    internal companion object {
        const val RETRY_MS = 1_000L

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
