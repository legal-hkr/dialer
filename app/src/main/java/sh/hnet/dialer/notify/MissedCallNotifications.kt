package sh.hnet.dialer.notify

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.provider.CallLog
import android.provider.Settings
import androidx.core.content.edit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.MainActivity
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.Callers
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.model.PhoneBook
import sh.hnet.dialer.model.Presentation
import sh.hnet.dialer.ui.people.ContactIntents

/**
 * The missed-call notifications (SPEC §19.2, LOGIKA §9.4): this app draws them as the default phone
 * app, from the history's new missed calls – one per caller (number), its count or the unknown
 * number's place, Call back and Message (with an SMS app); grouped under a summary with the total. A
 * tap opens Recents; swiping one away counts its calls as seen.
 *
 * Everything goes through [sync], one at a time, against what the history says right then: a caller
 * is posted only when its calls changed since it was last posted (so it sounds once, and one the
 * user took away doesn't come back for calls already shown), and taken down once its calls are seen.
 */
object MissedCallNotifications {
    private const val GROUP = "missed"
    private const val ID_CALLER = 10
    private const val ID_SUMMARY = 11

    /** How long the contacts may take to be read for the names. */
    private const val CONTACTS_WAIT_MS = 5_000L

    /** The calls a caller's notification was last posted for, by caller: kept across processes, so a new process doesn't post them all again. */
    private const val POSTED = "missed_posted"

    /** The boot the stored signatures belong to. */
    private const val BOOT = "boot"

    /** The summary's key for its own dismissal. */
    const val SUMMARY_KEY = "summary"

    private val lock = Mutex()

    /** Callers posted in the last moments, by tag: the system lists a new post only a little later. Touched only under [lock]. */
    private val recent = HashMap<String, Long>()

    /** How long a post may take to show in the system's list. */
    private const val RECENT_MS = 2_000L

    private fun Context.posted() = getSharedPreferences(POSTED, Context.MODE_PRIVATE)

    /**
     * Brings the notifications in line with the history's new missed calls. [postNew]: a new missed
     * call came (Telecom's word) – callers whose calls changed are posted; otherwise (calls were seen)
     * notifications are only taken down or updated in place. Returns whether no new missed call is left.
     */
    suspend fun sync(context: Context, postNew: Boolean): Boolean = lock.withLock {
        val app = context.applicationContext as DialerApplication
        val manager = context.getSystemService(NotificationManager::class.java)
        // Calls a waiting delete hides aren't shown, but Undo may bring them back: they still keep Telecom's count
        val all = app.history.unseenMissed(includeHidden = true)
        val gone = app.history.hiddenIds()
        val unseen = all.filter { it.id !in gone }
        val byCaller = unseen.groupBy { it.numberKey }
        val active = manager.activeNotifications.filter { it.id == ID_CALLER }.associateBy { it.tag }
        val posted = context.posted()
        // A restart took every notification away: what was posted before it is no longer shown, nor taken away by the user
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
        if (posted.getInt(BOOT, -1) != boot) posted.edit { clear(); putInt(BOOT, boot) }
        // A caller's key may change (this version's keys, a new SIM): posted under another one, it keeps what it was told and stays shown, without sounding again
        val moved = HashSet<String>()
        for ((tag, calls) in byCaller) {
            if (posted.contains(tag)) continue
            val ids = calls.map { it.id }.toSet()
            // Every old entry with any of its calls (two callers that are one now bring theirs together)
            val old = posted.all.entries.filter { (key, value) -> key != BOOT && key !in byCaller.keys && value is String && value.split(',').any { it.toLongOrNull() in ids } }
            if (old.isEmpty()) continue
            val told = old.flatMap { (it.value as String).split(',').mapNotNull(String::toLongOrNull) }.distinct()
            posted.edit { putString(tag, signature(told)) }
            if (old.any { it.key in active }) moved += tag
        }
        // Callers whose calls were seen (or called back) lose theirs
        for (tag in active.keys - byCaller.keys) manager.cancel(tag, ID_CALLER)
        posted.edit { for (tag in posted.all.keys - byCaller.keys - BOOT) remove(tag) }
        if (unseen.isEmpty()) {
            manager.cancel(ID_SUMMARY)
            return@withLock all.isEmpty()
        }
        // Posted for these very calls already: nothing to do for them, shown or taken away by the user
        val changed = byCaller.filter { (tag, calls) -> (signature(calls.map { it.id }) != posted.getString(tag, null) && (postNew || tag in active)) || tag in moved }
        if (changed.isNotEmpty()) {
            val book = withTimeoutOrNull(CONTACTS_WAIT_MS) { app.contactBook.state.first { it !is BookState.Loading && !(it is BookState.Ready && it.locked) } } ?: BookState.NoAccess
            val index = (book as? BookState.Ready)?.let { PhoneBook.ownerIndex(it.contacts) } ?: PhoneBook.NumberIndex()
            val region = app.contactSource.region()
            val manyColors = app.preferences.listSettings.first().avatarColors
            for ((key, calls) in changed) {
                val first = calls.first()
                val ids = calls.map { it.id }
                val caller = Callers.of(context, first.number, first.presentation, region) { index[it] }
                val text = when {
                    calls.size > 1 -> context.getString(R.string.label_missed_calls_count, calls.size)
                    caller.contact == null && caller.detail != null -> context.getString(R.string.label_missed_call_place, caller.detail)
                    else -> context.getString(R.string.label_missed_call)
                }
                val builder = Notification.Builder(context, CallNotifications.CHANNEL_MISSED)
                    .setSmallIcon(R.drawable.ic_call_missed)
                    .setContentTitle(caller.name)
                    .setContentText(text)
                    .setWhen(first.date)
                    .setShowWhen(true)
                    .setCategory(Notification.CATEGORY_MISSED_CALL)
                    .setGroup(GROUP)
                    // A new missed call sounds again, also when it only adds to a caller's count (as AOSP's one per call);
                    // a redraw for calls already told about (a count going down, a new process) doesn't
                    .setOnlyAlertOnce(!(postNew && fresh(posted.getString(key, null), ids)))

                    .setContentIntent(recents(context))
                    .setDeleteIntent(MissedCallActionReceiver.pending(context, MissedCallActionReceiver.ACTION_DISMISSED, key, ids))
                    .setAutoCancel(true)
                    .setPublicVersion(hidden(context, calls.size, first.date))
                // A caller moved to a new tag is a new notification to the system, which alert-once doesn't cover: silent unless a call is new (a child of the group leaves alerting to its summary, which never alerts)
                if (key in moved && !fresh(posted.getString(key, null), ids)) builder.setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
                CallNotifications.avatar(context, caller, manyColors)?.let { builder.setLargeIcon(Icon.createWithBitmap(it)) }
                if (first.presentation == Presentation.ALLOWED && first.number.isNotBlank()) {
                    builder.addAction(Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_call), context.getString(R.string.button_call_back), callBack(context, key, ids, first.dialed)).build())
                    ContactIntents.message(context, first.number)?.let { message ->
                        val sms = PendingIntent.getActivity(context, ("sms$key").hashCode(), message.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                        builder.addAction(Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_sms), context.getString(R.string.button_message), sms).build())
                    }
                }
                manager.notify(key, ID_CALLER, builder.build())
                recent[key] = System.currentTimeMillis()
                posted.edit { putString(key, signature(ids)) }
            }
        }
        // The summary follows the callers shown; it never sounds itself. Nothing posted or taken down: it stays as it is (the system
        // lists a new post only a moment later, so a sync right after one would take it – and with it the callers – away)
        val takenDown = active.keys.any { it !in byCaller.keys }
        val summaryShown = manager.activeNotifications.any { it.id == ID_SUMMARY }
        if (changed.isEmpty() && !takenDown && !summaryShown) return@withLock false
        // Posted a moment ago counts as shown too, though the system doesn't list it yet
        val now = System.currentTimeMillis()
        recent.entries.removeAll { now - it.value > RECENT_MS }
        val shown = (active.keys intersect byCaller.keys) + changed.keys + (recent.keys intersect byCaller.keys)
        if (shown.isEmpty() && changed.isEmpty() && takenDown) {
            manager.cancel(ID_SUMMARY)
        } else {
            val summary = Notification.Builder(context, CallNotifications.CHANNEL_MISSED)
                .setSmallIcon(R.drawable.ic_call_missed)
                .setContentTitle(context.getString(R.string.label_missed_calls_count, unseen.size))
                .setCategory(Notification.CATEGORY_MISSED_CALL)
                .setGroup(GROUP)
                .setGroupSummary(true)
                .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
                .setOnlyAlertOnce(true)
                .setPublicVersion(hidden(context, unseen.size, null))
                .setContentIntent(recents(context))
                .setDeleteIntent(MissedCallActionReceiver.pending(context, MissedCallActionReceiver.ACTION_DISMISSED, SUMMARY_KEY, unseen.map { it.id }))
                .setAutoCancel(true)
                .build()
            manager.notify(ID_SUMMARY, summary)
        }
        false
    }

    /** What the lock screen shows of a caller's notification while its content is hidden (AOSP's dialer too): that there are missed calls, without who called. */
    private fun hidden(context: Context, count: Int, date: Long?): Notification = Notification.Builder(context, CallNotifications.CHANNEL_MISSED)
        .setSmallIcon(R.drawable.ic_call_missed)
        .setContentTitle(if (count > 1) context.getString(R.string.label_missed_calls_count, count) else context.getString(R.string.label_missed_call))
        .setCategory(Notification.CATEGORY_MISSED_CALL)
        .apply { date?.let { setWhen(it).setShowWhen(true) } }
        .build()

    /**
     * The history can't be read but Telecom says there are [count] missed calls (the last of them from
     * [number]): one plain notification from its word, as AOSP's dialer falls back to.
     */
    fun fallback(context: Context, count: Int, number: String?) {
        val notification = Notification.Builder(context, CallNotifications.CHANNEL_MISSED)
            .setSmallIcon(R.drawable.ic_call_missed)
            .setContentTitle(if (count > 1) context.getString(R.string.label_missed_calls_count, count) else context.getString(R.string.label_missed_call))
            .setContentText(number?.takeIf { it.isNotBlank() })
            .setPublicVersion(hidden(context, count, null))
            .setCategory(Notification.CATEGORY_MISSED_CALL)
            .setOnlyAlertOnce(true)
            .setContentIntent(recents(context))
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(ID_SUMMARY, notification)
    }

    /** Telecom cleared them before the first unlock: the plain notification goes (the app's files, the posted callers', can't be written yet). */
    fun cancelFallback(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(ID_SUMMARY)
    }

    /** Telecom cleared them and the history can't be read: whatever this app shows goes. */
    suspend fun cancelAll(context: Context) = lock.withLock {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.id == ID_CALLER }.forEach { manager.cancel(it.tag, ID_CALLER) }
        manager.cancel(ID_SUMMARY)
        context.posted().edit { clear() }
    }

    private fun signature(ids: List<Long>): String = ids.sorted().joinToString(",")

    /** Whether [ids] hold a call not among those the caller's notification was last posted for ([signature]). */
    private fun fresh(signature: String?, ids: List<Long>): Boolean {
        val told = signature?.split(',')?.mapNotNull { it.toLongOrNull() }?.toSet().orEmpty()
        return ids.any { it !in told }
    }

    /** Recents, through the call history's "show" intent the main activity already answers. */
    internal fun recents(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(Intent.ACTION_VIEW).setType(CallLog.Calls.CONTENT_TYPE).setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    /**
     * Call back opens the app and calls from there (the shade closes, the app's own way of calling
     * with its permission and emergency rules runs, a failure is said); the caller's calls count as
     * seen once Call back is tapped. Through a non-exported alias of the main activity: only this app
     * can send it.
     */
    private fun callBack(context: Context, key: String, ids: List<Long>, number: String): PendingIntent = PendingIntent.getActivity(
        context,
        ("call$key").hashCode(),
        Intent(MainActivity.ACTION_CALL_BACK)
            .setComponent(ComponentName(context.packageName, MainActivity.CALL_BACK_ENTRY))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(MainActivity.EXTRA_NUMBER, number)
            .putExtra(MainActivity.EXTRA_SEEN_IDS, ids.toLongArray()),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
