package sh.hnet.dialer.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import sh.hnet.dialer.R

/** Navigation bar destinations, in the bar's order (SPEC §3.1); Recents and Keypad have no filled icon of their own. */
enum class Tab(@param:StringRes val label: Int, @param:DrawableRes val icon: Int, @param:DrawableRes val selectedIcon: Int) {
    FAVORITES(R.string.label_nav_favorites, R.drawable.ic_star, R.drawable.ic_star_filled),
    RECENTS(R.string.label_nav_recents, R.drawable.ic_history, R.drawable.ic_history),
    CONTACTS(R.string.label_nav_contacts, R.drawable.ic_contacts, R.drawable.ic_contacts_filled),
    KEYPAD(R.string.label_nav_keypad, R.drawable.ic_dialpad, R.drawable.ic_dialpad),
}

/** One back stack: the destinations (with the navigation bar) at the root, Settings and their pages over it. */
@Serializable
sealed interface Screen : NavKey {
    @Serializable data object Home : Screen
    @Serializable data object Settings : Screen
    @Serializable data object SettingsAbout : Screen
    @Serializable data object SettingsLicenses : Screen
    @Serializable data object SettingsLanguage : Screen
    @Serializable data object SettingsReset : Screen
    @Serializable data object SettingsWhatsNew : Screen
    @Serializable data object SettingsLicense : Screen
}
