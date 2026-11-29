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
import sh.hnet.dialer.ui.CallBack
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
                    // A `#` written as it is (tel:*100#, not %23) is the address's fragment to the parser: put back, so a code stays a code
                    val number = intent.data?.let { uri -> uri.schemeSpecificPart.orEmpty() + (uri.fragment?.let { "#$it" } ?: "") }.orEmpty()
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
            // A missed-call notification's Call back: Recents, and the call placed the app's way (SPEC §19.2) – only
            // through the app's own non-exported entry, so no other app can make this one call a number
            ACTION_CALL_BACK -> if (intent.component?.className == CALL_BACK_ENTRY) Tab.RECENTS else null
            else -> null
        } ?: return
        val callBack = if (intent.action == ACTION_CALL_BACK && intent.component?.className == CALL_BACK_ENTRY) {
            intent.getStringExtra(EXTRA_NUMBER)?.let { CallBack(it, intent.getLongArrayExtra(EXTRA_SEEN_IDS)?.toList().orEmpty()) }
        } else {
            null
        }
        request.value = DestinationRequest(tab, (request.value?.serial ?: 0) + 1, callBack)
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

    companion object {
        /** Call back from a missed-call notification: [EXTRA_NUMBER] called, [EXTRA_SEEN_IDS] (its missed calls) seen. */
        const val ACTION_CALL_BACK = "sh.hnet.dialer.action.CALL_BACK"
        const val EXTRA_NUMBER = "sh.hnet.dialer.extra.NUMBER"
        const val EXTRA_SEEN_IDS = "sh.hnet.dialer.extra.SEEN_IDS"

        /** The non-exported alias of this activity that Call back's notification opens (the manifest's activity-alias). */
        const val CALL_BACK_ENTRY = "sh.hnet.dialer.CallBackEntry"
    }
}
