package sh.hnet.dialer.data

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.VoicemailContract
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import sh.hnet.dialer.model.VoicemailSource
import sh.hnet.dialer.model.VoicemailSource.Configuration

/**
 * The visual voicemail sources' states in the system's voicemail storage (`VoicemailContract.Status`,
 * written by the carrier's voicemail app), observed while someone looks; empty without access or
 * without any source (voicemail by number, as Orange's).
 */
class VoicemailStatusSource(private val context: Context, scope: CoroutineScope) {
    private val changes = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        try {
            context.contentResolver.registerContentObserver(VoicemailContract.Status.CONTENT_URI, true, observer)
        } catch (_: SecurityException) {
            // No voicemail access: read once
        }
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }

    private val refreshes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Read again: on every return to the app (the role may have come back). */
    fun refresh() {
        refreshes.tryEmit(Unit)
    }

    val state: StateFlow<List<VoicemailSource>> = merge(changes, refreshes).onStart { emit(Unit) }
        .map { read() }
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private fun read(): List<VoicemailSource> = try {
        val columns = arrayOf(VoicemailContract.Status.SOURCE_PACKAGE, VoicemailContract.Status.CONFIGURATION_STATE, VoicemailContract.Status.QUOTA_OCCUPIED, VoicemailContract.Status.QUOTA_TOTAL)
        val list = ArrayList<VoicemailSource>()
        context.contentResolver.query(VoicemailContract.Status.CONTENT_URI, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val configuration = when (if (c.isNull(1)) -1 else c.getInt(1)) {
                    VoicemailContract.Status.CONFIGURATION_STATE_OK -> Configuration.OK
                    VoicemailContract.Status.CONFIGURATION_STATE_CONFIGURING -> Configuration.CONFIGURING
                    VoicemailContract.Status.CONFIGURATION_STATE_FAILED -> Configuration.FAILED
                    else -> Configuration.OTHER
                }
                val quota: (Int) -> Int? = { index -> if (c.isNull(index)) null else c.getInt(index).takeIf { it != VoicemailContract.Status.QUOTA_UNAVAILABLE } }
                list += VoicemailSource(c.getString(0).orEmpty(), configuration, quota(2), quota(3))
            }
        }
        list
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    /** Try again (SPEC §17.3): asks the source to sync – its setup is retried with it. */
    fun retry(source: VoicemailSource) {
        try {
            context.sendBroadcast(Intent(VoicemailContract.ACTION_SYNC_VOICEMAIL).setPackage(source.sourcePackage))
        } catch (_: RuntimeException) {
            // Nothing takes it: the card stays
        }
    }
}
