package sh.hnet.dialer.calls

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import sh.hnet.dialer.DialerApplication

/** The ongoing call notification's actions (SPEC §19.2): Hang up for the call it shows, and Speaker. Not exported. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = (context.applicationContext as DialerApplication).calls
        when (intent.action) {
            // Only the call the notification showed: a second tap, or a tap on a notification not yet updated, never ends another
            ACTION_HANG_UP -> {
                val id = intent.getLongExtra(EXTRA_CALL, -1)
                if (store.state.value.live.any { it.id == id }) store.end(id)
            }
            // The speaker is the device's, not a call's
            ACTION_SPEAKER -> store.toggleSpeaker()
        }
    }

    companion object {
        const val ACTION_HANG_UP = "sh.hnet.dialer.action.HANG_UP"
        const val ACTION_SPEAKER = "sh.hnet.dialer.action.SPEAKER"
        private const val EXTRA_CALL = "sh.hnet.dialer.extra.CALL"

        /** [action] for call [id]: the extra follows the call the notification shows now. */
        fun pending(context: Context, action: String, id: Long): PendingIntent = PendingIntent.getBroadcast(
            context,
            action.hashCode(),
            Intent(context, CallActionReceiver::class.java).setAction(action).putExtra(EXTRA_CALL, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
