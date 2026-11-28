package sh.hnet.dialer.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import sh.hnet.dialer.BuildConfig
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.data.BlockedState
import sh.hnet.dialer.phone.Access
import sh.hnet.dialer.phone.SystemDialer
import sh.hnet.dialer.ui.calls.LocalCalls
import sh.hnet.dialer.ui.components.SettingsGroup
import sh.hnet.dialer.ui.components.SettingsGroupHeader
import sh.hnet.dialer.ui.components.SettingsLinkRow
import sh.hnet.dialer.ui.components.SettingsNavigationRow
import sh.hnet.dialer.ui.components.SettingsPage
import sh.hnet.dialer.ui.components.SystemDialerCard

/**
 * The Settings root (opened from the home, so with Back), grouped as the family's: the app's own pages
 * first (SPEC §21.1; Calls, Appearance, Blocking, Voicemail with its stage), then App
 * (language), Data (reset), then About on its own.
 */
@Composable
fun SettingsRootScreen(onBack: () -> Unit, onOpenCalls: () -> Unit, onOpenAppearance: () -> Unit, onOpenBlocking: () -> Unit, onOpenVoicemail: () -> Unit, onOpenLanguage: () -> Unit, onOpenReset: () -> Unit, onOpenAbout: () -> Unit) {
    val context = LocalContext.current
    val version = BuildConfig.VERSION_NAME.removePrefix("v")
    val language = appLanguages.firstOrNull { it.tag == currentLanguageTag(context) } ?: appLanguages.first()
    val calls = LocalCalls.current
    // The count only once the list is read (nothing without the role)
    val blockedCount = ((context.applicationContext as DialerApplication).blocked.state.collectAsStateWithLifecycle().value as? BlockedState.Ready)?.entries?.size
    // Read again whenever Settings comes back (the user may have just enabled it)
    var systemDialerOff by remember { mutableStateOf(false) }
    // Read at once, so the row doesn't grow its second line a frame later; again on every return
    var defaultDialer by remember { mutableStateOf(Access.defaultDialerLabel(context)) }
    LifecycleResumeEffect(Unit) {
        systemDialerOff = SystemDialer.unavailable(context)
        defaultDialer = Access.defaultDialerLabel(context)
        onPauseOrDispose { }
    }
    SettingsPage(title = stringResource(R.string.title_settings), onBack = onBack) {
        SettingsGroup {
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_call, stringResource(R.string.title_calls_settings), stringResource(R.string.desc_calls_settings), onClick = onOpenCalls)
            }
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_palette, stringResource(R.string.title_display), stringResource(R.string.desc_display), onClick = onOpenAppearance)
            }
            // Blocking (SPEC §21.1): the blocked numbers' count until the rules of stage 5 give it a summary
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_block, stringResource(R.string.title_blocking), blockedCount?.let { stringResource(R.string.label_blocked_count, it) }, onClick = onOpenBlocking)
            }
            // Voicemail (SPEC §21.1): the number only, until the app has its own visual voicemail client
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_voicemail, stringResource(R.string.title_voicemail_settings), stringResource(R.string.desc_voicemail_settings_number), onClick = onOpenVoicemail)
            }
            // Sounds and vibration (SPEC §21.1): the ringtone and the rest are the system's, as the default phone app's row is
            row { shapes ->
                SettingsLinkRow(shapes, R.drawable.ic_volume_up, stringResource(R.string.title_sounds), onClick = { if (!openSoundSettings(context)) calls.openPageMissing() })
            }
        }
        // The system's phone app is off (LOGIKA D6): its card under the group's title
        val appGroup = stringResource(R.string.title_settings_group_app)
        if (systemDialerOff) {
            Column {
                SettingsGroupHeader(appGroup)
                SystemDialerCard(onEnable = calls::openSystemDialerSettings)
            }
        }
        SettingsGroup(appGroup.takeUnless { systemDialerOff }) {
            // Which app is the phone app now, and the system's page to choose (SPEC §21.1)
            row { shapes ->
                SettingsLinkRow(shapes, R.drawable.ic_phone_in_talk, stringResource(R.string.label_default_phone_app), defaultDialer, onClick = { Access.openDefaultApps(context) })
            }
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_translate, stringResource(R.string.title_settings_language), stringResource(language.name), onClick = onOpenLanguage)
            }
        }
        SettingsGroup(stringResource(R.string.title_settings_group_data)) {
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_restart_alt, stringResource(R.string.title_settings_reset), stringResource(R.string.desc_settings_reset_row), onClick = onOpenReset)
            }
        }
        SettingsGroup {
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_info, stringResource(R.string.title_settings_about), stringResource(R.string.label_version_value, version), onClick = onOpenAbout)
            }
        }
    }
}

/** The system's Sound page; false when the phone has none. */
private fun openSoundSettings(context: Context): Boolean = try {
    context.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
}
