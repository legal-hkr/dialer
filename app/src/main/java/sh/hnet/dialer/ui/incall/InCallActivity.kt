package sh.hnet.dialer.ui.incall

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.calls.CallStore
import sh.hnet.dialer.model.CallPhase
import sh.hnet.dialer.ui.theme.DialerTheme

/**
 * The in-call screen's own activity (SPEC §13), in a task of its own so it shows over whatever the
 * user was doing and over the lock screen, and goes back there when the call ends. It shows what the
 * [sh.hnet.dialer.calls.CallStore] holds and closes itself when there is nothing left to show.
 */
class InCallActivity : ComponentActivity() {
    /** Requests for the keypad (the system's "show the dialpad"); the screen opens it on each. */
    private var keypadRequests by mutableIntStateOf(0)

    private val store get() = (application as DialerApplication).calls

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SHOW_KEYPAD, false)) keypadRequests++
        answer(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) {
            if (intent.getBooleanExtra(EXTRA_SHOW_KEYPAD, false)) keypadRequests++
            answer(intent)
        }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Over the lock screen, and the screen on for a call being placed or ringing (SPEC §13.6)
        setShowWhenLocked(true)
        // Kept current with the calls, not set as an intent arrives: the system decides a launch with the flag as it stands then
        // (only when it changes: each call is a binder call on the main thread)
        lifecycleScope.launch { store.state.map(::wakes).distinctUntilChanged().collect(::setTurnScreenOn) }
        setContent {
            DialerTheme {
                InCallContent(keypadRequests, onFinish = ::finish)
            }
        }
    }

    // In front of the user: a ringing call needs no heads-up then
    override fun onStart() {
        super.onStart()
        store.screenShown.value = true
        store.screenBack()
    }

    override fun onStop() {
        store.screenShown.value = false
        if (!isFinishing && !isChangingConfigurations) store.screenLeft()
        super.onStop()
    }

    // Closing for good (not recreated): an ended call it was showing doesn't come back on the next screen; done as it leaves, before a new screen can show a call of its own
    override fun onPause() {
        if (isFinishing) store.dismissEnded()
        super.onPause()
    }

    /** The screen turns on as this opens only for a call being placed or ringing (not one the rules silenced): the system opens it for a call going on too (its call chip, a second press of Call), maybe in a pocket. */
    private fun wakes(snapshot: CallStore.Snapshot): Boolean = snapshot.live.any { it.phase in WAKING && !it.silencedByRule }

    /** Answer from the notification (SPEC §19.2): the call it named, if it still rings. */
    private fun answer(intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ANSWER, -1)
        if (id < 0) return
        // Once: a recreated activity must not answer again
        intent.removeExtra(EXTRA_ANSWER)
        if (store.state.value.live.any { it.id == id && it.phase == CallPhase.RINGING }) store.answer(id)
    }

    companion object {
        /** Open with the in-call keypad shown. */
        const val EXTRA_SHOW_KEYPAD = "sh.hnet.dialer.extra.SHOW_KEYPAD"

        /** Open and answer this call (the notification's Answer). */
        const val EXTRA_ANSWER = "sh.hnet.dialer.extra.ANSWER"

        private val WAKING = setOf(CallPhase.CONNECTING, CallPhase.DIALING, CallPhase.RINGING)
    }
}
