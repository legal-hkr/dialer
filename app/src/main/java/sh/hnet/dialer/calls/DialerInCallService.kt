package sh.hnet.dialer.calls

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallEndpoint
import android.telecom.InCallService
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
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
import sh.hnet.dialer.R
import sh.hnet.dialer.model.CallModel
import sh.hnet.dialer.model.CallPhase
import sh.hnet.dialer.model.InCallScreen
import sh.hnet.dialer.model.Presentation
import sh.hnet.dialer.model.RouteType
import sh.hnet.dialer.notify.CallNotifications
import sh.hnet.dialer.ui.incall.InCallActivity
import sh.hnet.dialer.ui.incall.conferenceName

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
    // Nothing that fails in the notification's pipeline may take the process – and with it the call's screen – down
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, _ -> })
    private var foreground = false
    private val main = Handler(Looper.getMainLooper())

    /** The id the call's notification is under now (ringing or ongoing); null with none. */
    private var shownId: Int? = null

    /** The ringing call whose notification has popped up since its screen was last in front: its rebuilds don't pop up again. */
    private var poppedUp: Long? = null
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
            // The SIMs too, read off the main thread: the incoming notification names the SIM once they are known
            combine(app.calls.state, app.contactBook.state, app.preferences.listSettings, app.calls.screenShown, app.sims.state) { snapshot, book, settings, shown, sims ->
                // The screen's calls, not a conference's participants
                val call = InCallScreen.primary(snapshot.live.filter { !it.participant })
                // The screen goes dark at the ear while the sound is in the earpiece and the call is being placed or under way
                // (not while it waits for its SIM: the "Call with" sheet is in the hand; nor while an RTT call goes on: its conversation is typed in the hand)
                // (a call End and answer is answering is on its way to the ear: a cheek on End would decline it)
                val atEar = call != null && call.simChoices == null && !(call.rtt && call.phase == CallPhase.ACTIVE) &&
                    (call.phase in setOf(CallPhase.CONNECTING, CallPhase.DIALING, CallPhase.ACTIVE) || call.answering) && snapshot.audio.current?.type == RouteType.EARPIECE
                proximity(atEar)
                // Only what the notification shows: the system drops updates past five a second, so nothing else may cause one
                call?.let {
                    // Only what the notification shows: nothing else may rebuild it
                    val trimmed = it.copy(
                        waitingTones = null, canMute = true, canHold = false, supportsHold = false, wifi = false, hd = false, emergency = false, forwarded = false, forwardedFrom = null,
                        canMerge = false, canSeparate = false, canHangUpParticipant = false, canAddParticipant = false, canManage = false, merging = false, simChoices = null, canRespondViaText = false, quickResponses = null,
                        answering = false,
                    )
                    // A ringing call pops up only while its screen isn't in front, and never one the rules silenced (LOGIKA §19.5)
                    val headsUp = it.phase == CallPhase.RINGING && !shown && !it.silencedByRule
                    // A name that can't be worked out (the contacts, the geocoder) never stops the notification – nor the next call's: an exception here would end the whole pipeline for the process
                    val caller = try {
                        if (it.conference) {
                            Caller(conferenceName(this@DialerInCallService, snapshot.live.count { child -> child.parentId == it.id }), null, null, null)
                        } else {
                            Callers.of(this@DialerInCallService, it, book, region)
                        }
                    } catch (_: RuntimeException) {
                        Caller(it.number?.takeIf { number -> it.presentation == Presentation.ALLOWED && number.isNotBlank() } ?: getString(R.string.label_unknown_caller), null, null, null)
                    }
                    // Two SIMs: the SIM it rings on, in the incoming notification's text (SPEC §12.2)
                    val sim = if (it.phase == CallPhase.RINGING && sims.accounts.size > 1) sims.account(it.account)?.name else null
                    Ongoing(trimmed, caller, settings.avatarColors, headsUp, sim)
                }
            }
                .distinctUntilChanged()
                .collectLatest { ongoing ->
                    if (ongoing == null) {
                        stopOngoing()
                        return@collectLatest
                    }
                    // One emission that fails is skipped; the pipeline – the notification, the proximity lock – goes on with the next
                    val popping = ongoing.call.phase == CallPhase.RINGING && ongoing.headsUp
                    if (!popping) poppedUp = null
                    val alertOnce = poppedUp == ongoing.call.id
                    try {
                        // The avatar may be a photo read from the storage: off the main thread
                        val notification = withContext(Dispatchers.IO) {
                            try {
                                if (ongoing.call.phase == CallPhase.RINGING) {
                                    CallNotifications.incoming(this@DialerInCallService, ongoing.call, ongoing.caller, ongoing.manyColors, ongoing.headsUp, alertOnce, ongoing.sim)
                                } else {
                                    CallNotifications.ongoing(this@DialerInCallService, ongoing.call, ongoing.caller, ongoing.manyColors)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: RuntimeException) {
                                // CallStyle refused it (an empty name, a bad picture): the plain notification still keeps the call's service, and a ringing call, which it can't answer, gets its screen at once (not one the rules silenced)
                                if (ongoing.call.phase == CallPhase.RINGING && !ongoing.call.silencedByRule) withContext(Dispatchers.Main) { openScreen() }
                                CallNotifications.ongoing(this@DialerInCallService, ongoing.call, ongoing.caller, ongoing.manyColors, callStyle = false)
                            }
                        }
                        showOngoing(notification, ongoing, alertOnce)
                        if (popping) poppedUp = ongoing.call.id
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: RuntimeException) {
                        // A ringing call left with no notification at all still gets its screen
                        if (ongoing.call.phase == CallPhase.RINGING && !ongoing.call.silencedByRule) openScreen()
                    }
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
    private data class Ongoing(val call: CallModel, val caller: Caller, val manyColors: Boolean, val headsUp: Boolean, val sim: String? = null)

    /**
     * The call's notification as the foreground service's: a ringing call under its own id, so it is
     * posted anew whenever a call starts ringing – the system fires a full-screen intent only for a new
     * notification, never for an update (call waiting turns the ongoing call's into the ringing one's).
     */
    private suspend fun showOngoing(notification: Notification, ongoing: Ongoing, alertOnce: Boolean) {
        val manager = getSystemService(NotificationManager::class.java)
        val id = if (ongoing.call.phase == CallPhase.RINGING) CallNotifications.ID_INCOMING else CallNotifications.ID_ONGOING
        // A new id, or the foreground start refused before: (again) as the foreground notification
        if (id != shownId || !foreground) {
            try {
                startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
                foreground = true
            } catch (_: RuntimeException) {
                // Refused (the role lost meanwhile): outside a foreground service the system takes a CallStyle only with a full-screen intent, which a ringing call has when it may pop up; any other gets a plain notification (a call the rules silenced never pops up, nor one whose screen is in front)
                val fallback = withContext(Dispatchers.IO) {
                    if (ongoing.call.phase == CallPhase.RINGING && ongoing.headsUp) {
                        CallNotifications.incoming(this@DialerInCallService, ongoing.call, ongoing.caller, ongoing.manyColors, headsUp = true, alertOnce = alertOnce, sim = ongoing.sim)
                    } else {
                        CallNotifications.ongoing(this@DialerInCallService, ongoing.call, ongoing.caller, ongoing.manyColors, callStyle = false)
                    }
                }
                try {
                    manager.notify(id, fallback)
                } catch (_: RuntimeException) {
                    // Not even that: the call goes on, the in-call screen and the call bar still lead to it; a ringing call gets its screen
                    if (ongoing.call.phase == CallPhase.RINGING && !ongoing.call.silencedByRule) openScreen()
                }
            }
            // The other id's notification is no longer the foreground one: gone
            shownId?.takeIf { it != id }?.let(manager::cancel)
            shownId = id
            return
        }
        try {
            manager.notify(id, notification)
        } catch (_: RuntimeException) {
            // Never at the cost of the call
        }
    }

    private fun stopOngoing() {
        if (foreground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foreground = false
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.cancel(CallNotifications.ID_ONGOING)
        manager.cancel(CallNotifications.ID_INCOMING)
        shownId = null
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
        // The calling accounts read again (one enabled or added since the app was last opened, a VoIP one): the SIM chip and the notification name the right one
        app.sims.refresh()
        val model = app.calls.added(call)
        // An emergency call this service sees (only when Dialer is the system's phone app): the rules pause too
        if (model.emergency) {
            try {
                app.screeningJournal.emergencyPlaced()
            } catch (_: Throwable) {
            }
        }
        // Placed from anywhere (this app, another app, a link): the in-call screen opens. A ringing call opens it through its
        // notification's full-screen intent (locked, screen off) or pops up over what the user is doing (SPEC §12.2) – unless
        // the notification can't, which must never leave a ringing call with nothing to answer it on
        // Not for a conference's participant or the conference itself: those come and go while the screen is the user's to open
        // A call the rules silenced only sits in the shade (LOGIKA §19.5)
        // Posted: the screen's turn-screen-on flag follows the store's calls, which it hears only after this update
        if (model.live && !model.participant && !model.conference && (model.phase != CallPhase.RINGING || (!model.silencedByRule && ringingNeedsScreen()))) main.post { if (app.calls.state.value.live.any { it.id == model.id }) openScreen() }
    }

    /**
     * A ringing call's notification can't reach the user: notifications or the incoming channel blocked
     * or turned down (no heads-up, no full screen), or, on a locked or dark phone, the full-screen
     * intent taken away (LOGIKA D3).
     */
    private fun ringingNeedsScreen(): Boolean {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(CallNotifications.CHANNEL_INCOMING)
        if (!manager.areNotificationsEnabled() || channel == null || channel.importance < NotificationManager.IMPORTANCE_HIGH) return true
        val away = !getSystemService(PowerManager::class.java).isInteractive || getSystemService(KeyguardManager::class.java).isKeyguardLocked
        return away && !manager.canUseFullScreenIntent()
    }

    /** A volume key silenced Telecom's ringer. */
    override fun onSilenceRinger() = app.calls.ringerSilenced()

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
