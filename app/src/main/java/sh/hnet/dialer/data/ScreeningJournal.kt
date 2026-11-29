package sh.hnet.dialer.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.PersistableBundle
import android.provider.CallLog.Calls
import android.telephony.CarrierConfigManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import sh.hnet.dialer.model.EmergencyPause
import sh.hnet.dialer.model.ScreeningRecord
import sh.hnet.dialer.model.ScreeningRecords

// A damaged file starts over empty rather than taking the process – and the screening service's answers – down
private val Context.screening by preferencesDataStore("screening", corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() })

/**
 * What Dialer's rules keep beyond the settings (LOGIKA §19.4, §19.6): when the pause after an emergency
 * call placed here ends, and the record of each call the rules stopped, silenced or would have during
 * the pause, for the history to say why. Data, not settings: Restore defaults leaves it.
 */
class ScreeningJournal(private val context: Context, private val scope: CoroutineScope, private val unlock: UserUnlock) {
    /** A read of the store failed (it is tried again): until one succeeds, the screening service doesn't wait for it. */
    @Volatile
    private var failing = false

    // Read once the phone was unlocked (UserUnlock): before, no pause and no records
    private val data = unlock.gate(
        context.screening.data.retryWhen { cause, _ ->
            if (cause is CancellationException) return@retryWhen false
            failing = true
            delay(RETRY_MS)
            true
        },
        emptyPreferences(),
    ).onEach { failing = false }

    /** The stored pause as read: [Stored.end] null before any pause; the whole null until the store's first read. */
    private val stored: StateFlow<Stored?> = data.map { Stored(it[PAUSE_END]) }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, null)

    private data class Stored(val end: Long?)

    /** The end of the latest emergency pause recorded here (it may be over); null before any or until read. */
    val pauseEnd: StateFlow<Long?> = stored.map { it?.end }.stateIn(scope, SharingStarted.Eagerly, null)

    /** The rules' records, newest first. */
    val records: StateFlow<List<ScreeningRecord>> = data.map { ScreeningRecords.decode(it[RECORDS]) }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * An emergency call placed through Dialer, now: Dialer's rules pause for the carrier's window, as
     * the system pauses its list. Written before the call goes out; a later pause never shortens one going on.
     */
    fun emergencyPlaced() {
        // Only the moment here: the carrier's window is asked of the phone process off the caller's thread, so nothing delays the call
        val at = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) {
            try {
                val end = EmergencyPause.until(at, carrierWindow()) ?: return@launch
                // Placed before the first unlock: written once unlocked, the pause counted from the call all the same
                unlock.unlocked.first { it }
                context.screening.edit { prefs ->
                    val now = System.currentTimeMillis()
                    // A stored end further than any window can reach (a clock that was wrong) is no pause to keep
                    val kept = prefs[PAUSE_END]?.takeIf { it - now <= EmergencyPause.MAX_MS }
                    if (kept == null || kept < end) prefs[PAUSE_END] = end
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Not written: the rules go on as before
            }
        }
    }

    /**
     * Whether the rules are paused at [now]: an emergency call placed here, or one the call log keeps (on
     * carriers that log them; Orange doesn't). Asked by the screening service, on its thread, for each call
     * a rule would stop. Null when it can't be told: the store not read within a moment on a cold start –
     * the call rings then, as on any doubt.
     */
    fun pausedAt(now: Long): Boolean? {
        val read = stored.value ?: if (failing) return null else runBlocking { withTimeoutOrNull(COLD_READ_MS) { stored.filterNotNull().first() } } ?: return null
        return EmergencyPause.current(listOfNotNull(read.end, loggedPauseEnd(now)), now) != null
    }

    /** The end of the pause going on at [now], for the screens (off the main thread: it may read the call log). */
    fun pauseEndAt(now: Long): Long? {
        return EmergencyPause.current(listOfNotNull(pauseEnd.value, loggedPauseEnd(now)), now)
    }

    /** The end of the pause after an emergency call in the call log; asked of the carrier only where it logs them (not Orange). */
    private fun loggedPauseEnd(now: Long): Long? {
        if (!logsEmergencyCalls()) return null
        val window = carrierWindow()
        // The window as the pause takes it (0: no pause at all)
        val span = EmergencyPause.until(0L, window) ?: return null
        return loggedEmergency(now, span)?.let { EmergencyPause.until(it, window) }
    }

    /** Keeps [record] (the newest 500 of 90 days). */
    fun record(record: ScreeningRecord) {
        scope.launch {
            try {
                context.screening.edit { prefs ->
                    val kept = ScreeningRecords.trim(listOf(record) + ScreeningRecords.decode(prefs[RECORDS]), System.currentTimeMillis())
                    prefs[RECORDS] = ScreeningRecords.encode(kept)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Not kept: the history says less
            }
        }
    }

    /**
     * The carrier's window after an emergency call (`KEY_DURATION_BLOCKING_DISABLED_AFTER_EMERGENCY_INT`,
     * seconds) of the SIM calls go out on; null when it can't be read (the default then).
     */
    private fun carrierWindow(): Int? = CarrierConfigManager.KEY_DURATION_BLOCKING_DISABLED_AFTER_EMERGENCY_INT.let { key -> carrierConfig(key)?.getInt(key) }

    /** Whether the carrier's calls to emergency numbers go into the call log (`KEY_ALLOW_EMERGENCY_NUMBERS_IN_CALL_LOG_BOOL`; Orange: no). */
    private fun logsEmergencyCalls(): Boolean = CarrierConfigManager.KEY_ALLOW_EMERGENCY_NUMBERS_IN_CALL_LOG_BOOL.let { key -> carrierConfig(key)?.getBoolean(key) } == true

    /** The carrier configuration holding [key] of the SIM calls go out on; null when it can't be read. */
    private fun carrierConfig(key: String): PersistableBundle? = if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) null else try {
        val sub = SubscriptionManager.getDefaultVoiceSubscriptionId().takeIf { it != SubscriptionManager.INVALID_SUBSCRIPTION_ID }
            ?: SubscriptionManager.getDefaultSubscriptionId()
        context.getSystemService(CarrierConfigManager::class.java)?.getConfigForSubId(sub, key)?.takeIf { it.containsKey(key) }
    } catch (_: RuntimeException) {
        // No telephony, no permission
        null
    }

    /** The latest emergency call of the last [span] ms in the call log. */
    private fun loggedEmergency(now: Long, span: Long): Long? {
        if (context.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return null
        return try {
            val telephony = context.getSystemService(TelephonyManager::class.java) ?: return null
            context.contentResolver.query(
                Calls.CONTENT_URI, arrayOf(Calls.NUMBER, Calls.DATE), "${Calls.TYPE} = ? AND ${Calls.DATE} > ?",
                arrayOf(Calls.OUTGOING_TYPE.toString(), (now - span).toString()), "${Calls.DATE} DESC",
            )?.use { c ->
                val checked = HashMap<String, Boolean>()
                while (c.moveToNext()) {
                    val number = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                    if (checked.getOrPut(number) { telephony.isEmergencyNumber(number) }) return c.getLong(1)
                }
                null
            }
        } catch (_: RuntimeException) {
            null
        }
    }

    private companion object {
        val PAUSE_END = longPreferencesKey("pause_end")
        val RECORDS = stringPreferencesKey("records")
        const val RETRY_MS = 1_000L

        /** At most this long for the stored pause on a cold start; then the call rings. */
        const val COLD_READ_MS = 1_500L
    }
}
