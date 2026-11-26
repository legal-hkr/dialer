@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.keypad

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import sh.hnet.dialer.R
import sh.hnet.dialer.phone.PhoneProblem
import sh.hnet.dialer.ui.components.ProblemCard

/** The phone permissions Call asks for in one system dialog (the Phone group); the dialer role brings them later. */
private val PHONE_PERMISSIONS = arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)

/**
 * The Keypad destination (SPEC §5, board 01): the results area (the phone's problem card, the chips),
 * the number, the line under it, the keys and Call. No top bar. T9 results come with part 1b.
 */
@Composable
fun KeypadScreen(snackbars: SnackbarHostState, messageScope: CoroutineScope, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val model: KeypadViewModel = viewModel()
    val input by model.input.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val formatted = remember(input.text) { model.format(input.text) }
    val emergency = remember(input.text) { model.isEmergency(input.text) }
    val place = remember(input.text, emergency) { if (emergency) null else model.place(input.text) }

    val tones = remember { KeyTones(context) }
    LifecycleResumeEffect(tones) {
        tones.refresh()
        model.refreshCountry()
        onPauseOrDispose { tones.stop() }
    }
    DisposableEffect(tones) { onDispose { tones.release() } }

    // What waits for the answer is kept by the model, so a screen recreated meanwhile still carries it out
    val askPhone = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        // An empty answer is a request the system dropped (another was showing), not a refusal
        if (result.isNotEmpty()) model.afterPhonePermission(granted = result[Manifest.permission.CALL_PHONE] == true)
    }
    var noVoicemailNumber by remember { mutableStateOf(false) }
    val typeNumber = stringResource(R.string.msg_type_number)
    val sendingCode = stringResource(R.string.msg_sending_code)
    val emergencyNotPlaced = stringResource(R.string.msg_emergency_not_placed)
    val pageMissing = stringResource(R.string.msg_system_page_missing)
    val callFailed = stringResource(R.string.msg_call_not_placed)
    LaunchedEffect(model) {
        model.eventFlow.collect { event ->
            when (event) {
                KeypadEvent.TypeNumber -> messageScope.show(snackbars, typeNumber)
                KeypadEvent.CodeSent -> messageScope.show(snackbars, sendingCode)
                KeypadEvent.AskPhone -> askPhone.launch(PHONE_PERMISSIONS)
                KeypadEvent.NoVoicemailNumber -> noVoicemailNumber = true
                KeypadEvent.EmergencyNotPlaced -> messageScope.show(snackbars, emergencyNotPlaced)
                KeypadEvent.PageMissing -> messageScope.show(snackbars, pageMissing)
                KeypadEvent.CallFailed -> messageScope.show(snackbars, callFailed)
            }
        }
    }

    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val paste: () -> Unit = {
        scope.launch {
            val text = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
            if (!text.isNullOrEmpty()) model.insert(text)
        }
    }
    val noContactsApp = stringResource(R.string.msg_no_contacts_app)

    // Phone layout on tablets and foldables too: centered, at most 600 dp wide (SPEC §2.4)
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxSize().widthIn(max = 600.dp).statusBarsPadding()) {
            // The results area: grows, its content kept at its bottom, just above the number
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)) {
                problem?.let { PhoneProblemCard(it, onOpenAirplaneSettings = model::openAirplaneSettings, modifier = Modifier.padding(horizontal = 16.dp)) }
                // Only with a number (SPEC §5.3): not with an emergency number, not with a code
                if (input.text.isNotEmpty() && !emergency && input.text.none { it == '*' || it == '#' }) {
                    Chips(
                        number = input.text,
                        onAddToContacts = { if (!addToContacts(context, input.text)) messageScope.show(snackbars, noContactsApp) },
                        onInsert = model::insert,
                        onPaste = paste,
                    )
                }
            }
            NumberField(
                input = input,
                formatted = formatted,
                onPlaceCursor = model::placeCursor,
                onBackspace = model::backspace,
                onClear = model::clear,
                onPaste = paste,
            )
            PlaceLine(emergency, place)
            Spacer(Modifier.height(8.dp))
            DialPad(
                onPress = tones::start,
                onRelease = { tones.stop(it) },
                onKey = model::key,
                onLongKey = model::longKey,
            )
            Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), contentAlignment = Alignment.Center) {
                CallButton(emergency, onCall = model::call)
            }
        }
    }

    if (noVoicemailNumber) {
        AlertDialog(
            onDismissRequest = { noVoicemailNumber = false },
            icon = { Icon(painterResource(R.drawable.ic_voicemail), contentDescription = null) },
            title = { Text(stringResource(R.string.title_no_voicemail_number)) },
            text = { Text(stringResource(R.string.msg_no_voicemail_number)) },
            dismissButton = { TextButton(onClick = { noVoicemailNumber = false }) { Text(stringResource(R.string.button_cancel)) } },
            confirmButton = {
                TextButton(onClick = {
                    noVoicemailNumber = false
                    model.openVoicemailSettings()
                }) { Text(stringResource(R.string.button_open_settings)) }
            },
        )
    }
}

private fun CoroutineScope.show(snackbars: SnackbarHostState, text: String) = launch {
    snackbars.currentSnackbarData?.dismiss()
    snackbars.showSnackbar(text, duration = SnackbarDuration.Short)
}

/** The phone's state over the keypad (SPEC §11); calling stays possible under every card. */
@Composable
private fun PhoneProblemCard(problem: PhoneProblem, onOpenAirplaneSettings: () -> Unit, modifier: Modifier) {
    when (problem) {
        PhoneProblem.NO_SIM -> ProblemCard(R.drawable.ic_no_sim, stringResource(R.string.title_no_sim), stringResource(R.string.msg_emergency_only), modifier)
        PhoneProblem.SIM_LOCKED -> ProblemCard(R.drawable.ic_lock, stringResource(R.string.title_sim_locked), stringResource(R.string.msg_sim_locked), modifier)
        PhoneProblem.AIRPLANE_WIFI_CALLING -> ProblemCard(R.drawable.ic_airplanemode_active, stringResource(R.string.title_airplane_mode), stringResource(R.string.msg_airplane_wifi), modifier)
        PhoneProblem.AIRPLANE -> ProblemCard(
            R.drawable.ic_airplanemode_active,
            stringResource(R.string.title_airplane_mode),
            stringResource(R.string.msg_airplane_off),
            modifier,
            action = stringResource(R.string.button_open_settings),
            onAction = onOpenAirplaneSettings,
        )
        PhoneProblem.NO_SERVICE -> ProblemCard(R.drawable.ic_signal_cellular_off, stringResource(R.string.title_no_service), stringResource(R.string.msg_emergency_only), modifier)
    }
}

/** The chips under the results (SPEC §5.3), only with a number: Add to contacts, Message (with an SMS app), Insert. */
@Composable
private fun Chips(number: String, onAddToContacts: () -> Unit, onInsert: (String) -> Unit, onPaste: () -> Unit) {
    val context = LocalContext.current
    val message = remember(number) { Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)) }
    val canMessage = remember(context) { context.packageManager.resolveActivity(message, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())) != null }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AssistChip(
            onClick = onAddToContacts,
            label = { Text(stringResource(R.string.button_add_to_contacts)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_person_add), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
        )
        if (canMessage) {
            AssistChip(
                onClick = { runCatching { context.startActivity(message) } },
                label = { Text(stringResource(R.string.button_message)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_sms), contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
            )
        }
        InsertChip(onInsert, onPaste)
    }
}

/** Insert: a menu with Pause and Wait (they type `,` and `;`), then Paste. */
@Composable
private fun InsertChip(onInsert: (String) -> Unit, onPaste: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { open = true },
            label = { Text(stringResource(R.string.button_insert)) },
            trailingIcon = { Icon(painterResource(R.drawable.ic_arrow_drop_down), contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
            // The active (tonal) look while its menu is open
            colors = if (open) AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.secondaryContainer, labelColor = MaterialTheme.colorScheme.onSecondaryContainer) else AssistChipDefaults.assistChipColors(),
        )
        DropdownMenuPopup(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 2)) {
                InsertItem(R.drawable.ic_pause, stringResource(R.string.menu_pause), ",", 0, 2) { open = false; onInsert(",") }
                InsertItem(R.drawable.ic_hourglass_empty, stringResource(R.string.menu_wait), ";", 1, 2) { open = false; onInsert(";") }
            }
            Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(1, 2)) {
                InsertItem(R.drawable.ic_content_paste, stringResource(R.string.menu_paste), null, 0, 1) { open = false; onPaste() }
            }
        }
    }
}

@Composable
private fun InsertItem(icon: Int, text: String, sign: String?, index: Int, count: Int, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp)) },
        // The sign it types, where it has one
        trailingContent = { if (sign != null) Text(sign, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) },
        shape = MenuDefaults.itemShape(index, count).shape,
        onClick = onClick,
    )
}

/** Opens the contacts app's new contact with the number; false when no app takes it. */
private fun addToContacts(context: Context, number: String): Boolean = try {
    context.startActivity(Intent(ContactsContract.Intents.Insert.ACTION).setType(ContactsContract.RawContacts.CONTENT_TYPE).putExtra(ContactsContract.Intents.Insert.PHONE, number))
    true
} catch (_: ActivityNotFoundException) {
    false
}

/** The line under the number (SPEC §5.1): "Emergency number", or an unknown number's place or country. */
@Composable
private fun PlaceLine(emergency: Boolean, place: String?) {
    Row(Modifier.fillMaxWidth().height(24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        when {
            emergency -> {
                Icon(painterResource(R.drawable.ic_emergency_filled), contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.label_emergency_number), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            }
            place != null -> {
                Icon(painterResource(R.drawable.ic_location_on), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(place, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Call (SPEC §5.1): the round button with the handset; for an emergency number the wide "Emergency call" in the error roles (§5.6). */
@Composable
private fun CallButton(emergency: Boolean, onCall: () -> Unit) {
    if (emergency) {
        Button(
            onClick = onCall,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
            modifier = Modifier.height(64.dp).widthIn(min = 200.dp),
        ) {
            Icon(painterResource(R.drawable.ic_emergency_filled), contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.button_emergency_call), style = MaterialTheme.typography.titleMedium)
        }
    } else {
        val call = stringResource(R.string.content_description_call)
        Button(
            onClick = onCall,
            shape = CircleShape,
            modifier = Modifier.height(64.dp).widthIn(min = 144.dp).semantics { contentDescription = call },
        ) {
            Icon(painterResource(R.drawable.ic_call_filled), contentDescription = null, modifier = Modifier.size(28.dp))
        }
    }
}
