package sh.hnet.dialer.ui.welcome

import android.Manifest
import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import sh.hnet.dialer.R
import sh.hnet.dialer.phone.Access
import sh.hnet.dialer.ui.components.ProblemCard
import sh.hnet.dialer.ui.people.ContactsAccess

/**
 * What the app has of the system right now.
 *
 * @param fullScreen The full-screen intent; it matters only once the app takes calls (with the role)
 * @param roleRefused The role dialog was refused at least once
 */
data class AccessState(val role: Boolean, val notifications: Boolean, val fullScreen: Boolean, val roleRefused: Boolean)

/** [AccessState], read again by [refresh] (a screen calls it on every return: the user may have been to the system's settings). */
class AccessHolder internal constructor(private val read: () -> AccessState) {
    var state by mutableStateOf(read())
        private set

    fun refresh() {
        state = read()
    }
}

@Composable
fun rememberAccess(): AccessHolder {
    val context = LocalContext.current
    val holder = remember(context) {
        AccessHolder { AccessState(Access.isDefaultDialer(context), Access.notificationsOn(context), Access.fullScreenOn(context), Access.roleRefused(context)) }
    }
    LifecycleResumeEffect(holder) {
        holder.refresh()
        onPauseOrDispose { }
    }
    return holder
}

/**
 * Set as the default phone app (SPEC §20): the system's role dialog while it still shows it, then
 * the system's Default apps page – at once when a request comes back without a dialog (the user
 * ticked "Don't ask again" on an earlier one). One request at a time: a double tap opens one dialog.
 * Right after the role, the contacts access and the phone numbers if the role didn't bring them.
 */
@Composable
fun rememberRoleAsk(access: AccessHolder): () -> Unit {
    val context = LocalContext.current
    // When the pending request went out (elapsed time); 0 with none
    var askedAt by rememberSaveable { mutableLongStateOf(0L) }
    val contacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { access.refresh() }
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val noDialog = SystemClock.elapsedRealtime() - askedAt < Access.NO_DIALOG_MS
        askedAt = 0L
        if (Access.isDefaultDialer(context)) {
            // What the role doesn't bring, in one go: the contacts, and the SIMs' names and numbers (the Phone group, which the role granted, so no dialog for it)
            val missing = buildList {
                if (!Access.contactsGranted(context)) {
                    ContactsAccess.markRequested(context)
                    add(Manifest.permission.READ_CONTACTS)
                }
                if (!Access.phoneNumbersGranted(context)) {
                    Access.markPhoneNumbersAsked(context)
                    add(Manifest.permission.READ_PHONE_NUMBERS)
                }
            }
            if (missing.isNotEmpty()) contacts.launch(missing.toTypedArray())
        } else {
            Access.markRoleRefused(context, noDialog)
            if (noDialog) Access.openDefaultApps(context)
        }
        access.refresh()
    }
    return {
        val request = Access.roleRequest(context)
        when {
            request == null -> Access.openDefaultApps(context)
            // A request whose answer never came (the process went meanwhile) doesn't block the next one for long
            askedAt == 0L || SystemClock.elapsedRealtime() - askedAt !in 0..PENDING_MS -> {
                askedAt = SystemClock.elapsedRealtime()
                role.launch(request)
            }
        }
    }
}

/** Allow notifications: the system's dialog while it still shows it, then the app's notification settings. */
@Composable
fun rememberNotificationsAsk(access: AccessHolder): () -> Unit {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { access.refresh() }
    return {
        if (Access.mayAskNotifications(activity)) {
            Access.markRequestedNotifications(context)
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            Access.openNotificationSettings(context)
        }
    }
}

/**
 * The access problem cards (SPEC §20, §25.10, LOGIKA D3), each with the one action that fixes it: not
 * the default phone app, notifications off, and – with the role – full-screen calls off. On Recents
 * (and on the blocking page with stage 5).
 */
@Composable
fun AccessCards(access: AccessHolder, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state = access.state
    val askRole = rememberRoleAsk(access)
    val askNotifications = rememberNotificationsAsk(access)
    if (state.role && state.notifications && state.fullScreen) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!state.role) RoleCard(askRole)
        if (!state.notifications) {
            ProblemCard(R.drawable.ic_notifications_off, stringResource(R.string.title_notifications_off), stringResource(R.string.msg_notifications_off), action = stringResource(R.string.button_allow), onAction = askNotifications)
        }
        if (state.role && !state.fullScreen) {
            ProblemCard(
                R.drawable.ic_fullscreen,
                stringResource(R.string.title_full_screen_off),
                stringResource(R.string.msg_full_screen_off),
                action = stringResource(R.string.button_allow_full_screen),
                onAction = { Access.openFullScreenSettings(context) },
            )
        }
    }
}

/** How long a role request without an answer keeps another one from going out. */
private const val PENDING_MS = 60_000L

/** Not the default phone app (SPEC §6.7, board 04): the card asking for the role, alone (Favorites, whose Frequently called needs the history). */
@Composable
fun RoleCard(access: AccessHolder, modifier: Modifier = Modifier) {
    // Registered before the card may go: the contacts request that follows the role keeps its launcher
    val ask = rememberRoleAsk(access)
    if (access.state.role) return
    RoleCard(ask, modifier)
}

@Composable
private fun RoleCard(askRole: () -> Unit, modifier: Modifier = Modifier) {
    ProblemCard(R.drawable.ic_phone_disabled, stringResource(R.string.title_not_default), stringResource(R.string.msg_not_default), modifier, action = stringResource(R.string.button_set_default), onAction = askRole)
}
