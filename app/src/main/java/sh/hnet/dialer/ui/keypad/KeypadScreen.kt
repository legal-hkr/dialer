@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.keypad

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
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
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.model.BookContact
import sh.hnet.dialer.model.ContactRow
import sh.hnet.dialer.model.DialAction
import sh.hnet.dialer.model.PhoneBook
import sh.hnet.dialer.model.PhoneEntry
import sh.hnet.dialer.model.SimAccount
import sh.hnet.dialer.model.SimChoice
import sh.hnet.dialer.model.SimPick
import sh.hnet.dialer.phone.PhoneProblem
import sh.hnet.dialer.ui.calls.LocalCalls
import sh.hnet.dialer.ui.calls.showMessage
import sh.hnet.dialer.ui.calls.slotLabel
import sh.hnet.dialer.ui.components.ProblemCard
import sh.hnet.dialer.ui.people.ContactIntents
import sh.hnet.dialer.ui.people.typeLabel

/**
 * The Keypad destination (SPEC §5, board 01): the results area (the phone's problem card, T9's matches,
 * the chips), the number, the line under it, the keys and Call. No top bar. Calls go through the
 * app's [sh.hnet.dialer.ui.calls.CallViewModel], which asks for the permissions and says what failed.
 *
 * @param onOpenSearch T9's "All (n)": the search page with the typed digits
 * @param onOpenPerson A long press on a T9 match
 */
@Composable
fun KeypadScreen(snackbars: SnackbarHostState, messageScope: CoroutineScope, onOpenSearch: (String) -> Unit, onOpenPerson: (ContactRow) -> Unit, onOpenDetails: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val model: KeypadViewModel = viewModel()
    val calls = LocalCalls.current
    val input by model.input.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val matches by model.matches.collectAsStateWithLifecycle()
    val formatted = remember(input.text) { model.format(input.text) }
    val typed by model.typed.collectAsStateWithLifecycle()
    // Off the main thread, a keystroke behind at most (kept meanwhile, so the line doesn't blink on every key); emptied with the number
    val emergency = input.text.isNotEmpty() && typed.emergency
    // A contact's number typed whole names the contact; an unknown one its place (SPEC §5.1, §5.5)
    val owner = matches.owner?.takeIf { (_, phone) -> PhoneBook.same(phone.number, input.text) }
    val place = typed.place.takeIf { input.text.isNotEmpty() }
    val act: (DialAction?) -> Unit = { action -> action?.let { calls.perform(it, fromKeypad = true) } }
    // Two SIMs or more (SPEC §10.1): the SIM the call would use for this number, and the others in the button's menu
    val app = context.applicationContext as DialerApplication
    val sims by app.sims.state.collectAsStateWithLifecycle()
    val memory by app.simMemory.all.collectAsStateWithLifecycle(emptyMap())
    val remembered = owner?.let { memory[it.first.row.lookupKey] }
    val pick = remember(sims, remembered) { SimChoice.pick(sims.accounts, remembered, sims.defaultKey) }
    val split = !emergency && sims.accounts.size > 1

    val tones = remember { KeyTones(context) }
    LifecycleResumeEffect(tones) {
        tones.refresh()
        model.refreshCountry()
        onPauseOrDispose { tones.stop() }
    }
    DisposableEffect(tones) { onDispose { tones.release() } }

    val typeNumber = stringResource(R.string.msg_type_number)
    LaunchedEffect(model) {
        model.eventFlow.collect { event ->
            when (event) {
                KeypadEvent.TypeNumber -> messageScope.showMessage(snackbars, typeNumber)
            }
        }
    }

    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val paste: () -> Unit = {
        scope.launch {
            val text = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
            if (!text.isNullOrEmpty()) act(model.paste(text))
        }
    }
    val noContactsApp = stringResource(R.string.msg_no_contacts_app)

    // Phone layout on tablets and foldables too: centered, at most 600 dp wide (SPEC §2.4)
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxSize().widthIn(max = 600.dp).statusBarsPadding()) {
            // The results area: grows, its content kept at its bottom, just above the number; what doesn't fit (a low screen, a card with T9) is cut at the top, never under the number
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.BottomCenter) {
                Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Bottom, unbounded = true), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)) {
                    problem?.let { PhoneProblemCard(it, onOpenAirplaneSettings = calls::openAirplaneSettings, modifier = Modifier.padding(horizontal = 16.dp)) }
                    // Not with an emergency number: it is called at once, nothing to choose (board 01)
                    if (!emergency && !matches.isEmpty) {
                        T9Results(
                            matches,
                            onAll = { onOpenSearch(input.text) },
                            // A call from T9 is a keypad call: the digits clear once it went out (as AOSP after a call from its search)
                        onCall = { number, lookupKey -> calls.call(number, fromKeypad = true, lookupKey = lookupKey) },
                            onOpenPerson = onOpenPerson,
                            onOpenDetails = onOpenDetails,
                        )
                    }
                    // Only with a number (SPEC §5.3): not with an emergency number, not with a code
                    if (input.text.isNotEmpty() && !emergency && input.text.none { it == '*' || it == '#' }) {
                        Chips(
                            number = input.text,
                            onAddToContacts = { if (!ContactIntents.newContact(context, input.text)) messageScope.showMessage(snackbars, noContactsApp) },
                            onInsert = { act(model.insert(it)) },
                            onPaste = paste,
                        )
                    }
                }
            }
            NumberField(
                input = input,
                formatted = formatted,
                onPlaceCursor = model::placeCursor,
                onBackspace = { act(model.backspace()) },
                onClear = model::clear,
                onPaste = paste,
            )
            PlaceLine(emergency, owner, place)
            Spacer(Modifier.height(8.dp))
            DialPad(
                // Smaller keys while the call button has two lines
                keyHeight = if (split) 56.dp else 64.dp,
                onPress = tones::start,
                onRelease = { tones.stop(it) },
                onKey = { act(model.key(it)) },
                // Long press: 0 types `+`, 1 calls voicemail – only with nothing typed (as AOSP), else it types its 1
                onLongKey = { key ->
                    when (key) {
                        '0' -> act(model.plus())
                        '1' -> if (app.keypadNumber.value.text.isEmpty()) calls.callVoicemail() else act(model.key('1'))
                    }
                },
            )
            Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), contentAlignment = Alignment.Center) {
                if (split) {
                    SimCallButton(
                        accounts = sims.accounts,
                        pick = pick,
                        rememberedKey = remembered?.let { SimChoice.resolve(it, sims.accounts)?.key },
                        onCall = { act(model.call()) },
                        // With nothing typed Call fills in the last number; the SIMs wait for one
                        menuEnabled = input.text.isNotEmpty(),
                        onCallWith = { key -> calls.callWith(input.text, key, fromKeypad = true) },
                    )
                } else {
                    CallButton(emergency, onCall = { act(model.call()) })
                }
            }
        }
    }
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

/** The line under the number (SPEC §5.1): "Emergency number", the contact whose number it is ("Anna Nowak, mobile"), or an unknown number's place or country. */
@Composable
private fun PlaceLine(emergency: Boolean, owner: Pair<BookContact, PhoneEntry>?, place: String?) {
    Row(Modifier.fillMaxWidth().height(24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        when {
            emergency -> {
                Icon(painterResource(R.drawable.ic_emergency_filled), contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.label_emergency_number), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            }
            owner != null -> {
                val (contact, phone) = owner
                val type = typeLabel(phone)
                // The storage's types as a word inside the line ("Anna Nowak, mobile"); a custom label as the user wrote it
                val shown = if (phone.type != 0) type.lowercase(LocalConfiguration.current.locales[0]) else type
                Text(
                    if (shown.isEmpty()) contact.row.name else stringResource(R.string.label_dialer_place, contact.row.name, shown),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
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

/**
 * Call with two SIMs or more (SPEC §10.1): a split button – Call with the SIM it will use (the
 * remembered, the default, else "Choose SIM") on a second line, and the arrow opening the SIMs in
 * slot order; a SIM from the menu calls once and changes no memory.
 */
@Composable
private fun SimCallButton(accounts: List<SimAccount>, pick: SimPick, rememberedKey: String?, menuEnabled: Boolean, onCall: () -> Unit, onCallWith: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val chosen = (pick as? SimPick.Account)?.key
    val second = accounts.firstOrNull { it.key == chosen }?.name ?: stringResource(R.string.label_choose_sim_short)
    val choose = stringResource(R.string.content_description_choose_sim)
    Box {
        SplitButtonLayout(
            leadingButton = {
                SplitButtonDefaults.LeadingButton(onClick = onCall, modifier = Modifier.height(64.dp)) {
                    Icon(painterResource(R.drawable.ic_call_filled), contentDescription = null, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(stringResource(R.string.button_call), style = MaterialTheme.typography.titleMedium)
                        Text(second, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            },
            trailingButton = {
                SplitButtonDefaults.TrailingButton(checked = open, onCheckedChange = { open = it }, enabled = menuEnabled, modifier = Modifier.height(64.dp).width(56.dp).semantics { contentDescription = choose }) {
                    Icon(painterResource(if (open) R.drawable.ic_arrow_drop_up else R.drawable.ic_arrow_drop_down), contentDescription = null)
                }
            },
        )
        DropdownMenuPopup(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                accounts.forEachIndexed { index, account ->
                    val slot = slotLabel(account)
                    val line = when {
                        !account.enabled -> stringResource(R.string.label_sim_off)
                        account.key == rememberedKey && account.slot != null -> stringResource(R.string.label_sim_remembered, account.slot)
                        else -> slot
                    }
                    SelectableDropdownMenuItem(
                        selected = account.key == chosen,
                        onClick = {
                            open = false
                            onCallWith(account.key)
                        },
                        text = { Text(account.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        shapes = MenuDefaults.itemShape(index, accounts.size),
                        supportingText = line?.let { { Text(it) } },
                        // As board 05: the SIM's icon first, a check at the end of the one Call would use
                        leadingIcon = { Icon(painterResource(R.drawable.ic_sim_card), contentDescription = null, modifier = Modifier.size(20.dp)) },
                        selectedLeadingIcon = { Icon(painterResource(R.drawable.ic_sim_card), contentDescription = null, modifier = Modifier.size(20.dp)) },
                        trailingContent = { if (account.key == chosen) Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(20.dp)) },
                        enabled = account.enabled,
                    )
                }
            }
        }
    }
}
