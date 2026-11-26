package sh.hnet.dialer.ui.incall

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import sh.hnet.dialer.R
import sh.hnet.dialer.model.CallModel

/** The failed call's card again, from the snackbar's Show (SPEC §10.3): the system's label and description, Close and Call again. */
@Composable
fun FailedCallDialog(call: CallModel, onDismiss: () -> Unit, onCallAgain: () -> Unit) {
    val end = call.end
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(R.drawable.ic_phone_disabled), contentDescription = null) },
        title = { Text(end?.label?.takeIf { it.isNotBlank() } ?: stringResource(R.string.title_call_failed)) },
        text = end?.description?.takeIf { it.isNotBlank() }?.let { { Text(it) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.button_close)) } },
        confirmButton = {
            if (!call.number.isNullOrBlank()) TextButton(onClick = onCallAgain) { Text(stringResource(R.string.button_call_again)) }
        },
    )
}
