package sh.hnet.dialer.phone

import android.content.Context
import android.content.pm.PackageManager
import android.telecom.TelecomManager

/**
 * The phone app the system itself ships (LOGIKA D6): Telecom gives every emergency call to it, whatever
 * the default phone app is. Disabled or removed for the user, an emergency call runs with no screen.
 */
object SystemDialer {
    /**
     * Whether the system's phone app can't take a call: disabled, or gone for this user. False when the
     * system names none (nothing to warn about). It is visible to this app through the manifest's
     * queries (the in-call service Telecom binds, the dial intent). Disabled until used counts as off:
     * Telecom doesn't bind a package in that state.
     */
    fun unavailable(context: Context): Boolean {
        val name = context.getSystemService(TelecomManager::class.java)?.systemDialerPackage ?: return false
        return try {
            when (context.packageManager.getApplicationEnabledSetting(name)) {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED,
                -> true
                else -> false
            }
        } catch (_: IllegalArgumentException) {
            // Not installed for this user
            true
        }
    }
}
