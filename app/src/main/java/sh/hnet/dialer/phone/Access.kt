package sh.hnet.dialer.phone

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.telecom.TelecomManager
import androidx.core.content.edit

/**
 * What the phone app needs from the system (SPEC §20, LOGIKA §2, D3) and the first run's own state
 * (not settings: Reset and backups leave it): the dialer role, notifications, the full-screen intent.
 */
object Access {
    private const val WIZARD_DONE = "wizard_done"
    private const val ROLE_REFUSED = "role_refused"
    private const val ROLE_DIALOG_GONE = "role_dialog_gone"
    private const val ASKED_PHONE_NUMBERS = "asked:phone_numbers"

    /**
     * A role request answered faster than this showed no dialog: the user ticked "Don't ask again",
     * which the system offers from the second request on, or a restriction screen answered instead.
     */
    const val NO_DIALOG_MS = 1_000L

    private fun Context.firstRun() = getSharedPreferences("first_run", Context.MODE_PRIVATE)

    fun wizardDone(context: Context): Boolean = context.firstRun().getBoolean(WIZARD_DONE, false)

    fun markWizardDone(context: Context) = context.firstRun().edit { putBoolean(WIZARD_DONE, true) }

    fun isDefaultDialer(context: Context): Boolean = context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_DIALER) == true

    fun notificationsOn(context: Context): Boolean = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    /** The full-screen intent a ringing call opens its screen with on a locked phone (LOGIKA §6.7 point 6). */
    fun fullScreenOn(context: Context): Boolean = context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    fun contactsGranted(context: Context): Boolean = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** The calling accounts' names and the SIMs' numbers (LOGIKA §13): the dialer role doesn't grant it. */
    fun phoneNumbersGranted(context: Context): Boolean = context.checkSelfPermission(Manifest.permission.READ_PHONE_NUMBERS) == PackageManager.PERMISSION_GRANTED

    /** Asked once after the role (or, on an install that had the role before 4b, once on start); never again by itself. */
    fun phoneNumbersAsked(context: Context): Boolean = context.firstRun().getBoolean(ASKED_PHONE_NUMBERS, false)

    fun markPhoneNumbersAsked(context: Context) = context.firstRun().edit { putBoolean(ASKED_PHONE_NUMBERS, true) }

    /**
     * The system's role dialog, while it still shows it; null once it came back without one (the
     * system keeps "Don't ask again" itself, so it is learned from the answer) or when the role
     * doesn't exist here. Without it Set opens the system's Default apps (SPEC §20).
     */
    fun roleRequest(context: Context): Intent? {
        val roles = context.getSystemService(RoleManager::class.java) ?: return null
        if (!roles.isRoleAvailable(RoleManager.ROLE_DIALER) || context.firstRun().getBoolean(ROLE_DIALOG_GONE, false)) return null
        return roles.createRequestRoleIntent(RoleManager.ROLE_DIALER)
    }

    /**
     * Whether Dialer holds the caller ID and spam role (LOGIKA §19.3, D9): Telecom asks only one app
     * about incoming calls, this role's holder when another app has it, so the rules need it then.
     */
    fun isScreeningApp(context: Context): Boolean = context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true

    /** The system's dialog for the caller ID and spam role; null when the role doesn't exist here. */
    fun screeningRequest(context: Context): Intent? {
        val roles = context.getSystemService(RoleManager::class.java) ?: return null
        return if (roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) roles.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING) else null
    }

    /** The role refused; [noDialog] when the answer came without the system's dialog showing. */
    fun markRoleRefused(context: Context, noDialog: Boolean) = context.firstRun().edit {
        putBoolean(ROLE_REFUSED, true)
        if (noDialog) putBoolean(ROLE_DIALOG_GONE, true)
    }

    /** Whether the role was refused at least once: the wizard's row says what that means. */
    fun roleRefused(context: Context): Boolean = context.firstRun().getBoolean(ROLE_REFUSED, false)

    /** The label of the phone app that is the default now ("Phone by Google"); null when there is none or it can't be read. */
    fun defaultDialerLabel(context: Context): String? {
        val name = context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage ?: return null
        return try {
            val info = context.packageManager.getApplicationInfo(name, PackageManager.ApplicationInfoFlags.of(0))
            context.packageManager.getApplicationLabel(info).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    fun requestedNotifications(context: Context): Boolean = context.firstRun().getBoolean(ASKED_NOTIFICATIONS, false)

    fun markRequestedNotifications(context: Context) = context.firstRun().edit { putBoolean(ASKED_NOTIFICATIONS, true) }

    /**
     * Whether the system still shows its notification dialog: never asked, or asked once and refused
     * (a rationale is then due). After the second refusal only the system's settings help.
     */
    fun mayAskNotifications(activity: Activity?): Boolean =
        activity != null && (!requestedNotifications(activity) || activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))

    private const val ASKED_NOTIFICATIONS = "asked:notifications"

    // Pages of the system's settings; a phone that lacks one gets the nearest page it has (as Clock's problem cards)

    /** The system's Default apps page, where the phone app is chosen; else the settings' main page. */
    fun openDefaultApps(context: Context) = open(context, Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS), Intent(Settings.ACTION_SETTINGS))

    fun openNotificationSettings(context: Context) =
        open(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName), appPage(context))

    fun openFullScreenSettings(context: Context) = open(context, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri(context)), appPage(context))

    private fun packageUri(context: Context): Uri = Uri.fromParts("package", context.packageName, null)

    private fun appPage(context: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context))

    private fun open(context: Context, intent: Intent, fallback: Intent) {
        for (page in listOf(intent, fallback)) {
            try {
                context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
                // The next one
            }
        }
    }
}
