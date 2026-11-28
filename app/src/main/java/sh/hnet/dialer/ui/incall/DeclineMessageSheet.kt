@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.incall

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.settingsRowColors

/**
 * Decline with a message (SPEC §12.3, board 06): who it goes to, the system's quick responses – a tap
 * declines and sends at once, no confirmation (the text and the receiver are in sight) – then "Write
 * your own", which brings a field with Send and decline into the sheet above the keyboard; Edit quick
 * responses opens the system's page. Telecom sends the message itself; it offers this (and loads the
 * responses) only with a default SMS app on the phone.
 *
 * @param responses The system's quick responses; null while Telecom is still loading them
 */
@Composable
internal fun DeclineMessageSheet(caller: Caller, responses: List<String>?, onSend: (String) -> Unit, onEditResponses: () -> Unit, onDismiss: () -> Unit) {
    var writing by rememberSaveable { mutableStateOf(false) }
    var own by rememberSaveable { mutableStateOf("") }
    // Fully open: the field and the keyboard need the room
    val state = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
            Text(stringResource(R.string.button_decline_with_message), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 8.dp).semantics { heading() })
            Text(
                // A contact's number with its type; an unknown number alone (its second line is a place, not a type)
                caller.kind?.takeIf { caller.contact != null }?.let { stringResource(R.string.label_message_to, caller.name, it) } ?: stringResource(R.string.label_message_to_number, caller.name),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp, top = 4.dp),
            )
            // An empty response would decline without a message
            val quick = responses.orEmpty().filter { it.isNotBlank() }
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                quick.forEachIndexed { index, text ->
                    SegmentedListItem(onClick = { onSend(text) }, shapes = groupShapes(index, quick.size + 1), colors = settingsRowColors()) {
                        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                SegmentedListItem(
                    onClick = { writing = true },
                    shapes = groupShapes(quick.size, quick.size + 1),
                    colors = settingsRowColors(),
                    leadingContent = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                ) {
                    Text(stringResource(R.string.button_write_own), color = MaterialTheme.colorScheme.primary)
                }
            }
            if (writing) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = own,
                        onValueChange = { own = it },
                        label = { Text(stringResource(R.string.hint_message)) },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                    Button(onClick = { onSend(own.trim()) }, enabled = own.isNotBlank(), modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Text(stringResource(R.string.button_send_and_decline), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.CenterEnd) {
                TextButton(onClick = onEditResponses) {
                    Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Text(stringResource(R.string.button_edit_quick_responses), modifier = Modifier.padding(start = ButtonDefaults.IconSpacing))
                }
            }
        }
    }
}
