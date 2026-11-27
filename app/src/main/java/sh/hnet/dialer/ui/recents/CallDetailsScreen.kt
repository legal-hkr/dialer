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
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.Callers
import sh.hnet.dialer.data.HistoryState
import sh.hnet.dialer.model.CallEntry
import sh.hnet.dialer.model.ContactRow
import sh.hnet.dialer.model.Presentation
import sh.hnet.dialer.model.Recents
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
 * and Delete from history (Block comes with 4b). Closes itself once the number has no calls left.
 *
 * @param key The number's key ([CallEntry.numberKey])
 * @param onDeleted Delete from history: the page closes and Recents offers Undo
 */
@Composable
fun CallDetailsScreen(
    key: String,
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
    val calls = remember(ready, key) { ready?.let { Recents.callsOf(key, it.calls) }.orEmpty() }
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
        val caller = remember(first.number, first.presentation, book) { Callers.of(context, first.number, first.presentation, book, region) }
        val number = first.number.takeIf { first.presentation == Presentation.ALLOWED && it.isNotBlank() }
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
                item(key = "hero") { Hero(first, caller, number, onEditBeforeCalling) }
                if (number != null) {
                    item(key = "actions") {
                        Box(Modifier.padding(top = 16.dp)) { Actions(number, caller.contact?.row, onOpenPerson, onEditBeforeCalling, onNoContactsApp) }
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
                item(key = "delete") { Box(Modifier.padding(top = 16.dp)) { DeleteGroup(onDelete = { onDeleted(calls.map { it.id }) }) } }
            }
        }
    }
}

/** Delete from history (SPEC §6.6), alone in its group, in the error color. */
@Composable
private fun DeleteGroup(onDelete: () -> Unit) {
    SettingsGroup {
        row { shapes ->
            SegmentedListItem(
                onClick = onDelete,
                shapes = shapes,
                colors = settingsRowColors(),
                leadingContent = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            ) {
                Text(stringResource(R.string.button_delete_from_history), color = MaterialTheme.colorScheme.error)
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
private fun Hero(first: CallEntry, caller: sh.hnet.dialer.calls.Caller, number: String?, onEditBeforeCalling: (String) -> Unit) {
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
 * The actions (SPEC §6.6): connected buttons 72 dp tall, the icon over its label – Call (filled),
 * Message (with an SMS app), Add or Contact, Copy, Edit number – in exactly this order.
 */
@Composable
private fun Actions(number: String, contact: ContactRow?, onOpenPerson: (ContactRow) -> Unit, onEditBeforeCalling: (String) -> Unit, onNoContactsApp: () -> Unit) {
    val context = LocalContext.current
    val calls = LocalCalls.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val message = remember(number) { ContactIntents.message(context, number) }
    val actions = buildList {
        add(Action(R.drawable.ic_call_filled, R.string.button_call, primary = true) { calls.call(number) })
        message?.let { add(Action(R.drawable.ic_sms, R.string.button_message) { ContactIntents.send(context, it) }) }
        if (contact != null) {
            add(Action(R.drawable.ic_contacts, R.string.label_open_person) { onOpenPerson(contact) })
        } else {
            add(Action(R.drawable.ic_person_add, R.string.label_add_short) { if (!ContactIntents.newContact(context, number)) onNoContactsApp() })
        }
        add(Action(R.drawable.ic_content_copy, R.string.button_copy) {
            // No snackbar: the system shows its own confirmation of a copy
            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, number))) }
        })
        add(Action(R.drawable.ic_dialpad, R.string.label_edit_number) { onEditBeforeCalling(number) })
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        actions.forEachIndexed { i, action -> ActionButton(action, i, actions.size) }
    }
}

private class Action(@param:DrawableRes val icon: Int, val label: Int, val primary: Boolean = false, val onClick: () -> Unit)

/** One connected button: outer corners 20, inner 6 (SPEC §6.6); pressed, the group's own pressed shapes. */
@Composable
private fun RowScope.ActionButton(action: Action, index: Int, count: Int) {
    val outer = 20.dp
    val inner = 6.dp
    val (shape: Shape, pressed: Shape) = when (index) {
        0 -> RoundedCornerShape(outer, inner, inner, outer) to ButtonGroupDefaults.connectedLeadingButtonPressShape
        count - 1 -> RoundedCornerShape(inner, outer, outer, inner) to ButtonGroupDefaults.connectedTrailingButtonPressShape
        else -> RoundedCornerShape(inner) to ButtonGroupDefaults.connectedMiddleButtonPressShape
    }
    val modifier = Modifier.weight(1f).height(72.dp)
    val padding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
    val content: @Composable RowScope.() -> Unit = {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(painterResource(action.icon), contentDescription = null, modifier = Modifier.size(24.dp))
            Text(stringResource(action.label), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (action.primary) {
        Button(onClick = action.onClick, shapes = ButtonDefaults.shapes(shape, pressed), modifier = modifier, contentPadding = padding, content = content)
    } else {
        FilledTonalButton(onClick = action.onClick, shapes = ButtonDefaults.shapes(shape, pressed), modifier = modifier, contentPadding = padding, content = content)
    }
}

/** One call (SPEC §6.6): its direction, its kind with the length, and the day, time and what the history says. */
@Composable
private fun CallRow(call: CallEntry, today: LocalDate, day: LocalDate, shapes: androidx.compose.material3.ListItemShapes) {
    SegmentedListItem(
        shapes = shapes,
        colors = settingsRowColors(),
        leadingContent = { KindIcon(call.kind, tint = MaterialTheme.colorScheme.onSurface) },
        supportingContent = { Text(callFacts(call, today, day)) },
    ) {
        Text(callHeadline(call))
    }
}
