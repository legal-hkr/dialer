package sh.hnet.dialer.ui.incall

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import sh.hnet.dialer.ui.theme.DialerTheme

/**
 * The in-call screen's own activity (SPEC §13), in a task of its own so it shows over whatever the
 * user was doing and over the lock screen, and goes back there when the call ends. It shows what the
 * [sh.hnet.dialer.calls.CallStore] holds and closes itself when there is nothing left to show.
 */
class InCallActivity : ComponentActivity() {
    /** Requests for the keypad (the system's "show the dialpad"); the screen opens it on each. */
    private var keypadRequests by mutableIntStateOf(0)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SHOW_KEYPAD, false)) keypadRequests++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_SHOW_KEYPAD, false)) keypadRequests++
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Over the lock screen, and the screen on for a call being placed or ringing (SPEC §13.6)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setContent {
            DialerTheme {
                InCallContent(keypadRequests, onFinish = ::finish)
            }
        }
    }

    companion object {
        /** Open with the in-call keypad shown. */
        const val EXTRA_SHOW_KEYPAD = "sh.hnet.dialer.extra.SHOW_KEYPAD"
    }
}
