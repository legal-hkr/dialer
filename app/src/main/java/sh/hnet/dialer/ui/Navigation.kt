package sh.hnet.dialer.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import sh.hnet.dialer.R

/**
 * Navigation bar destinations, in the bar's order (SPEC §3.1). The app's icons are filled (the owner, 1 Dec 2026; decisions-m3 item 8), an unselected destination keeps the outlined one as M3's bar draws it; Recents and Keypad are lines only, the same either way.
 */
enum class Tab(@param:StringRes val label: Int, @param:DrawableRes val icon: Int, @param:DrawableRes val selectedIcon: Int) {
    FAVORITES(R.string.label_nav_favorites, R.drawable.ic_star_outlined, R.drawable.ic_star),
    RECENTS(R.string.label_nav_recents, R.drawable.ic_history, R.drawable.ic_history),
    CONTACTS(R.string.label_nav_contacts, R.drawable.ic_contacts_outlined, R.drawable.ic_contacts),
    KEYPAD(R.string.label_nav_keypad, R.drawable.ic_dialpad, R.drawable.ic_dialpad),
}

/** One back stack: the destinations (with the navigation bar) at the root, Search, the person page, Settings and their pages over it. */
@Serializable
sealed interface Screen : NavKey {
    @Serializable data object Home : Screen

    /** Search (SPEC §9), opened from a destination's bar, or from T9's "All (n)" with the typed digits ([t9]: matched as on the keypad until edited). */
    @Serializable data class Search(val query: String = "", val t9: Boolean = false) : Screen

    /** A person's page (SPEC §7.2), by the lookup key that follows the contact through syncs and joins. */
    @Serializable data class Person(val lookupKey: String, val id: Long) : Screen

    /** A number's calls (SPEC §6.6), by the number's key. */
    @Serializable data class CallDetails(val key: String, val numbers: List<String> = emptyList()) : Screen

    @Serializable data object SettingsAppearance : Screen

    /** Settings › Calls (SPEC §21.2) and its SIM card for contacts. */
    @Serializable data object SettingsCalls : Screen
    @Serializable data object SimForPeople : Screen

    /** Settings › Voicemail (SPEC §21.4). */
    @Serializable data object SettingsVoicemail : Screen

    /** Settings › Blocking (SPEC §18.1) and its list of blocked numbers (§18.2). */
    @Serializable data object SettingsBlocking : Screen
    @Serializable data object BlockedNumbers : Screen

    /** Settings › Blocking › Prefixes and countries (SPEC §18.3). */
    @Serializable data object BlockingPrefixes : Screen
    @Serializable data object Settings : Screen
    @Serializable data object SettingsAbout : Screen
    @Serializable data object SettingsLicenses : Screen
    @Serializable data object SettingsLanguage : Screen
    @Serializable data object SettingsReset : Screen
    @Serializable data object SettingsBackup : Screen
    @Serializable data object SettingsWhatsNew : Screen
    @Serializable data object SettingsLicense : Screen
}
