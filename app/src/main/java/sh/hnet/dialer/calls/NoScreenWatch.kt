package sh.hnet.dialer.calls

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.telecom.TelecomManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.phone.SystemDialer
import sh.hnet.dialer.ui.incall.InCallActivity

/**
 * An emergency call this app placed that runs with no screen at all (LOGIKA D7): Telecom gives every
 * emergency call to the system's phone app, and when that app is disabled or gone nothing shows it.
 * The app can't control such a call (only an in-call service can), but it can say what is going on and
 * how to end it: the in-call screen shows a board in the emergency screen's look, with its buttons off.
 *
 * Watched from the moment this app places an emergency number until the phone is idle again: the
 * call is taken as screenless when the phone is off-hook, this app's in-call service holds no call (for
 * a moment: Telecom needs it to move the calls) and the system's phone app can't take it. Checked again
 * every moment while that may still come (a call this app showed before Telecom moved it away). The
 * call bar leads back to the board while it lasts.
 */
class NoScreenWatch(private val app: DialerApplication) {

    /** The screenless call: since when (wall clock) and the number this app placed. */
    data class Orphan(val since: Long, val number: String)

    private val _orphan = MutableStateFlow<Orphan?>(null)
    val orphan: StateFlow<Orphan?> = _orphan.asStateFlow()

    private val main = Handler(Looper.getMainLooper())
    private val telephony get() = app.getSystemService(TelephonyManager::class.java)
    private var listening = false

    /** The emergency number this app placed, until the call it started ends. */
    private var placed: String? = null
    private var offHookAt = 0L

    private val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) {
            when (state) {
                TelephonyManager.CALL_STATE_OFFHOOK -> if (offHookAt == 0L) {
                    offHookAt = System.currentTimeMillis()
                    main.postDelayed(check, SETTLE_MS)
                }
                // Registering reports the current state: idle before the call has started says nothing yet
                TelephonyManager.CALL_STATE_IDLE -> if (offHookAt != 0L) stop()
            }
        }
    }

    /**
     * A call that never went off-hook: nothing left to watch once Telecom has no call at all (it failed
     * at once). One still connecting (an emergency call from airplane mode waits for the radio) keeps the watch.
     */
    private val giveUp: Runnable = Runnable {
        if (offHookAt != 0L) return@Runnable
        if (inCall()) main.postDelayed(giveUp, START_MS) else stop()
    }

    private val check: Runnable = Runnable {
        val number = placed ?: return@Runnable
        if (_orphan.value != null) return@Runnable
        // Ours for now (or the system dialer has it): asked again in a moment, as Telecom may still move it away from this app –
        // for a while only, so a later call the watch outlived is never taken for the emergency call
        if (app.calls.state.value.live.isNotEmpty() || !roleHeld() || !SystemDialer.unavailable(app)) {
            if (System.currentTimeMillis() - offHookAt < WINDOW_MS) main.postDelayed(check, SETTLE_MS) else stop()
            return@Runnable
        }
        _orphan.value = Orphan(offHookAt, number)
        try {
            app.startActivity(Intent(app, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: RuntimeException) {
            // Refused: the call bar leads to the board (a start the system blocks from the background is dropped silently anyway)
        }
    }

    private fun inCall(): Boolean = try {
        app.getSystemService(TelecomManager::class.java)?.isInCall == true
    } catch (_: SecurityException) {
        false
    }

    /** This app placed emergency [number]: watch the phone until that call is over. */
    fun placed(number: String) {
        placed = number
        main.removeCallbacks(giveUp)
        main.postDelayed(giveUp, START_MS)
        if (listening) return
        if (app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        try {
            telephony.registerTelephonyCallback(app.mainExecutor, callback)
            listening = true
        } catch (_: RuntimeException) {
            // No telephony or no permission after all: nothing to watch
        }
    }

    private fun stop() {
        main.removeCallbacks(check)
        main.removeCallbacks(giveUp)
        if (listening) telephony.unregisterTelephonyCallback(callback)
        listening = false
        placed = null
        offHookAt = 0L
        _orphan.value = null
    }

    private fun roleHeld(): Boolean = app.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_DIALER) == true

    private companion object {
        /** Long enough for Telecom to bind the system's phone app, or this app's service for an ordinary call. */
        const val SETTLE_MS = 2_000L

        /** How long after going off-hook the call may still turn out to have no screen. */
        const val WINDOW_MS = 60_000L

        /** How often a call placed but not yet off-hook is looked at again. */
        const val START_MS = 30_000L
    }
}
