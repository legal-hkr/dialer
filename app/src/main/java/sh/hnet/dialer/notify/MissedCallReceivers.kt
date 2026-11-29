package sh.hnet.dialer.notify

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.telecom.TelecomManager
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch
import sh.hnet.dialer.DialerApplication

/**
 * Telecom's word about missed calls (LOGIKA §6.7 point 10): it hands them to the default phone app
 * with a count, after logging the call; 0 means they were cleared. The notifications follow the
 * history either way (a count of 0 with calls still new keeps theirs). When the history can't be
 * read, one plain notification from Telecom's word. Exported for Telecom, which runs as the system;
 * the permission keeps other apps out.
 */
class MissedCallsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelecomManager.ACTION_SHOW_MISSED_CALLS_NOTIFICATION) return
        val count = intent.getIntExtra(TelecomManager.EXTRA_NOTIFICATION_COUNT, 0)
        val app = context.applicationContext as DialerApplication
        val pending = goAsync()
        app.appScope.launch {
            try {
                // Before the first unlock after a restart the history and the app's files are locked away: Telecom's word only, and it says it again once unlocked
                if (!context.getSystemService(UserManager::class.java).isUserUnlocked) {
                    if (count > 0) MissedCallNotifications.fallback(context, count, intent.getStringExtra(TelecomManager.EXTRA_NOTIFICATION_PHONE_NUMBER)) else MissedCallNotifications.cancelFallback(context)
                } else if (!app.history.hasAccess()) {
                    if (count > 0) MissedCallNotifications.fallback(context, count, intent.getStringExtra(TelecomManager.EXTRA_NOTIFICATION_PHONE_NUMBER)) else MissedCallNotifications.cancelAll(context)
                } else {
                    MissedCallNotifications.sync(context, postNew = count > 0)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The history refused at this moment: Telecom says it again with the next missed call or after a restart
            } finally {
                pending.finish()
            }
        }
    }
}

/** A missed-call notification swiped away (SPEC §19.2): its calls count as seen, as AOSP's dialer counts them. Not exported. */
class MissedCallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DISMISSED) return
        val app = context.applicationContext as DialerApplication
        val ids = intent.getLongArrayExtra(EXTRA_IDS)?.toList().orEmpty()
        if (ids.isEmpty()) return
        // Kept alive until the history is written: a cached process may be frozen once onReceive returns
        val pending = goAsync()
        app.appScope.launch {
            try {
                app.history.markSeenNow(ids)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_DISMISSED = "sh.hnet.dialer.action.MISSED_DISMISSED"
        private const val EXTRA_KEY = "sh.hnet.dialer.extra.KEY"
        private const val EXTRA_IDS = "sh.hnet.dialer.extra.IDS"

        /** [action] for the caller [key]'s calls [ids]; a request code per action and caller, so each notification keeps its own. */
        fun pending(context: Context, action: String, key: String, ids: List<Long>): PendingIntent = PendingIntent.getBroadcast(
            context,
            (action + key).hashCode(),
            Intent(context, MissedCallActionReceiver::class.java)
                .setAction(action)
                .putExtra(EXTRA_KEY, key)
                .putExtra(EXTRA_IDS, ids.toLongArray()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
