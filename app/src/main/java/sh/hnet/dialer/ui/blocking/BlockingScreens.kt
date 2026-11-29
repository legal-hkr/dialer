@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.blocking

import android.telephony.PhoneNumberUtils
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.calls.Callers
import sh.hnet.dialer.data.BlockedEntry
import sh.hnet.dialer.data.BlockedState
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.data.e164
import sh.hnet.dialer.model.PhoneBook
import sh.hnet.dialer.model.PhoneNumbers
import sh.hnet.dialer.model.Presentation
import sh.hnet.dialer.ui.components.DialogConfirmButton
import sh.hnet.dialer.ui.components.DialogDismissButton
import sh.hnet.dialer.ui.components.LazySettingsPage
import sh.hnet.dialer.ui.components.LocalSnackbarLift
import sh.hnet.dialer.ui.components.ProblemCard
import sh.hnet.dialer.ui.components.SETTINGS_ROW_GAP
import sh.hnet.dialer.ui.components.SettingsGroup
import sh.hnet.dialer.ui.components.SettingsNavigationRow
import sh.hnet.dialer.ui.components.SettingsPage
import sh.hnet.dialer.ui.components.TooltipIconButton
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.settingsRowColors
import sh.hnet.dialer.ui.incall.CallerAvatar
import sh.hnet.dialer.ui.welcome.rememberAccess
import sh.hnet.dialer.ui.welcome.rememberRoleAsk

/**
 * Settings › Blocking (SPEC §18.1, board 10): the row to the system's blocked numbers with their
 * count, then Dialer's own rules ([RulesSection]). Without the role the page is only the card asking for it.
 */
@Composable
fun BlockingScreen(onBack: () -> Unit, onOpenList: () -> Unit, onOpenPrefixes: () -> Unit) {
    val app = LocalContext.current.applicationContext as DialerApplication
    val access = rememberAccess()
    val askRole = rememberRoleAsk(access)
    val list by app.blocked.state.collectAsStateWithLifecycle()
    // The role granted from the card: the list can be read now
    LaunchedEffect(access.state.role) { app.blocked.refresh() }
    SettingsPage(title = stringResource(R.string.title_blocking), onBack = onBack) {
        if (!access.state.role) {
            ProblemCard(R.drawable.ic_phone_disabled, stringResource(R.string.title_not_default), stringResource(R.string.msg_blocking_needs_role), action = stringResource(R.string.button_set_default), onAction = askRole)
        } else {
            EmergencyPauseCard()
            SettingsGroup {
                row { shapes ->
                    SettingsNavigationRow(shapes, R.drawable.ic_block, stringResource(R.string.title_blocked_numbers), (list as? BlockedState.Ready)?.let { stringResource(R.string.label_blocked_count, it.entries.size) }, onClick = onOpenList)
                }
            }
            RulesSection(onOpenPrefixes)
        }
    }
}

/**
 * The system's blocked numbers (SPEC §18.2): a row each – the contact's avatar and name, or the
 * number and its place – with Unblock at the end, at once with Undo; Add number at the bottom end
 * opens the dialog that blocks one. Empty: one sentence.
 */
@Composable
fun BlockedNumbersScreen(onBack: () -> Unit, snackbars: SnackbarHostState, messageScope: CoroutineScope) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val app = context.applicationContext as DialerApplication
    val access = rememberAccess()
    val askRole = rememberRoleAsk(access)
    val list by app.blocked.state.collectAsStateWithLifecycle()
    LaunchedEffect(access.state.role) { app.blocked.refresh() }
    val book by app.contactBook.state.collectAsStateWithLifecycle()
    val region = remember { app.contactSource.region() }
    val locale = LocalConfiguration.current.locales[0]
    // Names, places and avatars worked out off the main thread (the geocoder reads its data from disk)
    val rows by produceState<List<BlockedRowData>?>(null, list, book, locale) {
        val entries = (list as? BlockedState.Ready)?.entries ?: run {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            val owners = (book as? BookState.Ready)?.let { PhoneBook.ownerIndex(it.contacts) }.orEmpty()
            entries.map { entry ->
                val caller = Callers.of(context, entry.number, Presentation.ALLOWED, region) { owners[PhoneBook.numberKey(it)] }
                BlockedRowData(entry, caller, if (caller.contact != null) caller.detail else PhoneNumbers.place(entry.number, region, locale) ?: PhoneNumbers.countryName(entry.number, region, locale))
            }
        }
    }
    var adding by rememberSaveable { mutableStateOf(false) }
    val ready = list is BlockedState.Ready
    Box(Modifier.fillMaxSize()) {
        // Lazy: a list brought over from another app may hold hundreds of numbers
        LazySettingsPage(title = stringResource(R.string.title_blocked_numbers), onBack = onBack, state = rememberLazyListState()) {
            val empty: @Composable () -> Unit = {
                Text(
                    stringResource(R.string.msg_empty_blocked_numbers),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                )
            }
            val shown = rows.orEmpty()
            when {
                // Without the role the card; with it but no list (a user that can't block, the provider failing) nothing to show
                list is BlockedState.NoAccess -> item(key = "access") {
                    if (!access.state.role) {
                        ProblemCard(R.drawable.ic_phone_disabled, stringResource(R.string.title_not_default), stringResource(R.string.msg_blocking_needs_role), action = stringResource(R.string.button_set_default), onAction = askRole)
                    } else {
                        empty()
                    }
                }
                rows == null -> {}
                shown.isEmpty() -> item(key = "empty") { empty() }
                else -> {
                    itemsIndexed(shown, key = { _, row -> row.entry.id }) { i, row ->
                        Box(Modifier.padding(bottom = if (i < shown.lastIndex) SETTINGS_ROW_GAP else 0.dp)) {
                            BlockedRow(row, i, shown.size) { unblockWithUndo(app.blocked, listOf(row.entry), resources, snackbars, messageScope, R.string.msg_number_removed_from_list) }
                        }
                    }
                    // Room for the button over the last row
                    item(key = "fab") { Spacer(Modifier.height(88.dp)) }
                }
            }
        }
        if (ready) {
            // Above a showing snackbar, as the family's FABs
            val lift by animateDpAsState(LocalSnackbarLift.current, MaterialTheme.motionScheme.defaultSpatialSpec())
            FloatingActionButton(onClick = { adding = true }, modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 16.dp, bottom = 16.dp + lift)) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.button_add_number))
            }
        }
    }
    if (adding) AddNumberDialog(region, onDismiss = { adding = false })
}

private class BlockedRowData(val entry: BlockedEntry, val caller: Caller, val second: String?)

@Composable
private fun BlockedRow(row: BlockedRowData, index: Int, count: Int, onUnblock: () -> Unit) {
    SegmentedListItem(
        shapes = groupShapes(index, count),
        colors = settingsRowColors(),
        leadingContent = { CallerAvatar(Presentation.ALLOWED, row.caller, 40.dp) },
        supportingContent = row.second?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        trailingContent = { TooltipIconButton(R.drawable.ic_close, stringResource(R.string.content_description_unblock), onUnblock) },
    ) {
        Text(row.caller.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Block a number (SPEC §18.2): the number in a field with the phone keyboard, what blocking means,
 * Cancel and Block. An empty field or a number already on the list says so in the field.
 */
@Composable
private fun AddNumberDialog(region: String, onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as DialerApplication
    val scope = rememberCoroutineScope()
    var number by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_block_number_dialog)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = number,
                    onValueChange = {
                        number = it
                        error = null
                    },
                    label = { Text(stringResource(R.string.hint_phone_number)) },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(stringResource(it)) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Text(stringResource(R.string.msg_block_number_dialog))
            }
        },
        dismissButton = { DialogDismissButton(onClick = onDismiss) { Text(stringResource(R.string.button_cancel)) } },
        confirmButton = {
            DialogConfirmButton(enabled = !busy, onClick = {
                // Codes (* and #) are no number to block; the rest as the system stores it (digits, a leading +, letters as their keys)
                val raw = number.trim()
                val typed = PhoneNumberUtils.normalizeNumber(raw)
                if (typed.none { it.isDigit() } || raw.any { it == '*' || it == '#' }) {
                    error = R.string.error_enter_number
                    return@DialogConfirmButton
                }
                if (app.blocked.isEmergency(typed)) {
                    error = R.string.error_emergency_number
                    return@DialogConfirmButton
                }
                // A number without a code that belongs to the phone's region rather than the network's goes in with
                // its code: the system completes a stored number with the network's country, and calls from it would ring
                val home = PhoneNumbers.regionOf(typed, region)
                val stored = if (!home.equals(region, ignoreCase = true)) e164(typed, home) ?: typed else typed
                busy = true
                scope.launch {
                    val result = app.blocked.block(listOf(stored))
                    busy = false
                    when {
                        result.added.isNotEmpty() -> onDismiss()
                        result.already > 0 -> error = R.string.error_already_blocked
                        result.emergency > 0 -> error = R.string.error_emergency_number
                        else -> error = R.string.msg_block_failed
                    }
                }
            }) { Text(stringResource(R.string.button_block)) }
        },
    )
}
