@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.people

import android.app.Application
import android.content.ClipData
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.data.HistoryState
import sh.hnet.dialer.data.PersonDetails
import sh.hnet.dialer.model.PhoneBook
import sh.hnet.dialer.model.PhoneEntry
import sh.hnet.dialer.model.Recents
import sh.hnet.dialer.model.SimChoice
import sh.hnet.dialer.ui.blocking.rememberBlockTargets
import sh.hnet.dialer.ui.calls.LocalCalls
import sh.hnet.dialer.ui.calls.SimSheet
import sh.hnet.dialer.ui.components.Avatar
import sh.hnet.dialer.ui.components.RowIcon
import sh.hnet.dialer.ui.components.SettingsGroup
import sh.hnet.dialer.ui.components.SettingsLinkRow
import sh.hnet.dialer.ui.components.TooltipIconButton
import sh.hnet.dialer.ui.components.settingsRowColors
import sh.hnet.dialer.ui.recents.CallRow

/**
 * The person page (SPEC §7.2, board 03): the avatar and name, the numbers to call (the default one's
 * button filled), then Edit and Open in Contacts, which leave the app. The star shows whether the
 * contact is a favorite and opens it in Contacts, where favorites are kept. The SIM row, the calls
 * with the person and blocking come with stages 3 and 4.
 *
 * @param onGone The contact was deleted while the page was open: back, with `msg_contact_gone`
 * @param onNoContactsApp Nothing takes Edit or Open in Contacts
 * @param onEditBeforeCalling Long press › Edit before calling: the number on the keypad
 * @param onOpenCalls Show all: the details of every call with this person (the first call's key, all their numbers)
 */
@Composable
fun PersonScreen(
    lookupKey: String,
    id: Long,
    onBack: () -> Unit,
    onGone: () -> Unit,
    onNoContactsApp: () -> Unit,
    onEditBeforeCalling: (String) -> Unit,
    onOpenCalls: (String, List<String>) -> Unit,
    snackbars: SnackbarHostState,
    messageScope: CoroutineScope,
) {
    val application = LocalContext.current.applicationContext as Application
    val model = viewModel { PersonViewModel(application, lookupKey, id) }
    val state by model.state.collectAsStateWithLifecycle()
    val gone by rememberUpdatedState(onGone)
    val leave by rememberUpdatedState(onBack)
    LaunchedEffect(state) {
        when (state) {
            PersonState.Gone -> gone()
            PersonState.Unavailable -> leave()
            else -> {}
        }
    }
    val details = (state as? PersonState.Ready)?.details
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {},
            navigationIcon = { TooltipIconButton(R.drawable.ic_arrow_back, stringResource(R.string.content_description_back), onBack) },
            actions = {
                if (details != null) {
                    TooltipIconButton(
                        if (details.starred) R.drawable.ic_star else R.drawable.ic_star_outlined,
                        stringResource(R.string.content_description_favorite),
                        { if (!ContactIntents.view(context, details.lookupKey, details.id)) onNoContactsApp() },
                    )
                }
            },
        )
        if (details != null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                PersonContent(details, Modifier.widthIn(max = 600.dp), onNoContactsApp, onEditBeforeCalling, onOpenCalls, snackbars, messageScope)
            }
        }
    }
}

@Composable
private fun PersonContent(
    details: PersonDetails,
    modifier: Modifier,
    onNoContactsApp: () -> Unit,
    onEditBeforeCalling: (String) -> Unit,
    onOpenCalls: (String, List<String>) -> Unit,
    snackbars: SnackbarHostState,
    messageScope: CoroutineScope,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val app = context.applicationContext as DialerApplication
    val history by app.history.state.collectAsStateWithLifecycle()
    val numbers = remember(details.phones) { details.phones.map { it.number } }
    // Every call with this person, on any of the numbers (SPEC §7.2)
    val calls = remember(history, numbers) { (history as? HistoryState.Ready)?.calls?.filter { PhoneBook.isCallOf(numbers, it.numberKey, it.number) }.orEmpty() }
    val zone = remember { ZoneId.systemDefault() }
    val today = remember(calls) { LocalDate.now() }
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(details.name, details.lookupKey, details.photo, 120.dp, hint = details.thumbnail, initials = details.initials)
            Spacer(Modifier.height(16.dp))
            // The whole name, however long: it scrolls sideways rather than being cut (SPEC §23)
            Text(
                details.name,
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.horizontalScroll(rememberScrollState()).semantics { heading() },
            )
        }
        SettingsGroup {
            details.phones.forEach { phone -> row { shapes -> NumberRow(phone, details.lookupKey, shapes, onEditBeforeCalling) } }
        }
        // Two SIMs or more: the SIM this person's calls go out with (SPEC §7.2)
        PersonSimRow(details.lookupKey)
        // The three latest calls with this person, and Show all (SPEC §7.2)
        if (calls.isNotEmpty()) {
            Column {
                Text(
                    stringResource(R.string.title_calls),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, bottom = 8.dp).semantics { heading() },
                )
                SettingsGroup {
                    for (call in calls.take(LATEST)) row { shapes -> CallRow(call, today, Recents.dayOf(call.date, zone), shapes) }
                    row { shapes ->
                        SegmentedListItem(onClick = { onOpenCalls(calls.first().numberKey, numbers) }, shapes = shapes, colors = settingsRowColors()) {
                            Text(stringResource(R.string.button_show_all_calls, calls.size), color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
        // Block the person's numbers, or unblock them when every one is blocked (SPEC §7.2), where the app may
        val targets = rememberBlockTargets(remember(details.phones) { details.phones.map { it.number } })
        SettingsGroup {
            row { shapes ->
                SettingsLinkRow(shapes, R.drawable.ic_edit, stringResource(R.string.button_edit), onClick = { if (!ContactIntents.edit(context, details.lookupKey, details.id)) onNoContactsApp() })
            }
            row { shapes ->
                SettingsLinkRow(shapes, R.drawable.ic_contacts, stringResource(R.string.button_open_in_contacts), onClick = { if (!ContactIntents.view(context, details.lookupKey, details.id)) onNoContactsApp() })
            }
            targets?.let { targets ->
                row { shapes ->
                    SegmentedListItem(
                        onClick = { targets.toggle(app.blocked, resources, snackbars, messageScope) },
                        shapes = shapes,
                        colors = settingsRowColors(),
                        leadingContent = { RowIcon(R.drawable.ic_block) },
                    ) {
                        Text(targets.label())
                    }
                }
            }
        }
    }
}

/**
 * One number (SPEC §7.2): the number whole, its type (", default" for the default one); Call at the
 * end – filled for the default number, tonal for the others – and Message before it with an SMS app.
 * A tap calls; a long press offers Copy number and Edit before calling.
 */
@Composable
private fun NumberRow(phone: PhoneEntry, lookupKey: String, shapes: ListItemShapes, onEditBeforeCalling: (String) -> Unit) {
    val context = LocalContext.current
    val calls = LocalCalls.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val message = remember(phone.number) { ContactIntents.message(context, phone.number) }
    var menu by remember { mutableStateOf(false) }
    val type = typeLabel(phone)
    val second = if (phone.isDefault) {
        val default = stringResource(R.string.label_default_number)
        if (type.isEmpty()) default else stringResource(R.string.label_dialer_place, type, default)
    } else type
    Box {
        SegmentedListItem(
            onClick = { calls.call(phone.number, lookupKey = lookupKey) },
            onLongClick = { menu = true },
            shapes = shapes,
            colors = settingsRowColors(),
            supportingContent = if (second.isNotEmpty()) ({ Text(second, maxLines = 1, overflow = TextOverflow.Ellipsis) }) else null,
            trailingContent = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (message != null) {
                        FilledTonalIconButton(onClick = { ContactIntents.send(context, message) }) {
                            Icon(painterResource(R.drawable.ic_sms), contentDescription = stringResource(R.string.button_message))
                        }
                    }
                    val call = stringResource(R.string.content_description_call)
                    if (phone.isDefault) {
                        FilledIconButton(onClick = { calls.call(phone.number, lookupKey = lookupKey) }) { Icon(painterResource(R.drawable.ic_call), contentDescription = call) }
                    } else {
                        FilledTonalIconButton(onClick = { calls.call(phone.number, lookupKey = lookupKey) }) { Icon(painterResource(R.drawable.ic_call), contentDescription = call) }
                    }
                }
            },
        ) {
            Text(phone.display, style = MaterialTheme.typography.bodyLarge)
        }
        DropdownMenuPopup(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.menu_copy_number), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_content_copy), contentDescription = null, modifier = Modifier.size(20.dp)) },
                    shape = MenuDefaults.itemShape(0, 2).shape,
                    onClick = {
                        menu = false
                        // No snackbar: the system shows its own confirmation of a copy (as Contacts)
                        scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, phone.number))) }
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.menu_edit_before_calling), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_dialpad), contentDescription = null, modifier = Modifier.size(20.dp)) },
                    shape = MenuDefaults.itemShape(1, 2).shape,
                    onClick = {
                        menu = false
                        onEditBeforeCalling(phone.number)
                    },
                )
            }
        }
    }
}

/** How many of the latest calls the person page shows (SPEC §7.2). */
private const val LATEST = 3

/**
 * The person's SIM (SPEC §7.2), only with two SIMs or more: "SIM card: Play" – the remembered one
 * ("Remembered for this person"), else the system's default ("Default SIM", the owner's choice of
 * 28 Nov 2026 over the SPEC's "Ask every time", which wasn't true then), else "Choose SIM" ("Ask
 * every time"); Change opens the sheet, where choosing remembers and the last row forgets – named
 * "Default SIM (Orange)" where there is one, since the calls then go with it.
 */
@Composable
private fun PersonSimRow(lookupKey: String) {
    val app = LocalContext.current.applicationContext as DialerApplication
    val sims by app.sims.state.collectAsStateWithLifecycle()
    val memory by app.simMemory.all.collectAsStateWithLifecycle(emptyMap())
    if (sims.accounts.size < 2) return
    val scope = rememberCoroutineScope()
    var choosing by rememberSaveable { mutableStateOf(false) }
    val remembered = memory[lookupKey]?.let { SimChoice.resolve(it, sims.accounts) }
    val shown = remembered ?: sims.account(sims.defaultKey)
    SettingsGroup {
        row { shapes ->
            SegmentedListItem(
                onClick = { choosing = true },
                shapes = shapes,
                colors = settingsRowColors(),
                leadingContent = { RowIcon(R.drawable.ic_sim_card) },
                supportingContent = {
                    Text(
                        stringResource(
                            when {
                                remembered != null -> R.string.label_sim_remembered_person
                                shown != null -> R.string.label_sim_default
                                else -> R.string.label_sim_ask_every_time
                            },
                        ),
                    )
                },
                trailingContent = { TextButton(onClick = { choosing = true }) { Text(stringResource(R.string.button_change)) } },
            ) {
                Text(stringResource(R.string.label_sim_for_person, shown?.name ?: stringResource(R.string.label_choose_sim_short)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (choosing) {
        SimSheet(
            accounts = sims.accounts,
            target = null,
            remember = false,
            onPick = { key, _ ->
                choosing = false
                sims.account(key)?.let { account -> scope.launch { app.simMemory.remember(lookupKey, account) } }
            },
            onDismiss = { choosing = false },
            askEveryTime = {
                choosing = false
                scope.launch { app.simMemory.forget(lookupKey) }
            },
            defaultName = sims.account(sims.defaultKey)?.name,
        )
    }
}
