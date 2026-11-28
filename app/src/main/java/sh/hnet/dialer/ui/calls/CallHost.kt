package sh.hnet.dialer.ui.calls

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import sh.hnet.dialer.R
import sh.hnet.dialer.ui.components.DialogConfirmButton
import sh.hnet.dialer.ui.components.DialogDismissButton

/** The activity's calls, for every screen that places one; provided by the shell. */
val LocalCalls = staticCompositionLocalOf<CallViewModel> { error("No CallViewModel provided") }

/** The Phone permissions Call asks for in one system dialog (the Phone group); the dialer role brings them later. */
private val PHONE_PERMISSIONS = arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)

/** A message in the family's way: the one showing gives way, Short as every snackbar. */
fun CoroutineScope.showMessage(snackbars: SnackbarHostState, text: String) = launch {
    snackbars.currentSnackbarData?.dismiss()
    snackbars.showSnackbar(text, duration = SnackbarDuration.Short)
}

/**
 * What a call may need from a screen, once for the whole app: the Phone permission dialog, the
 * messages, and the dialog for voicemail without a number.
 */
@Composable
fun CallHost(calls: CallViewModel, snackbars: SnackbarHostState, messageScope: CoroutineScope) {
    // What waits for the answer is kept by the model, so a screen recreated meanwhile still carries it out
    val askPhone = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        // An empty answer is a request the system dropped (another was showing), not a refusal: nothing is done, and the next call asks again
        if (result.isEmpty()) calls.permissionDropped() else calls.afterPhonePermission(granted = result[Manifest.permission.CALL_PHONE] == true)
    }
    var noVoicemailNumber by rememberSaveable { mutableStateOf(false) }
    val sendingCode = stringResource(R.string.msg_sending_code)
    val emergencyNotPlaced = stringResource(R.string.msg_emergency_not_placed)
    val pageMissing = stringResource(R.string.msg_system_page_missing)
    val callFailed = stringResource(R.string.msg_call_not_placed)
    LaunchedEffect(calls) {
        calls.eventFlow.collect { event ->
            when (event) {
                CallEvent.CodeSent -> messageScope.showMessage(snackbars, sendingCode)
                CallEvent.AskPhone -> askPhone.launch(PHONE_PERMISSIONS)
                CallEvent.NoVoicemailNumber -> noVoicemailNumber = true
                CallEvent.EmergencyNotPlaced -> messageScope.showMessage(snackbars, emergencyNotPlaced)
                CallEvent.PageMissing -> messageScope.showMessage(snackbars, pageMissing)
                CallEvent.CallFailed -> messageScope.showMessage(snackbars, callFailed)
            }
        }
    }
    // A call waiting for its SIM (SPEC §10.2)
    SimRequestHost(calls)
    if (noVoicemailNumber) {
        AlertDialog(
            onDismissRequest = { noVoicemailNumber = false },
            icon = { Icon(painterResource(R.drawable.ic_voicemail), contentDescription = null) },
            title = { Text(stringResource(R.string.title_no_voicemail_number)) },
            text = { Text(stringResource(R.string.msg_no_voicemail_number)) },
            dismissButton = { DialogDismissButton(onClick = { noVoicemailNumber = false }) { Text(stringResource(R.string.button_cancel)) } },
            confirmButton = {
                DialogConfirmButton(onClick = {
                    noVoicemailNumber = false
                    calls.openVoicemailSettings()
                }) { Text(stringResource(R.string.button_open_settings)) }
            },
        )
    }
}
