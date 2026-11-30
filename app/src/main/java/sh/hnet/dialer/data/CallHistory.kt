package sh.hnet.dialer.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CallLog.Calls
import android.provider.VoicemailContract
import android.telecom.TelecomManager
import androidx.core.net.toUri
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import sh.hnet.dialer.model.BlockReason
import sh.hnet.dialer.model.CallEntry
import sh.hnet.dialer.model.CallKind
import sh.hnet.dialer.model.MissedReason
import sh.hnet.dialer.model.Presentation
import sh.hnet.dialer.model.Recents
import sh.hnet.dialer.model.ScreeningRecord
import sh.hnet.dialer.model.ScreeningRecords
import sh.hnet.dialer.notify.MissedCallNotifications
import sh.hnet.dialer.phone.SimAccounts

/** The call history as Recents and the details see it. */
sealed interface HistoryState {
    data object Loading : HistoryState
    data object NoAccess : HistoryState

    /** @param calls Newest first, without the calls a waiting delete hides */
    data class Ready(val calls: List<CallEntry>) : HistoryState
}

/**
 * The call history (LOGIKA §9.1): the whole of it read at once – the system keeps at most 500 calls,
 * so no paging – when someone looks, again after every change (debounced 300 ms), kept a few seconds
 * after the last screen stops looking. Deleting goes through Undo (as Contacts' delete queue): the
 * calls leave the lists at once, the storage is told when the snackbar has gone.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class CallHistory(private val context: Context, private val scope: CoroutineScope, private val notes: Flow<List<ScreeningRecord>> = flowOf(emptyList())) {
    private val access = MutableStateFlow(hasAccess())

    /** The calls the lists leave out: the waiting delete's, and those being deleted until the history is read again. */
    private val hidden = MutableStateFlow<Set<Long>>(emptySet())

    /** One delete with Undo; compared by identity, so deleting the same calls again is another delete. */
    class Deletion internal constructor(val ids: Set<Long>)

    private val _waiting = MutableStateFlow<Deletion?>(null)

    /** The delete Undo can still take back; its snackbar goes once it doesn't wait any more (carried out on leaving, replaced). */
    val waiting: StateFlow<Deletion?> = _waiting

    private val changes = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        try {
            context.contentResolver.registerContentObserver(Calls.CONTENT_URI, true, observer)
        } catch (_: SecurityException) {
            // Access taken away just now: the read that follows finds it so and says no access
        }
        // Voicemails change in their own storage too (heard, deleted, a new one fetched by the carrier's app)
        try {
            context.contentResolver.registerContentObserver(VoicemailContract.Voicemails.CONTENT_URI, true, observer)
        } catch (_: SecurityException) {
            // No voicemail access: the call log's changes only
        }
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }

    /** The numbers' keys are read in another region now (a new SIM's country): the history is read again, so every key is of one region. */
    private val rekeys = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun rekey() {
        rekeys.tryEmit(Unit)
    }

    /** The calls read last, kept through a read that fails. */
    private var last: List<CallEntry>? = null

    /** Each read as it came, before the hidden calls are taken out: what a carried-out delete waits on. */
    private val reads = MutableStateFlow<List<CallEntry>?>(null)

    val state: StateFlow<HistoryState> = access.flatMapLatest { granted ->
        if (!granted) return@flatMapLatest flowOf(HistoryState.NoAccess)
        val read = merge(changes, rekeys).debounce(300).onStart { emit(Unit) }.mapLatest {
            try {
                read().also {
                    last = it
                    reads.value = it
                }
            } catch (_: SecurityException) {
                // Access taken away while the app ran (the role lost)
                last = null
                access.value = false
                null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A history that fails to answer: what was read last stays
                last ?: emptyList()
            }
        }
        // Dialer's rules' records joined in (LOGIKA §19.6): written while a call rings, they may come after its row
        combine(read, hidden, notes) { calls, gone, records ->
            if (calls == null) HistoryState.NoAccess else HistoryState.Ready(ScreeningRecords.attach(Recents.unified(if (gone.isEmpty()) calls else calls.filter { it.id !in gone }), records))
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), HistoryState.Loading)

    fun hasAccess(): Boolean = context.checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED

    /** Voicemails in the call log (the dialer role grants it, SPEC §17.3). */
    private fun hasVoicemailAccess(): Boolean = context.checkSelfPermission(READ_VOICEMAIL) == PackageManager.PERMISSION_GRANTED

    /** Back on screen, or after the permission dialog or the role: access may have changed meanwhile. */
    fun refreshAccess() {
        access.value = hasAccess()
    }

    private suspend fun read(): List<CallEntry> = withContext(Dispatchers.IO) {
        val columns = arrayOf(
            Calls._ID, Calls.NUMBER, Calls.NUMBER_PRESENTATION, Calls.TYPE, Calls.DATE, Calls.DURATION,
            Calls.PHONE_ACCOUNT_ID, Calls.PHONE_ACCOUNT_COMPONENT_NAME, Calls.FEATURES, Calls.NEW, Calls.IS_READ, Calls.MISSED_REASON, Calls.BLOCK_REASON,
            Calls.VOICEMAIL_URI, Calls.TRANSCRIPTION, Calls.POST_DIAL_DIGITS,
        )
        val calls = ArrayList<CallEntry>()
        // Voicemails only through the call log's voicemail address, and only for a holder of READ_VOICEMAIL (else the query throws);
        // without the deleted ones, which stay until their source has deleted them on the server (as AOSP's dialer reads)
        val voicemails = hasVoicemailAccess()
        val uri = if (voicemails) Calls.CONTENT_URI_WITH_VOICEMAIL else Calls.CONTENT_URI
        val selection = if (voicemails) "${VoicemailContract.Voicemails.DELETED} = 0" else null
        context.contentResolver.query(uri, columns, selection, null, "${Calls.DATE} DESC")?.use { c ->
            val id = c.getColumnIndexOrThrow(Calls._ID)
            val number = c.getColumnIndexOrThrow(Calls.NUMBER)
            val presentation = c.getColumnIndexOrThrow(Calls.NUMBER_PRESENTATION)
            val type = c.getColumnIndexOrThrow(Calls.TYPE)
            val date = c.getColumnIndexOrThrow(Calls.DATE)
            val duration = c.getColumnIndexOrThrow(Calls.DURATION)
            val account = c.getColumnIndexOrThrow(Calls.PHONE_ACCOUNT_ID)
            val component = c.getColumnIndexOrThrow(Calls.PHONE_ACCOUNT_COMPONENT_NAME)
            val features = c.getColumnIndexOrThrow(Calls.FEATURES)
            val new = c.getColumnIndexOrThrow(Calls.NEW)
            val read = c.getColumnIndexOrThrow(Calls.IS_READ)
            val missed = c.getColumnIndexOrThrow(Calls.MISSED_REASON)
            val block = c.getColumnIndexOrThrow(Calls.BLOCK_REASON)
            val voicemail = c.getColumnIndexOrThrow(Calls.VOICEMAIL_URI)
            val transcription = c.getColumnIndexOrThrow(Calls.TRANSCRIPTION)
            val postDial = c.getColumnIndexOrThrow(Calls.POST_DIAL_DIGITS)
            while (c.moveToNext()) {
                val kind = kind(c.getInt(type)) ?: continue
                val bits = c.getInt(features)
                calls += CallEntry(
                    id = c.getLong(id),
                    number = c.getString(number).orEmpty(),
                    presentation = presentation(c.getInt(presentation)),
                    kind = kind,
                    date = c.getLong(date),
                    duration = c.getLong(duration),
                    account = SimAccounts.keyOf(c.getString(component), c.getString(account)),
                    wifi = bits and Calls.FEATURES_WIFI != 0,
                    hd = bits and Calls.FEATURES_HD_CALL != 0,
                    volte = bits and Calls.FEATURES_VOLTE != 0,
                    rtt = bits and Calls.FEATURES_RTT != 0,
                    // As Telecom counts them: new and not read (another app may have read it without clearing new)
                    unseen = kind == CallKind.MISSED && c.getInt(new) == 1 && (c.isNull(read) || c.getInt(read) == 0),
                    missedReasons = if (kind == CallKind.MISSED) missedReasons(c.getLong(missed)) else emptyList(),
                    blockReason = if (kind == CallKind.BLOCKED) blockReason(c.getInt(block)) else null,
                    voicemailUri = if (kind == CallKind.VOICEMAIL) c.getString(voicemail)?.takeIf { it.isNotBlank() } else null,
                    transcription = if (kind == CallKind.VOICEMAIL) c.getString(transcription)?.takeIf { it.isNotBlank() } else null,
                    unheard = kind == CallKind.VOICEMAIL && (c.isNull(read) || c.getInt(read) == 0),
                    postDial = c.getString(postDial).orEmpty(),
                )
            }
        }
        calls
    }

    /**
     * Deletes [ids] with Undo: they leave the lists at once, the storage is told on [commit] (the
     * snackbar gone, the app left). One delete waits at a time: the next one carries out the one
     * before. Returns the delete, which [undo] and [commit] take, so the snackbar of an earlier delete
     * never acts on a later one.
     */
    fun delete(ids: Collection<Long>): Deletion {
        commit()
        val deletion = Deletion(ids.toSet())
        hidden.update { it + deletion.ids }
        _waiting.value = deletion
        return deletion
    }

    /** Takes [deletion] back, if it still waits. */
    fun undo(deletion: Deletion) {
        if (_waiting.value !== deletion) return
        _waiting.value = null
        hidden.update { it - deletion.ids }
    }

    /** Carries out [deletion] if it still waits; without one, whatever waits (the app left). */
    fun commit(deletion: Deletion? = null) {
        val current = _waiting.value ?: return
        if (deletion != null && current !== deletion) return
        _waiting.value = null
        val ids = current.ids
        scope.launch {
            try {
                remove(ids)
                afterRemoved()
                // Out of sight until the lists' next read no longer has them
                awaitGone(ids)
            } catch (_: Exception) {
                // Access gone or the storage refused: the calls show again, as they are still there
            } finally {
                hidden.update { it - ids }
            }
        }
    }

    /** Deletes [ids] at once, without Undo (the whole history, after the user confirmed it). */
    fun deleteNow(ids: Collection<Long>) {
        commit()
        if (ids.isEmpty()) return
        hidden.update { it + ids }
        scope.launch {
            try {
                remove(ids.toSet())
                afterRemoved()
                awaitGone(ids.toSet())
            } catch (_: Exception) {
                // Refused: they show again
            } finally {
                hidden.update { it - ids.toSet() }
            }
        }
    }

    /**
     * The history's next read without [ids] (the lists read it again a moment after it changed), the
     * reads themselves, not the lists (which leave the hidden calls out already); at most a few seconds.
     * The lists' subscription is held meanwhile, so the reads go on.
     */
    private suspend fun awaitGone(ids: Set<Long>) = coroutineScope {
        val keep = launch { state.collect {} }
        try {
            withTimeoutOrNull(GONE_MS) { reads.first { calls -> calls != null && calls.none { it.id in ids } } }
        } finally {
            keep.cancel()
        }
    }

    /**
     * Deleted calls may have been missed calls not seen yet: their notifications follow (taken down,
     * never posted again), and Telecom's count goes to 0 when none is left new.
     */
    private suspend fun afterRemoved() {
        try {
            if (MissedCallNotifications.sync(context, postNew = false)) cancelMissedCallsNotification()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The history can't be read: the notifications stay as they are
        }
    }

    private suspend fun remove(ids: Set<Long>) = withContext(Dispatchers.IO) {
        // Two passes: the plain address deletes the calls (it never reaches a voicemail); then the voicemail address, where only voicemails are
        // left, marks them deleted for their source (which deletes them on the server and then the rows) – in one pass the provider would only
        // mark the calls among them too, never deleting them
        val addresses = listOfNotNull(Calls.CONTENT_URI, Calls.CONTENT_URI_WITH_VOICEMAIL.takeIf { hasVoicemailAccess() })
        for (uri in addresses) {
            // In chunks: SQLite takes a limited number of arguments
            for (chunk in ids.chunked(CHUNK)) {
                context.contentResolver.delete(uri, "${Calls._ID} IN (${chunk.joinToString(",") { "?" }})", chunk.map { it.toString() }.toTypedArray())
            }
        }
    }

    /** The calls a waiting delete (or one being carried out) keeps out of the lists. */
    fun hiddenIds(): Set<Long> = hidden.value

    /**
     * The missed calls not seen yet, newest first, without those a waiting delete hides (unless
     * [includeHidden]): what the missed-call notifications show. Throws when the history can't be read.
     */
    suspend fun unseenMissed(includeHidden: Boolean = false): List<CallEntry> {
        val gone = if (includeHidden) emptySet() else hidden.value
        // Keyed as Recents keys them: one caller, one notification
        return Recents.unified(read()).filter { it.unseen && it.id !in gone }
    }

    /** A voicemail was played (SPEC §17.3): heard, in the voicemail storage (the source tells the server). */
    fun markHeard(entry: CallEntry) {
        val uri = entry.voicemailUri ?: return
        if (!entry.unheard) return
        scope.launch(Dispatchers.IO) {
            try {
                context.contentResolver.update(uri.toUri(), ContentValues().apply { put(VoicemailContract.Voicemails.IS_READ, 1) }, null, null)
            } catch (_: RuntimeException) {
                // No write access: it stays unheard
            }
        }
    }

    /** The missed calls [ids] were seen (SPEC §6.3), in the background: see [markSeenNow]. */
    fun markSeen(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        scope.launch { markSeenNow(ids) }
    }

    /**
     * The missed calls [ids] were seen: no longer new, read. The missed-call notifications follow at
     * once (only taken down or updated, never posted again); when none is left new, Telecom's count
     * goes back to 0 too.
     */
    suspend fun markSeenNow(ids: Collection<Long>) = withContext(Dispatchers.IO) {
        try {
            val values = ContentValues().apply {
                put(Calls.NEW, 0)
                put(Calls.IS_READ, 1)
            }
            for (chunk in ids.chunked(CHUNK)) {
                context.contentResolver.update(Calls.CONTENT_URI, values, "${Calls._ID} IN (${chunk.joinToString(",") { "?" }})", chunk.map { it.toString() }.toTypedArray())
            }
            if (MissedCallNotifications.sync(context, postNew = false)) cancelMissedCallsNotification()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // No write access or not the default phone app (any more): they stay new
        }
    }

    /** Telecom's missed call count and notification go: the default phone app may (the role stands in for MODIFY_PHONE_STATE). */
    @SuppressLint("MissingPermission")
    private fun cancelMissedCallsNotification() {
        if (context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_DIALER) != true) return
        context.getSystemService(TelecomManager::class.java)?.cancelMissedCallsNotification()
    }

    private companion object {
        /** How long deleted calls stay out of sight at most, waiting for the next read. */
        const val GONE_MS = 3_000L
        const val CHUNK = 500

        /** `com.android.voicemail.permission.READ_VOICEMAIL` (no constant in Manifest.permission). */
        const val READ_VOICEMAIL = "com.android.voicemail.permission.READ_VOICEMAIL"

        fun kind(type: Int): CallKind? = when (type) {
            Calls.INCOMING_TYPE -> CallKind.INCOMING
            Calls.OUTGOING_TYPE -> CallKind.OUTGOING
            Calls.MISSED_TYPE -> CallKind.MISSED
            Calls.REJECTED_TYPE -> CallKind.REJECTED
            Calls.BLOCKED_TYPE -> CallKind.BLOCKED
            Calls.ANSWERED_EXTERNALLY_TYPE -> CallKind.ANSWERED_ELSEWHERE
            Calls.VOICEMAIL_TYPE -> CallKind.VOICEMAIL
            // A kind a later Android adds: left out rather than shown wrong
            else -> null
        }

        fun presentation(value: Int): Presentation = when (value) {
            Calls.PRESENTATION_RESTRICTED -> Presentation.RESTRICTED
            Calls.PRESENTATION_PAYPHONE -> Presentation.PAYPHONE
            Calls.PRESENTATION_UNKNOWN, Calls.PRESENTATION_UNAVAILABLE -> Presentation.UNKNOWN
            else -> Presentation.ALLOWED
        }

        /** The public bits only (LOGIKA §9.5); unknown ones, as `0x800000` on the owner's phone, are left out. */
        fun missedReasons(bits: Long): List<MissedReason> = buildList {
            if (bits and Calls.USER_MISSED_DND_MODE != 0L) add(MissedReason.DO_NOT_DISTURB)
            if (bits and Calls.USER_MISSED_LOW_RING_VOLUME != 0L) add(MissedReason.RINGER_LOW)
            if (bits and Calls.USER_MISSED_SHORT_RING != 0L) add(MissedReason.RANG_BRIEFLY)
            if (bits and Calls.USER_MISSED_CALL_SCREENING_SERVICE_SILENCED != 0L) add(MissedReason.SILENCED_BY_RULE)
        }

        fun blockReason(value: Int): BlockReason? = when (value) {
            Calls.BLOCK_REASON_BLOCKED_NUMBER -> BlockReason.LIST
            Calls.BLOCK_REASON_RESTRICTED_NUMBER, Calls.BLOCK_REASON_UNKNOWN_NUMBER -> BlockReason.RULE_PRIVATE
            Calls.BLOCK_REASON_NOT_IN_CONTACTS -> BlockReason.RULE_NOT_IN_CONTACTS
            else -> null
        }
    }
}
