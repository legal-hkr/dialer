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
import sh.hnet.dialer.ui.components.AVATAR_PALETTE
import sh.hnet.dialer.ui.incall.InCallActivity

/** The call notifications (SPEC §19): the channels, and the ongoing call's `CallStyle`. */
object CallNotifications {
    const val CHANNEL_ONGOING = "ongoing"

    /** The ongoing call's notification, which is also the in-call service's foreground notification. */
    const val ID_ONGOING = 1

    /** The channels the system's settings list (SPEC §19.1); each stage adds its own. */
    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val ongoing = NotificationChannel(CHANNEL_ONGOING, context.getString(R.string.label_channel_ongoing), NotificationManager.IMPORTANCE_DEFAULT).apply {
            // Silent: the call itself is the sound
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        manager.createNotificationChannel(ongoing)
    }

    /**
     * The ongoing call (SPEC §19.2): the person, the running time, "Ongoing call" or "On hold"; our
     * Speaker action (it toggles the speaker) and the system's Hang up, both for this call. A tap opens
     * the in-call screen. [callStyle] false gives the same as a plain notification, which the system
     * accepts outside a foreground service (it refuses a `CallStyle` there).
     */
    fun ongoing(context: Context, call: CallModel, caller: Caller, manyColors: Boolean, callStyle: Boolean = true): Notification {
        val person = Person.Builder()
            .setName(caller.name)
            .setIcon(avatar(context, caller, manyColors)?.let(Icon::createWithBitmap))
            .setImportant(true)
            .build()
        val open = PendingIntent.getActivity(context, 0, Intent(context, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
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
    private fun avatar(context: Context, caller: Caller, manyColors: Boolean): Bitmap? {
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
