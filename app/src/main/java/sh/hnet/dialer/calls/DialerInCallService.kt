package sh.hnet.dialer.calls

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallEndpoint
import android.telecom.InCallService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.model.CallModel
import sh.hnet.dialer.model.CallPhase
import sh.hnet.dialer.model.InCallScreen
import sh.hnet.dialer.model.RouteType
import sh.hnet.dialer.notify.CallNotifications
import sh.hnet.dialer.ui.incall.InCallActivity

/**
 * The app's in-call service (LOGIKA §6), bound by Telecom while this app is the default phone app and
 * a call exists: it hands the calls to the [CallStore], opens the in-call screen for a call being placed
 * (and, until 2b's incoming screen, for a ringing one), keeps the ongoing call notification as its
 * foreground notification (LOGIKA §6.7 point 5), and holds the proximity wake lock (§6.5).
 *
 * Ringing stays Telecom's (no `IN_CALL_SERVICE_RINGING`): the contact's ringtone and Do not disturb
 * keep working. An emergency call is never ours: Telecom binds the system dialer for it (§6.7 point 1).
 */
class DialerInCallService : InCallService() {
    private val app get() = application as DialerApplication
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var foreground = false
    private var proximity: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        app.calls.attach(this)
        val power = getSystemService(PowerManager::class.java)
        if (power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
            proximity = power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "sh.hnet.dialer:proximity").apply { setReferenceCounted(false) }
        }
        scope.launch {
            // The contacts are read while a call exists, for its name and avatar
            val region = app.contactSource.region()
            combine(app.calls.state, app.contactBook.state, app.preferences.listSettings) { snapshot, book, settings ->
                val call = InCallScreen.primary(snapshot.live)
                // The screen goes dark at the ear while the sound is in the earpiece and the call is being placed or under way
                val atEar = call != null && call.phase in setOf(CallPhase.CONNECTING, CallPhase.DIALING, CallPhase.ACTIVE) && snapshot.audio.current?.type == RouteType.EARPIECE
                proximity(atEar)
                // Only what the notification shows: the system drops updates past five a second, so nothing else may cause one
                call?.let {
                    val shown = it.copy(waitingTones = null, canMute = true, canHold = false, supportsHold = false, wifi = false, hd = false, emergency = false)
                    Ongoing(shown, Callers.of(this@DialerInCallService, it, book, region), settings.avatarColors)
                }
            }
                .distinctUntilChanged()
                .collectLatest { ongoing ->
                    if (ongoing == null) {
                        stopOngoing()
                        return@collectLatest
                    }
                    // The avatar may be a photo read from the storage: off the main thread
                    val notification = withContext(Dispatchers.IO) { CallNotifications.ongoing(this@DialerInCallService, ongoing.call, ongoing.caller, ongoing.manyColors) }
                    showOngoing(notification, ongoing)
                }
        }
    }

    /** Telecom hands the calls elsewhere (an emergency call, a car) or none is left: let go of them before Telecom marks them ended for this binding, so the screen never shows a call going on elsewhere as ended. */
    override fun onUnbind(intent: Intent?): Boolean {
        app.calls.detach(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        scope.cancel()
        proximity(false)
        stopOngoing()
        app.calls.detach(this)
        super.onDestroy()
    }

    /** What the ongoing notification shows; a change of anything else doesn't rebuild it. */
    private data class Ongoing(val call: CallModel, val caller: Caller, val manyColors: Boolean)

    private suspend fun showOngoing(notification: Notification, ongoing: Ongoing) {
        if (!foreground) {
            try {
                startForeground(CallNotifications.ID_ONGOING, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
                foreground = true
            } catch (_: RuntimeException) {
                // Refused (the role lost meanwhile): the system takes a CallStyle only from a foreground service, so a plain notification
                val plain = withContext(Dispatchers.IO) { CallNotifications.ongoing(this@DialerInCallService, ongoing.call, ongoing.caller, ongoing.manyColors, callStyle = false) }
                try {
                    getSystemService(NotificationManager::class.java).notify(CallNotifications.ID_ONGOING, plain)
                } catch (_: RuntimeException) {
                    // Not even that: the call goes on, the in-call screen and the call bar still lead to it
                }
            }
            return
        }
        try {
            getSystemService(NotificationManager::class.java).notify(CallNotifications.ID_ONGOING, notification)
        } catch (_: RuntimeException) {
            // Never at the cost of the call
        }
    }

    private fun stopOngoing() {
        if (foreground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foreground = false
        }
        getSystemService(NotificationManager::class.java).cancel(CallNotifications.ID_ONGOING)
    }

    // Held as long as the call is at the ear, which has no length to time out by; released when the route or the call changes and when the service goes
    @SuppressLint("WakelockTimeout", "Wakelock")
    private fun proximity(on: Boolean) {
        val lock = proximity ?: return
        if (on && !lock.isHeld) {
            lock.acquire()
        } else if (!on && lock.isHeld) {
            // Back only once the phone is away from the ear
            lock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
        }
    }

    override fun onCallAdded(call: Call) {
        val model = app.calls.added(call)
        // Placed from anywhere (this app, another app, a link): the in-call screen opens; a ringing call too, until 2b's incoming screen
        if (model.live) openScreen()
    }

    override fun onCallRemoved(call: Call) = app.calls.removed(call)

    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) = app.calls.endpointsChanged(availableEndpoints)

    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) = app.calls.endpointChanged(callEndpoint)

    override fun onMuteStateChanged(isMuted: Boolean) = app.calls.muteChanged(isMuted)

    override fun onCanAddCallChanged(canAddCall: Boolean) = app.calls.canAddCallChanged(canAddCall)

    /** The system asks for the call's screen (its call chip, a second press of Call). */
    override fun onBringToForeground(showDialpad: Boolean) = openScreen(showDialpad)

    /** Telecom binds this service with the right to start activities from the background. */
    private fun openScreen(keypad: Boolean = false) {
        try {
            startActivity(Intent(this, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(InCallActivity.EXTRA_SHOW_KEYPAD, keypad))
        } catch (_: RuntimeException) {
            // Refused: the notification still leads to the call
        }
    }
}
