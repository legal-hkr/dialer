package sh.hnet.dialer.ui.recents

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.edit

/** The call history's permission, asked as the contacts' (ContactsAccess): kept through Reset and out of the backup. */
object CallLogAccess {
    private const val REQUESTED = "call_log_requested"

    private fun Context.firstRun() = getSharedPreferences("first_run", Context.MODE_PRIVATE)

    /** Whether the system would still show its dialog: before the first request, and after one refusal (SPEC §6.7). */
    fun mayAsk(context: Context, activity: Activity?): Boolean =
        !context.firstRun().getBoolean(REQUESTED, false) || activity?.shouldShowRequestPermissionRationale(Manifest.permission.READ_CALL_LOG) == true

    fun markRequested(context: Context) = context.firstRun().edit { putBoolean(REQUESTED, true) }

    /** The app's page in the system's settings, where Permissions › Call logs is. */
    fun openAppSettings(context: Context) {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
