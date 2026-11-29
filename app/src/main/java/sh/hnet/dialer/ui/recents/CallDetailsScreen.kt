@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package sh.hnet.dialer.ui.recents

import android.content.ClipData
import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.calls.Callers
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.data.HistoryState
import sh.hnet.dialer.model.CallEntry
import sh.hnet.dialer.model.CallKind
import sh.hnet.dialer.model.ContactRow
import sh.hnet.dialer.model.PhoneBook
import sh.hnet.dialer.model.Presentation
import sh.hnet.dialer.model.Recents
import sh.hnet.dialer.ui.blocking.rememberBlockTargets
import sh.hnet.dialer.ui.calls.LocalCalls
import sh.hnet.dialer.ui.components.SettingsGroup
import sh.hnet.dialer.ui.components.TooltipIconButton
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.settingsRowColors
import sh.hnet.dialer.ui.incall.CallerAvatar
import sh.hnet.dialer.ui.people.ContactIntents

/**
 * A number's calls (SPEC §6.6, board 02): who it is, the actions – Call, Message with an SMS app,
 * Add or Contact, Copy, Edit number – every call of the number with what the history says about it,
 * Block or Unblock, and Delete from history. Closes itself once the number has no calls left.
 *
 * @param key The number's key ([CallEntry.numberKey])
 * @param numbers A contact's numbers, for all its calls (the person page's Show all); empty: [key]'s alone
 * @param onDeleted Delete from history: the page closes and Recents offers Undo
 */
@Composable
fun CallDetailsScreen(
    key: String,
    numbers: List<String>,
    snackbars: SnackbarHostState,
    messageScope: CoroutineScope,
    onBack: () -> Unit,
    onOpenPerson: (ContactRow) -> Unit,
    onEditBeforeCalling: (String) -> Unit,
    onNoContactsApp: () -> Unit,
    onDeleted: (List<Long>) -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as DialerApplication
    val state by app.history.state.collectAsStateWithLifecycle()
    val book by app.contactBook.state.collectAsStateWithLifecycle()
    val ready = state as? HistoryState.Ready
    val calls = remember(ready, key, numbers) {
        ready?.let { state -> if (numbers.isEmpty()) Recents.callsOf(key, state.calls) else state.calls.filter { PhoneBook.isCallOf(numbers, it.numberKey, it.number) } }.orEmpty()
    }
    val resources = LocalResources.current
    // Deleted (here or elsewhere) or access gone: nothing to show
    LaunchedEffect(ready, calls.isEmpty(), state) {
        if ((ready != null && calls.isEmpty()) || state == HistoryState.NoAccess) onBack()
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {},
            navigationIcon = { TooltipIconButton(R.drawable.ic_arrow_back, stringResource(R.string.content_description_back), onBack) },
        )
        val first = calls.firstOrNull() ?: return@Column
        val region = remember { app.contactSource.region() }
        // The contact through an index and an unknown number's place from the geocoder: off the main thread, the number meanwhile
        // (the bare number meanwhile, nothing worked out: hidden and payphone callers are named at once, as they need nothing)
        val placeholder = remember(first.number, first.presentation) {
            if (first.presentation == Presentation.ALLOWED && first.number.isNotBlank()) Caller(first.number, null, null, null) else Callers.of(context, first.number, first.presentation, region) { null }
        }
        val caller by produceState(placeholder, first.number, first.presentation, book) {
            value = withContext(Dispatchers.Default) {
                val index = (book as? BookState.Ready)?.let { PhoneBook.ownerIndex(it.contacts) } ?: PhoneBook.NumberIndex()
                Callers.of(context, first.number, first.presentation, region) { index[it] }
            }
        }
        val number = first.number.takeIf { first.presentation == Presentation.ALLOWED && it.isNotBlank() }
        // Called, copied and edited with its extension
        val dialed = number?.let { first.dialed }
        val targetNumbers = remember(calls, number, numbers) {
            if (numbers.isEmpty()) listOfNotNull(number) else calls.filter { it.presentation == Presentation.ALLOWED && it.number.isNotBlank() }.distinctBy { it.numberKey }.map { it.number }
        }
        val targets = rememberBlockTargets(targetNumbers)
        // Read again on every return (past midnight, a new time zone)
        var clock by remember { mutableStateOf(ZoneId.systemDefault() to LocalDate.now()) }
        LifecycleResumeEffect(Unit) {
            clock = ZoneId.systemDefault() to LocalDate.now()
            onPauseOrDispose { }
        }
        val (zone, today) = clock
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            // Lazy: a number may have hundreds of calls (voicemail, a partner)
            LazyColumn(
                Modifier.fillMaxSize().widthIn(max = 600.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
            ) {
                item(key = "hero") { Hero(first, caller, dialed, onEditBeforeCalling) }
                if (dialed != null) {
                    item(key = "actions") {
                        Box(Modifier.padding(top = 16.dp)) { Actions(dialed, caller.contact?.row, known = caller !== placeholder, onOpenPerson, onEditBeforeCalling, onNoContactsApp) }
                    }
                }
                item(key = "calls") {
                    Text(
                        stringResource(R.string.title_calls),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
                    )
                }
                items(calls.withIndex().toList(), key = { it.value.id }) { (index, call) ->
                    Box(Modifier.padding(bottom = if (index < calls.lastIndex) 2.dp else 0.dp)) {
                        CallRow(call, today, Recents.dayOf(call.date, zone), groupShapes(index, calls.size))
                    }
                }
                // Block or Unblock (SPEC §6.6), where the app may: the number, or with a contact's calls all of its numbers; Delete from history
                item(key = "delete") {
                    Box(Modifier.padding(top = 16.dp)) {
                        DeleteGroup(
                            block = targets?.label(),
                            onBlock = { targets?.toggle(app.blocked, resources, snackbars, messageScope) },
                            // The number's calls; its voicemails are deleted in Recents' player, one by one
                            onDelete = calls.filter { it.kind != CallKind.VOICEMAIL }.map { it.id }.takeIf { it.isNotEmpty() }?.let { ids -> { onDeleted(ids) } },
                        )
                    }
                }
            }
        }
    }
}

/** Block or Unblock ([block]: the row's label, null: none), then Delete from history in the error color (SPEC §6.6). */
@Composable
private fun DeleteGroup(block: String?, onBlock: () -> Unit, onDelete: (() -> Unit)?) {
    SettingsGroup {
        if (block != null) {
            row { shapes ->
                SegmentedListItem(
                    onClick = onBlock,
                    shapes = shapes,
                    colors = settingsRowColors(),
                    leadingContent = { Icon(painterResource(R.drawable.ic_block), contentDescription = null) },
                ) {
                    Text(block)
                }
            }
        }
        onDelete?.let { delete ->
            row { shapes ->
                SegmentedListItem(
                    onClick = delete,
                    shapes = shapes,
                    colors = settingsRowColors(),
                    leadingContent = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                ) {
                    Text(stringResource(R.string.button_delete_from_history), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

/**
 * Who it is (SPEC §6.6): the avatar, the name or number whole (it scrolls sideways rather than being
 * cut), and the number for a contact or the place for an unknown number. A long press on the name
 * offers Copy number and Edit before calling.
 */
@Composable
private fun Hero(first: CallEntry, caller: Caller, number: String?, onEditBeforeCalling: (String) -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CallerAvatar(first.presentation, caller, 96.dp)
        Spacer(Modifier.height(16.dp))
        Box {
            Text(
                caller.name,
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .combinedClickable(enabled = number != null, onClick = {}, onLongClick = { menu = true })
                    .semantics { heading() },
            )
            if (number != null) {
                DropdownMenuPopup(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_copy_number), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_content_copy), contentDescription = null, modifier = Modifier.size(20.dp)) },
                            shape = MenuDefaults.itemShape(0, 2).shape,
                            onClick = {
                                menu = false
                                // No snackbar: the system shows its own confirmation of a copy
                                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, number))) }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_edit_before_calling), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_dialpad), contentDescription = null, modifier = Modifier.size(20.dp)) },
                            shape = MenuDefaults.itemShape(1, 2).shape,
                            onClick = {
                                menu = false
                                onEditBeforeCalling(number)
                            },
                        )
                    }
                }
            }
        }
        // A contact's number under the name; an unknown number's place (the number is the name then)
        val second = if (caller.contact != null) caller.phone?.display else caller.detail
        second?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, modifier = Modifier.horizontalScroll(rememberScrollState()))
        }
    }
}

/**
 * The actions (SPEC §6.6) as Contacts' quick actions (the owner, 27 Nov 2026; decisions-m3 item 1):
 * icon-only tonal pills of equal width, 56 dp high, 8 dp apart, each a full pill and a little squarer
 * while pressed, the name in a tooltip – Call, Message (with an SMS app), Add or Contact, Copy, Edit
 * number, in this order.
 */
@Composable
private fun Actions(number: String, contact: ContactRow?, known: Boolean, onOpenPerson: (ContactRow) -> Unit, onEditBeforeCalling: (String) -> Unit, onNoContactsApp: () -> Unit) {
    val context = LocalContext.current
    val calls = LocalCalls.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    // A message goes to the number without its extension, and a new contact gets the number the history gives
    val plain = number.substringBefore(',').substringBefore(';')
    val message = remember(number) { ContactIntents.message(context, plain) }
    val actions = buildList {
        // For the contact the page is about (two may share the number): their SIM
        add(Action(R.drawable.ic_call, R.string.button_call) { calls.call(number, lookupKey = contact?.lookupKey) })
        message?.let { add(Action(R.drawable.ic_sms, R.string.button_message) { ContactIntents.send(context, it) }) }
        if (contact != null) {
            add(Action(R.drawable.ic_contacts, R.string.label_open_person) { onOpenPerson(contact) })
        } else {
            // Not before the number's contact is looked up: a quick tap would add a contact that exists
            add(Action(R.drawable.ic_person_add, R.string.label_add_short) { if (known && !ContactIntents.newContact(context, plain)) onNoContactsApp() })
        }
        add(Action(R.drawable.ic_content_copy, R.string.button_copy) {
            // No snackbar: the system shows its own confirmation of a copy
            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, number))) }
        })
        add(Action(R.drawable.ic_dialpad, R.string.label_edit_number) { onEditBeforeCalling(number) })
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        actions.forEach { action ->
            val label = stringResource(action.label)
            // The weight on a box of the row itself, as in Contacts: given to the tooltip's wrapper it didn't reach the row
            Box(Modifier.weight(1f)) {
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
                    tooltip = { PlainTooltip { Text(label) } },
                    state = rememberTooltipState(),
                ) {
                    FilledTonalButton(
                        onClick = action.onClick,
                        // As the in-call buttons: 16 dp while pressed
                        shapes = ButtonDefaults.shapes(shape = CircleShape, pressedShape = RoundedCornerShape(16.dp)),
                        modifier = Modifier.fillMaxWidth().height(56.dp).semantics { contentDescription = label },
                    ) {
                        Icon(painterResource(action.icon), contentDescription = null)
                    }
                }
            }
        }
    }
}

private class Action(@param:DrawableRes val icon: Int, val label: Int, val onClick: () -> Unit)

/** One call (SPEC §6.6): its direction, its kind with the length, and the day, time and what the history says. */
@Composable
fun CallRow(call: CallEntry, today: LocalDate, day: LocalDate, shapes: ListItemShapes) {
    SegmentedListItem(
        shapes = shapes,
        colors = settingsRowColors(),
        leadingContent = { KindIcon(call.kind, tint = MaterialTheme.colorScheme.onSurface) },
        supportingContent = { Text(callFacts(call, today, day)) },
    ) {
        Text(callHeadline(call))
    }
}
