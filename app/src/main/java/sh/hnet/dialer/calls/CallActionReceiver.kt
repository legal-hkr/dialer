package sh.hnet.dialer.calls

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.model.CallPhase

/** The call notification's actions (SPEC §19.2): Hang up and Decline for the call it shows, and Speaker. Not exported. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = (context.applicationContext as DialerApplication).calls
        when (intent.action) {
            // Only the call the notification showed: a second tap, or a tap on a notification not yet updated, never ends another
            ACTION_HANG_UP -> {
                val id = intent.getLongExtra(EXTRA_CALL, -1)
                if (store.state.value.live.any { it.id == id }) store.end(id)
            }
            // Only while it still rings: a late tap never ends a call answered meanwhile
            ACTION_DECLINE -> {
                val id = intent.getLongExtra(EXTRA_CALL, -1)
                if (store.state.value.live.any { it.id == id && it.phase == CallPhase.RINGING }) store.decline(id)
            }
            // The speaker is the device's, not a call's
            ACTION_SPEAKER -> store.toggleSpeaker()
        }
    }

    companion object {
        const val ACTION_HANG_UP = "sh.hnet.dialer.action.HANG_UP"
        const val ACTION_SPEAKER = "sh.hnet.dialer.action.SPEAKER"
        const val ACTION_DECLINE = "sh.hnet.dialer.action.DECLINE"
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
