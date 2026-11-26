package sh.hnet.dialer

import android.app.role.RoleManager
import android.content.Intent
import android.os.Bundle
import android.provider.CallLog
import android.telecom.PhoneAccount
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import sh.hnet.dialer.about.WhatsNew
import sh.hnet.dialer.model.NumberInput
import sh.hnet.dialer.ui.DestinationRequest
import sh.hnet.dialer.ui.DialerApp
import sh.hnet.dialer.ui.Tab
import sh.hnet.dialer.ui.theme.DialerTheme

class MainActivity : ComponentActivity() {

    /** The destination an intent asked for; the shell follows changes. */
    private val request = mutableStateOf<DestinationRequest?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /**
     * The phone app's intents (SPEC §3.2): `tel:` and the dial action open the Keypad with the number
     * filled in, never calling it; "show the call history" opens Recents. The launcher keeps the last
     * destination.
     */
    private fun handle(intent: Intent?) {
        // Reopened from Recents (after a reboot, say): the old link is not asked again
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val tab = when (intent.action) {
            Intent.ACTION_DIAL, Intent.ACTION_VIEW -> {
                if (intent.data?.scheme == PhoneAccount.SCHEME_TEL) {
                    val number = intent.data?.schemeSpecificPart.orEmpty()
                    (application as DialerApplication).keypadNumber.update { NumberInput.ofTelUri(number) }
                    Tab.KEYPAD
                } else if (intent.action == Intent.ACTION_DIAL) {
                    Tab.KEYPAD
                } else if (intent.type == CallLog.Calls.CONTENT_TYPE) {
                    Tab.RECENTS
                } else {
                    null
                }
            }
            else -> null
        } ?: return
        request.value = DestinationRequest(tab, (request.value?.serial ?: 0) + 1)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            WhatsNew.recordStart(this)
            handle(intent)
        }
        setContent {
            DialerTheme {
                val app = application as DialerApplication
                // The destination used last, read once before the shell is shown (no flash of another one)
                var startTab by rememberSaveable { mutableStateOf<Tab?>(null) }
                LaunchedEffect(Unit) {
                    // Opened for a number or the history: straight there, no other destination flashing first
                    if (startTab == null) startTab = request.value?.tab ?: app.preferences.lastDestination.first() ?: firstDestination()
                }
                val start = startTab
                if (start == null) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
                } else {
                    DialerApp(startTab = start, request = request.value)
                }
            }
        }
    }

    /** Before any destination was used: Recents for the default phone app, Contacts otherwise (SPEC §3.2). */
    private fun firstDestination(): Tab = if (getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_DIALER)) Tab.RECENTS else Tab.CONTACTS
}
