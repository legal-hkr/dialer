package sh.hnet.dialer.ui.people

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.ui.components.ProblemCard

/** What is remembered about the questions asked; kept through Reset and out of the backup (as Contacts' first run). */
private fun Context.firstRun() = getSharedPreferences("first_run", Context.MODE_PRIVATE)

/** The contacts permission, as Contacts asks for its own (its ContactsAccess). */
object ContactsAccess {
    private const val REQUESTED = "contacts_requested"

    /**
     * Whether the system would still show its permission dialog: before the first request, and
     * after one refusal. After the second the system answers for the user, and only its settings
     * page helps (SPEC §22, board 04).
     */
    fun mayAsk(context: Context, activity: Activity?): Boolean =
        !context.firstRun().getBoolean(REQUESTED, false) || activity?.shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS) == true

    internal fun markRequested(context: Context) = context.firstRun().edit { putBoolean(REQUESTED, true) }

    /** The app's page in the system settings, where Permissions › Contacts is. */
    fun openAppSettings(context: Context) {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * No access to contacts (SPEC §22, board 04): the family's problem card over the content, with Allow
 * while the system still shows its dialog, then Open app settings. The contacts load by themselves
 * once access is given; calling works without it.
 */
@Composable
fun ContactsAccessCard(modifier: Modifier = Modifier, text: String = stringResource(R.string.msg_no_contacts_access)) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val book = (context.applicationContext as DialerApplication).contactBook
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { book.refreshAccess() }
    var mayAsk by remember { mutableStateOf(ContactsAccess.mayAsk(context, activity)) }
    LifecycleResumeEffect(Unit) {
        mayAsk = ContactsAccess.mayAsk(context, activity)
        onPauseOrDispose {}
    }
    ProblemCard(
        icon = R.drawable.ic_contacts,
        title = stringResource(R.string.title_no_contacts_access),
        text = text,
        modifier = modifier,
        action = stringResource(if (mayAsk) R.string.button_allow else R.string.button_open_app_settings),
        onAction = {
            if (mayAsk) {
                ContactsAccess.markRequested(context)
                ask.launch(Manifest.permission.READ_CONTACTS)
            } else {
                ContactsAccess.openAppSettings(context)
            }
        },
    )
}
