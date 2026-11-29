package sh.hnet.dialer.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.telecom.PhoneAccount
import android.telecom.TelecomManager
import android.util.Log

/**
 * The other side of a test call, from adb (LOGIKA §20.6):
 * `adb shell am broadcast -p sh.hnet.dialer -a sh.hnet.dialer.debug.RTT --es do <command> …`
 * (Dialer's `tools/rtt-test.sh` wraps it). Commands: setup, incoming [--es number N] [--ez rtt true],
 * answer, type --es text "…" (\n ends a message, \b erases), request, upgrade --es reply accept|decline|fail,
 * voice, hangup.
 */
class RttTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val call = RttTest.connection
        val command = intent.getStringExtra("do")
        Log.i(RttTest.TAG, "Command: $command")
        when (command) {
            "setup" -> RttTest.register(context)
            "incoming" -> incoming(context, intent.getStringExtra("number") ?: DEFAULT_NUMBER, intent.getBooleanExtra("rtt", false))
            "answer" -> call?.setActive()
            "type" -> call?.type(intent.getStringExtra("text").orEmpty().replace("\\n", "\n").replace("\\b", "\b"))
            "request" -> call?.sendRemoteRttRequest()
            "upgrade" -> RttTest.upgradeReply = intent.getStringExtra("reply") ?: "accept"
            "voice" -> call?.remoteVoice()
            "hangup" -> call?.hangUp()
            else -> Log.w(RttTest.TAG, "Unknown command")
        }
        if (call == null && command in CALL_COMMANDS) Log.w(RttTest.TAG, "No test call")
    }

    private fun incoming(context: Context, number: String, rtt: Boolean) {
        RttTest.register(context)
        val extras = Bundle().apply {
            putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS, Uri.fromParts(PhoneAccount.SCHEME_TEL, number, null))
            putBoolean(TelecomManager.EXTRA_START_CALL_WITH_RTT, rtt)
        }
        try {
            context.getSystemService(TelecomManager::class.java)?.addNewIncomingCall(RttTest.handle(context), extras)
        } catch (e: SecurityException) {
            // The account isn't enabled yet
            Log.w(RttTest.TAG, "Enable the test account first: ${e.message}")
        }
    }

    private companion object {
        const val DEFAULT_NUMBER = "+48221234567"
        val CALL_COMMANDS = setOf("answer", "type", "request", "voice", "hangup")
    }
}
