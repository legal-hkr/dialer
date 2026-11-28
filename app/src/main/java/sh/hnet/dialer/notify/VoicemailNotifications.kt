package sh.hnet.dialer.notify

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.telecom.PhoneAccountHandle
import android.telephony.CarrierConfigManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.edit
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.model.VoicemailNotice
import sh.hnet.dialer.model.VoicemailNotices
import sh.hnet.dialer.phone.SimAccounts

/**
 * Telephony's voicemail notification (MWI) handed to the default phone app (SPEC §17.2, §19.2):
 * Telephony sends it whenever the network says how many messages wait – a count, 0 to take the
 * notification away, or none when the network only says "some". A refresh
 * ([TelephonyManager.EXTRA_IS_REFRESH]: a SIM or carrier change, a new voicemail number, the other
 * SIM's news) repeats the state: it never alerts, and doesn't bring back what the user took away.
 *
 * Direct-boot aware (as AOSP's dialer's): before the first unlock Telephony would otherwise show its
 * own notification, which it never takes away once the broadcasts reach this app. Nothing here touches
 * the storage locked until then (the dismissals are kept in the device's own).
 */
class VoicemailReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_SHOW_VOICEMAIL_NOTIFICATION) return
        try {
            VoicemailNotifications.show(context, intent)
        } catch (_: RuntimeException) {
            // A malformed broadcast or the notifications refused: nothing to show, nothing to break
        }
    }
}

/** A voicemail notification swiped away (its delete intent; not exported, as the one above requires a system sender). */
class VoicemailDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != VoicemailNotifications.ACTION_DISMISSED) return
        VoicemailNotifications.dismissed(context, intent.getStringExtra(VoicemailNotifications.EXTRA_TAG) ?: return)
    }
}

object VoicemailNotifications {
    private const val ID = 20

    /** The user swiped a voicemail notification away (this app's own broadcast, not exported). */
    const val ACTION_DISMISSED = "sh.hnet.dialer.action.VOICEMAIL_DISMISSED"
    const val EXTRA_TAG = "tag"

    /** The SIMs whose notification the user took away, until the network says something new. */
    private const val DISMISSED = "voicemail_dismissed"

    /** A voicemail notification of no particular SIM. */
    private const val DEFAULT_TAG = "voicemail"

    private fun Context.dismissals() = createDeviceProtectedStorageContext().getSharedPreferences(DISMISSED, Context.MODE_PRIVATE)

    /**
     * One notification per SIM (tagged by its account): "New voicemail" or "New voicemails (3)", the
     * SIM's name with two SIMs or more; Call voicemail and a tap call it through Telephony's own intent
     * (the SIM's number), or – without a number – a tap opens the voicemail settings Telephony names
     * and the text says the number isn't set. Ongoing where the carrier wants it so.
     */
    fun show(context: Context, intent: Intent) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val account = intent.getParcelableExtra(TelephonyManager.EXTRA_PHONE_ACCOUNT_HANDLE, PhoneAccountHandle::class.java)
        val tag = account?.let(SimAccounts::keyOf) ?: DEFAULT_TAG
        val refresh = intent.getBooleanExtra(TelephonyManager.EXTRA_IS_REFRESH, false)
        // Absent: the network said only that there are messages
        val count = if (intent.hasExtra(TelephonyManager.EXTRA_NOTIFICATION_COUNT)) intent.getIntExtra(TelephonyManager.EXTRA_NOTIFICATION_COUNT, -1) else -1
        val dismissals = context.dismissals()
        val call = intent.getParcelableExtra(TelephonyManager.EXTRA_CALL_VOICEMAIL_INTENT, PendingIntent::class.java)
        val settings = intent.getParcelableExtra(TelephonyManager.EXTRA_LAUNCH_VOICEMAIL_SETTINGS_INTENT, PendingIntent::class.java)
        val notice = VoicemailNotices.decide(count.takeIf { it >= 0 }, refresh, dismissals.getBoolean(tag, false), call != null, settings != null)
        if (notice is VoicemailNotice.Clear) {
            manager.cancel(tag, ID)
            // A SIM taken out or turned off says so under another SIM's account (Telephony's default phone): every SIM no longer active loses its own
            cancelOrphans(context, manager)
            return
        }
        if (notice !is VoicemailNotice.Show) return
        if (notice.forgetDismissal) dismissals.edit { remove(tag) }
        val sims = (context.applicationContext as DialerApplication).sims.current()
        // A refresh keeps the time the news came
        val since = manager.activeNotifications.firstOrNull { it.id == ID && it.tag == tag }?.notification?.`when`?.takeIf { refresh }
        val builder = Notification.Builder(context, CallNotifications.CHANNEL_VOICEMAIL)
            .setSmallIcon(R.drawable.ic_voicemail)
            .setContentTitle(notice.count?.let { context.getString(R.string.label_new_voicemail_count, it) } ?: context.getString(R.string.label_new_voicemail))
            .setContentText(context.getString(if (notice.noNumber) R.string.title_no_voicemail_number else R.string.label_channel_voicemail))
            .setContentIntent(call ?: settings ?: MissedCallNotifications.recents(context))
            .setDeleteIntent(dismissal(context, tag))
            // Telephony takes it away itself (count 0) once the messages are heard
            .setAutoCancel(false)
            .setOngoing(persistent(context, account))
            // News sounds, also a second voicemail while the first one's notification shows; a refresh never does
            .setOnlyAlertOnce(!notice.alert)
            .setShowWhen(true)
        since?.let(builder::setWhen)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) builder.setCategory(Notification.CATEGORY_VOICEMAIL)
        // A refresh not shown yet comes in silently: in a group whose summary alone would alert, and none is posted
        if (!notice.alert) builder.setGroup(QUIET_GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
        // Two SIMs or more: whose voicemail it is
        if (sims.accounts.size > 1) sims.account(tag)?.let { builder.setSubText(it.name) }
        call?.let { builder.addAction(Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_call), context.getString(R.string.button_call_voicemail), it).build()) }
        manager.notify(tag, ID, builder.build())
    }

    /** The user took a SIM's notification away: kept until the network's next news. */
    fun dismissed(context: Context, tag: String) {
        context.dismissals().edit { putBoolean(tag, true) }
    }

    /**
     * Notifications of SIMs the phone no longer has, decided from the subscriptions themselves (where
     * the removal comes from, so never behind): a SIM's account id is its subscription id.
     */
    // MissingPermission: the broadcast comes only to a holder of READ_PHONE_STATE, and a refusal is caught
    @SuppressLint("MissingPermission")
    private fun cancelOrphans(context: Context, manager: NotificationManager) {
        val active = try {
            context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty().map { it.subscriptionId.toString() }.toSet()
        } catch (_: RuntimeException) {
            return
        }
        val shown = manager.activeNotifications.filter { it.id == ID }.mapNotNull { it.tag }
        for (tag in VoicemailNotices.orphans(shown, active, keep = DEFAULT_TAG)) manager.cancel(tag, ID)
    }

    /** The carrier wants the notification to stay until the messages are heard. */
    // MissingPermission: the broadcast comes only to a holder of READ_PHONE_STATE (Telephony sends it with that permission), and a refusal is caught
    @SuppressLint("MissingPermission")
    private fun persistent(context: Context, account: PhoneAccountHandle?): Boolean = try {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        val forSim = account?.let { telephony.createForPhoneAccountHandle(it) } ?: telephony
        forSim.carrierConfig?.getBoolean(CarrierConfigManager.KEY_VOICEMAIL_NOTIFICATION_PERSISTENT_BOOL) == true
    } catch (_: RuntimeException) {
        // No permission or no telephony: an ordinary notification
        false
    }

    private fun dismissal(context: Context, tag: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        tag.hashCode(),
        Intent(ACTION_DISMISSED).setClass(context, VoicemailDismissReceiver::class.java).putExtra(EXTRA_TAG, tag),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private const val QUIET_GROUP = "voicemail_refresh"
}
