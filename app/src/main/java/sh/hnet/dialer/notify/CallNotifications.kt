package sh.hnet.dialer.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Icon
import android.net.Uri
import android.provider.ContactsContract
import android.telecom.PhoneAccount
import android.util.Size
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import java.util.Locale
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.CallActionReceiver
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.model.Avatars
import sh.hnet.dialer.model.CallModel
import sh.hnet.dialer.model.CallPhase
import sh.hnet.dialer.model.Presentation
import sh.hnet.dialer.ui.components.AVATAR_PALETTE
import sh.hnet.dialer.ui.incall.InCallActivity

/** The call notifications (SPEC §19): the channels, the incoming and the ongoing call's `CallStyle`. */
object CallNotifications {
    const val CHANNEL_INCOMING = "incoming"
    const val CHANNEL_ONGOING = "ongoing"
    const val CHANNEL_MISSED = "missed"
    const val CHANNEL_VOICEMAIL = "voicemail"

    /** The call's notification while the call the screen is about goes on; the in-call service's foreground notification. */
    const val ID_ONGOING = 1

    /** The same while that call rings: its own id, so it is a new notification each time a call starts ringing. */
    const val ID_INCOMING = 2

    // Request codes of the notifications' activity intents: the screen, and Answer
    private const val REQUEST_SCREEN = 0
    private const val REQUEST_ANSWER = 1

    /** The channels the system's settings list (SPEC §19.1); each stage adds its own. */
    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val ongoing = NotificationChannel(CHANNEL_ONGOING, context.getString(R.string.label_channel_ongoing), NotificationManager.IMPORTANCE_DEFAULT).apply {
            // Silent: the call itself is the sound
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        // High, for the heads-up and the full screen; silent too, since Telecom rings and vibrates (the contact's ringtone, Do not disturb)
        val incoming = NotificationChannel(CHANNEL_INCOMING, context.getString(R.string.label_channel_incoming), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        // Default importance: a missed call is news, not an alarm (SPEC §19.1)
        val missed = NotificationChannel(CHANNEL_MISSED, context.getString(R.string.label_channel_missed), NotificationManager.IMPORTANCE_DEFAULT)
        // Default too: a new voicemail is news (SPEC §19.1)
        val voicemail = NotificationChannel(CHANNEL_VOICEMAIL, context.getString(R.string.label_channel_voicemail), NotificationManager.IMPORTANCE_DEFAULT)
        manager.createNotificationChannels(listOf(incoming, ongoing, missed, voicemail))
    }

    /**
     * A ringing call (SPEC §12.2, §19.2): `CallStyle.forIncomingCall` with the system's Answer and
     * Decline. [headsUp] (the in-call screen isn't in front): on the high channel with the full-screen
     * intent, which opens the incoming screen when the phone is locked or its screen off and pops up
     * over another app otherwise; else on the quiet channel, where it only sits in the shade. Answer
     * opens the screen and answers there (no trampoline through a receiver). [sim]: the SIM it rings on, with two SIMs.
     */
    fun incoming(context: Context, call: CallModel, caller: Caller, manyColors: Boolean, headsUp: Boolean, alertOnce: Boolean = true, sim: String? = null): Notification {
        val answer = PendingIntent.getActivity(
            context,
            REQUEST_ANSWER,
            Intent(context, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(InCallActivity.EXTRA_ANSWER, call.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val decline = CallActionReceiver.pending(context, CallActionReceiver.ACTION_DECLINE, call.id)
        val screen = screen(context)
        val builder = Notification.Builder(context, if (headsUp) CHANNEL_INCOMING else CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_call)
            .setStyle(Notification.CallStyle.forIncomingCall(person(context, call, caller, manyColors), decline, answer))
            .setContentText(sim?.let { context.getString(R.string.label_incoming_call_sim, it) } ?: context.getString(R.string.label_incoming_call))
            .setContentIntent(screen)
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            // Rebuilt as the call changes (its name read): it pops up once, not on every rebuild; [alertOnce] off pops it up again (its screen was put away)
            .setOnlyAlertOnce(alertOnce)
        caller.reference(call)?.let(builder::addPerson)
        if (headsUp) builder.setFullScreenIntent(screen, true)
        return builder.build()
    }

    /**
     * The caller as the notification's person, with who it is ([reference]'s address): Do not disturb lets
     * a call's notification through (its full-screen intent, its heads-up) only for the starred contacts
     * or repeat callers it recognizes, and it reads them from the notification's people, never from
     * CallStyle's person (AOSP's ZenModeFiltering, ValidateNotificationPeople; as AOSP's dialer does).
     */
    private fun person(context: Context, call: CallModel, caller: Caller, manyColors: Boolean): Person = Person.Builder()
        .setName(caller.name.ifBlank { context.getString(R.string.label_unknown_caller) })
        .setIcon(avatar(context, caller, manyColors)?.let(Icon::createWithBitmap))
        .setUri(caller.reference(call)?.uri)
        .setImportant(true)
        .build()

    /** Who the call is with, for Do not disturb: the contact's lookup address, else the number; null for a hidden caller. */
    private fun Caller.reference(call: CallModel): Person? {
        val uri = contact?.row?.let { ContactsContract.Contacts.getLookupUri(it.id, it.lookupKey)?.toString() }
            ?: call.number?.takeIf { call.presentation == Presentation.ALLOWED && it.isNotBlank() }?.let { Uri.fromParts(PhoneAccount.SCHEME_TEL, it, null).toString() }
            ?: return null
        return Person.Builder().setName(name.ifBlank { uri }).setUri(uri).build()
    }

    /** The in-call screen, as it is. */
    private fun screen(context: Context): PendingIntent =
        PendingIntent.getActivity(context, REQUEST_SCREEN, Intent(context, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)

    /**
     * The ongoing call (SPEC §19.2): the person, the running time, "Ongoing call" or "On hold"; our
     * Speaker action (it toggles the speaker) and the system's Hang up, both for this call. A tap opens
     * the in-call screen. [callStyle] false gives the same as a plain notification, which the system
     * accepts outside a foreground service (it refuses a `CallStyle` there).
     */
    fun ongoing(context: Context, call: CallModel, caller: Caller, manyColors: Boolean, callStyle: Boolean = true): Notification {
        val person = person(context, call, caller, manyColors)
        val open = screen(context)
        val connected = call.phase == CallPhase.ACTIVE || call.phase == CallPhase.HOLDING
        val text = context.getString(
            when (call.phase) {
                CallPhase.HOLDING -> R.string.label_state_on_hold
                CallPhase.ACTIVE -> R.string.label_channel_ongoing
                CallPhase.RINGING -> R.string.label_incoming_call
                CallPhase.DISCONNECTING, CallPhase.DISCONNECTED -> R.string.label_state_ending
                CallPhase.CONNECTING, CallPhase.DIALING -> R.string.label_state_dialing
            },
        )
        val speakerAction = Notification.Action.Builder(
            Icon.createWithResource(context, R.drawable.ic_volume_up),
            context.getString(R.string.button_speaker),
            CallActionReceiver.pending(context, CallActionReceiver.ACTION_SPEAKER, call.id),
        ).build()
        val hangUp = CallActionReceiver.pending(context, CallActionReceiver.ACTION_HANG_UP, call.id)
        val builder = Notification.Builder(context, CHANNEL_ONGOING).setSmallIcon(R.drawable.ic_call)
        caller.reference(call)?.let(builder::addPerson)
        if (callStyle) {
            builder.setStyle(Notification.CallStyle.forOngoingCall(person, hangUp))
        } else {
            builder.setContentTitle(caller.name)
                .addAction(Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_call_end_filled), context.getString(R.string.content_description_end_call), hangUp).build())
        }
        return builder
            .setContentText(text)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(connected && call.connectedAt > 0)
            .setUsesChronometer(connected && call.connectedAt > 0)
            .setWhen(if (call.connectedAt > 0) call.connectedAt else System.currentTimeMillis())
            .addAction(speakerAction)
            .build()
    }

    /** Avatar size in the notification (SPEC §4.5: 56 dp). */
    private const val AVATAR_DP = 56

    /**
     * The caller's avatar as the app draws it: the contact's photo, else the letters on the contact's
     * color (the palette's, or the theme's container pair as Settings › Appearance says); none for an
     * unknown number (the system draws its own).
     */
    internal fun avatar(context: Context, caller: Caller, manyColors: Boolean): Bitmap? {
        val contact = caller.contact ?: return null
        val px = (AVATAR_DP * context.resources.displayMetrics.density).toInt()
        val row = contact.row
        (row.largePhoto ?: row.photo)?.let { address ->
            try {
                return context.contentResolver.loadThumbnail(address.substringBefore('#').toUri(), Size(px, px), null)
            } catch (_: Exception) {
                // Gone or unreadable: the letters stand in
            }
        }
        val (fill, on) = if (manyColors) {
            AVATAR_PALETTE[Avatars.color(row.lookupKey)]
        } else {
            when (Avatars.tone(row.lookupKey)) {
                0 -> R.color.notification_primary_container to R.color.notification_on_primary_container
                1 -> R.color.notification_secondary_container to R.color.notification_on_secondary_container
                else -> R.color.notification_tertiary_container to R.color.notification_on_tertiary_container
            }
        }
        val letters = row.initials ?: Avatars.initial(row.name, Locale.getDefault())
        val bitmap = createBitmap(px, px)
        val canvas = Canvas(bitmap)
        canvas.drawCircle(px / 2f, px / 2f, px / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(fill) })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = context.getColor(on)
            textAlign = Paint.Align.CENTER
            // As the app's avatar: two letters a little smaller
            textSize = px * if (letters.length > 1) 0.36f else 0.42f
        }
        val baseline = px / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(letters, px / 2f, baseline, paint)
        return bitmap
    }
}
