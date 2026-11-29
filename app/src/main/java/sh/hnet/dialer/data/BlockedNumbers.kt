package sh.hnet.dialer.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.BlockedNumberContract
import android.provider.BlockedNumberContract.BlockedNumbers as Columns
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import sh.hnet.dialer.model.PhoneNumbers

/** One number of the system's blocked list: as it was entered, and as the system normalized it (E.164, may be empty). */
data class BlockedEntry(val id: Long, val number: String, val e164: String)

/** The system's blocked list as this app sees it. */
sealed interface BlockedState {
    data object Loading : BlockedState

    /** Not the default phone app (or a user that can't block): the list can't be read or changed. */
    data object NoAccess : BlockedState

    data class Ready(val entries: List<BlockedEntry>) : BlockedState {
        /**
         * The entries that block [number], matched as the system matches (its `isBlocked`): the number
         * exactly as entered, or its E.164 form for [region] equal to an entry's.
         */
        fun matching(number: String, region: String): List<BlockedEntry> {
            if (number.isBlank()) return emptyList()
            // Read where the app reads it (a number without a code may be the phone's region's, as the dialog stores it)
            val e164 = e164(number, PhoneNumbers.regionOf(number, region))
            return entries.filter { it.number == number || (e164 != null && it.e164 == e164) }
        }
    }
}

/** [number] in E.164 for [region], as the system stores it beside a blocked number; null when it has none. */
internal fun e164(number: String, region: String): String? = PhoneNumberUtils.formatNumberToE164(number, region)?.takeIf { it.isNotEmpty() }

/**
 * The system's blocked numbers (LOGIKA §10, SPEC §18.2): the list every app's blocking uses, readable
 * and writable by the default phone app. Observed while someone looks, and read again on [refresh]
 * (the role may come or go without the list changing). Undo puts back exactly the rows that changed.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class BlockedNumbers(private val context: Context, scope: CoroutineScope) {
    private val changes = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        try {
            context.contentResolver.registerContentObserver(Columns.CONTENT_URI, true, observer)
        } catch (_: SecurityException) {
            // Not allowed to watch it: read on refresh
        }
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }

    private val refreshes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** The list, newest first. */
    val state: StateFlow<BlockedState> = merge(changes, refreshes).debounce(200).onStart { emit(Unit) }
        .mapLatest { read() }
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), BlockedState.Loading)

    /** Reads the list again: on every return to the app and after the role may have changed. */
    fun refresh() {
        refreshes.tryEmit(Unit)
    }

    private fun read(): BlockedState {
        // The user's side only; the role itself is checked by the provider, which refuses the query without it
        val user = try {
            BlockedNumberContract.canCurrentUserBlockNumbers(context)
        } catch (_: RuntimeException) {
            false
        }
        if (!user) return BlockedState.NoAccess
        return try {
            val list = ArrayList<BlockedEntry>()
            context.contentResolver.query(Columns.CONTENT_URI, arrayOf(Columns.COLUMN_ID, Columns.COLUMN_ORIGINAL_NUMBER, Columns.COLUMN_E164_NUMBER), null, null, "${Columns.COLUMN_ID} DESC")?.use { c ->
                while (c.moveToNext()) list += BlockedEntry(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty())
            }
            BlockedState.Ready(list)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            BlockedState.NoAccess
        }
    }

    /** The numbers on the list as they were entered, for a backup (LOGIKA §21.1); null when the list can't be read (not the default phone app). */
    suspend fun numbers(): List<String>? = withContext(Dispatchers.IO) { (read() as? BlockedState.Ready)?.entries?.map { it.number } }

    /** Whether [number] is an emergency number: the system never blocks those, so neither does this app offer to. */
    fun isEmergency(number: String): Boolean = try {
        context.getSystemService(TelephonyManager::class.java)?.isEmergencyNumber(number) == true
    } catch (_: RuntimeException) {
        false
    }

    /** Whether [number] is on the list (the system's own matching). */
    suspend fun isBlocked(number: String): Boolean = withContext(Dispatchers.IO) {
        try {
            BlockedNumberContract.isBlocked(context, number)
        } catch (_: RuntimeException) {
            false
        }
    }

    /** The outcome of [block]: the rows added (what Undo takes off again), how many were on the list already or emergency numbers, and whether anything failed. */
    data class Blocked(val added: List<BlockedEntry>, val already: Int, val emergency: Int, val failed: Boolean)

    /** Adds [numbers] not on the list yet, emergency numbers left out. */
    suspend fun block(numbers: Collection<String>): Blocked = withContext(Dispatchers.IO) {
        val added = ArrayList<BlockedEntry>()
        var already = 0
        var failed = false
        var emergency = 0
        for (number in numbers.filter { it.isNotBlank() }.distinct()) {
            if (isEmergency(number)) {
                emergency++
                continue
            }
            try {
                if (BlockedNumberContract.isBlocked(context, number)) {
                    already++
                    continue
                }
                val row = context.contentResolver.insert(Columns.CONTENT_URI, ContentValues().apply { put(Columns.COLUMN_ORIGINAL_NUMBER, number) })
                if (row != null) added += BlockedEntry(ContentUris.parseId(row), number, "") else failed = true
            } catch (_: RuntimeException) {
                // Refused (no access, another user): the rest still go
                failed = true
            }
        }
        refresh()
        Blocked(added, already, emergency, failed)
    }

    /**
     * Takes [entries] off the list, row by row (a delete the system tells observers about, unlike its
     * `unblock`); returns the numbers of the rows it took off, which Undo puts back as they were.
     */
    suspend fun unblock(entries: Collection<BlockedEntry>): List<String> = withContext(Dispatchers.IO) {
        val removed = ArrayList<String>()
        for (entry in entries.distinctBy { it.id }) {
            try {
                // The row by its id; changed meanwhile (an Undo re-inserted it under a new one): by its number as entered
                val deleted = context.contentResolver.delete(ContentUris.withAppendedId(Columns.CONTENT_URI, entry.id), null, null).takeIf { it > 0 }
                    ?: context.contentResolver.delete(Columns.CONTENT_URI, "${Columns.COLUMN_ORIGINAL_NUMBER}=?", arrayOf(entry.number))
                if (deleted > 0) removed += entry.number
            } catch (_: RuntimeException) {
                // Refused: it stays
            }
        }
        refresh()
        removed
    }
}
