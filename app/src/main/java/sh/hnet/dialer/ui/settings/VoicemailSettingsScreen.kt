package sh.hnet.dialer.ui.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.Calling
import sh.hnet.dialer.model.PhoneNumbers
import sh.hnet.dialer.phone.SimState
import sh.hnet.dialer.ui.calls.showMessage
import sh.hnet.dialer.ui.components.SettingsGroup
import sh.hnet.dialer.ui.components.SettingsLinkRow
import sh.hnet.dialer.ui.components.SettingsPage

/**
 * Settings › Voicemail (SPEC §21.4): the voicemail number – one row, or one per SIM with two SIMs or
 * more – with the number or "Not set", each opening the system's voicemail settings for its SIM (where
 * the number is set). The visual voicemail switch waits for the app's own client (SPEC §17.4).
 */
@Composable
fun VoicemailSettingsScreen(onBack: () -> Unit, snackbars: SnackbarHostState, messageScope: CoroutineScope) {
    val context = LocalContext.current
    val app = context.applicationContext as DialerApplication
    val sims by app.sims.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Read again on every return (the number is set on the system's page); null until read, and without the phone permission
    val numbers by produceState<Map<String?, String?>?>(null, sims) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { value = withContext(Dispatchers.IO) { voicemailNumbers(context, sims, app.contactSource.region()) } }
    }
    val missing = stringResource(R.string.msg_system_page_missing)
    val notSet = stringResource(R.string.label_not_set)
    // The second line once known: the number as the app writes numbers, or Not set
    val line: (String?) -> String? = { key -> numbers?.let { it[key] ?: notSet } }
    val open: (String?) -> Unit = { key ->
        val intent = Calling.voicemailSettings(key?.let { sims.handles[it] }).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
        if (!opened) messageScope.showMessage(snackbars, missing)
    }
    SettingsPage(title = stringResource(R.string.title_voicemail_settings), onBack = onBack) {
        if (sims.accounts.size < 2) {
            SettingsGroup {
                row { shapes -> SettingsLinkRow(shapes, R.drawable.ic_voicemail, stringResource(R.string.title_voicemail_number), line(null), onClick = { open(null) }) }
            }
        } else {
            // Two SIMs or more: a row per SIM under the group's name
            SettingsGroup(stringResource(R.string.title_voicemail_number)) {
                for (account in sims.accounts) {
                    row { shapes -> SettingsLinkRow(shapes, R.drawable.ic_voicemail, account.name, line(account.key), onClick = { open(account.key) }) }
                }
            }
        }
    }
}

/** Each SIM's voicemail number by its account's key (null: the default SIM's), formatted; null without the phone permission. */
@SuppressLint("MissingPermission")
private fun voicemailNumbers(context: Context, sims: SimState, region: String): Map<String?, String?>? {
    if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return null
    val shown: (String?) -> String? = { number -> number?.takeIf { it.isNotBlank() }?.let { PhoneNumberUtils.formatNumber(it, PhoneNumbers.regionOf(it, region)) ?: it } }
    return try {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        if (sims.accounts.size < 2) {
            mapOf(null to shown(telephony.voiceMailNumber))
        } else {
            sims.accounts.associate { account -> account.key to shown(sims.handles[account.key]?.let { telephony.createForPhoneAccountHandle(it)?.voiceMailNumber }) }
        }
    } catch (_: RuntimeException) {
        // No telephony
        null
    }
}
