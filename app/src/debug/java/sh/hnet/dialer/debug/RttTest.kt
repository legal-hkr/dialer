package sh.hnet.dialer.debug

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.util.Log

/**
 * The debug build's test calling account (LOGIKA §20.6): calls through it carry a real RTT stream to
 * the in-call screen, the other side played from adb (`RttTestReceiver`). The emulator's SIM has no
 * RTT, so this is the only way to see it there. Not in the release build.
 */
object RttTest {
    const val TAG = "DialerRttTest"
    private const val ACCOUNT_ID = "rtt-test"

    /** How the other side answers our ask for RTT: accept, decline or fail. */
    @Volatile
    var upgradeReply = "accept"

    /** The latest call through the test account: the one the commands act on. */
    @Volatile
    var connection: RttTestConnection? = null

    /** The other side types here, a character at a time. */
    val typing: Handler by lazy { Handler(HandlerThread("rtt-test-typing").apply { start() }.looper) }

    fun handle(context: Context) = PhoneAccountHandle(ComponentName(context, RttTestConnectionService::class.java), ACCOUNT_ID)

    /** Registers the account (again: it is the same account); the user or adb enables it once. */
    fun register(context: Context) {
        // Back to voice is an account's word from Android 17; before, the app's own check passes an account without a SIM
        val toVoice = if (Build.VERSION.SDK_INT >= 37) PhoneAccount.CAPABILITY_CHANGE_RTT_CALL_TO_AUDIO_CALL else 0
        val capabilities = PhoneAccount.CAPABILITY_CALL_PROVIDER or PhoneAccount.CAPABILITY_RTT or toVoice
        val account = PhoneAccount.builder(handle(context), "Telefon – test RTT")
            .setCapabilities(capabilities)
            .setSupportedUriSchemes(listOf(PhoneAccount.SCHEME_TEL))
            .setShortDescription("Debug build only")
            .build()
        context.getSystemService(TelecomManager::class.java)?.registerPhoneAccount(account)
        Log.i(TAG, "Account registered: ${handle(context).componentName.flattenToShortString()} $ACCOUNT_ID")
    }

    /** Control characters made visible in the log. */
    fun visible(text: String) = text.replace("\b", "<BS>").replace("\n", "<LF>").replace("\r", "<CR>")
}
