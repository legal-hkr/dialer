@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.people

import android.app.Application
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.model.ContactRow
import sh.hnet.dialer.model.HistoryMatch
import sh.hnet.dialer.model.MatchKind
import sh.hnet.dialer.model.SearchResult
import sh.hnet.dialer.ui.calls.LocalCalls
import sh.hnet.dialer.ui.components.Avatar
import sh.hnet.dialer.ui.components.EmptyState
import sh.hnet.dialer.ui.components.TooltipIconButton
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.settingsRowColors
import sh.hnet.dialer.ui.incall.CallerAvatar

/**
 * Search (SPEC §9, board 03): one search for every destination, a page of its own over them, its
 * field as Contacts' and Music's (the arrow that closes it, Clear once there is text) with the keyboard
 * open. A query that reads as a number puts "Call …" first; the contacts follow in one group, then
 * the history's numbers no contact has (a tap opens their calls). Nothing before typing.
 */
@Composable
fun SearchScreen(initial: String, t9: Boolean, onBack: () -> Unit, onOpenPerson: (ContactRow) -> Unit, onOpenDetails: (String) -> Unit) {
    val application = LocalContext.current.applicationContext as Application
    val model = viewModel { SearchViewModel(application, initial, t9) }
    val state by model.state.collectAsStateWithLifecycle()
    val calls = LocalCalls.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxSize().widthIn(max = 600.dp)) {
            // The input alone, as Contacts': a collapsed SearchBar takes no typing, so the field carries the bar's container itself
            SearchBarDefaults.InputField(
                textFieldState = model.field,
                searchBarState = rememberSearchBarState(),
                onSearch = { keyboard?.hide() },
                placeholder = { Text(stringResource(R.string.hint_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { TooltipIconButton(R.drawable.ic_arrow_back, stringResource(R.string.content_description_back), onBack) },
                trailingIcon = if (model.field.text.isNotEmpty()) {
                    { TooltipIconButton(R.drawable.ic_close, stringResource(R.string.content_description_clear_search), { model.field.clearText() }) }
                } else null,
                colors = SearchBarDefaults.inputFieldColors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)
                    .focusRequester(focus),
            )
            val current = state ?: return@Column
            if (current.query.isEmpty()) return@Column
            if (current.results.isEmpty() && current.history.isEmpty() && current.callNumber == null && !current.noAccess) {
                EmptyState(R.drawable.ic_search_off, stringResource(R.string.msg_no_results, current.query), Modifier.imePadding())
                return@Column
            }
            val listState = rememberLazyListState()
            // Scrolling the results puts the keyboard away
            LaunchedEffect(listState.isScrollInProgress) { if (listState.isScrollInProgress) keyboard?.hide() }
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().imePadding(), contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
                current.callNumber?.let { number ->
                    item(key = "call") { CallNumberRow(current.query) { calls.call(number) } }
                }
                if (current.noAccess) {
                    item(key = "access") { ContactsAccessCard(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) }
                } else if (current.results.isNotEmpty()) {
                    item(key = "header") {
                        Text(
                            stringResource(R.string.title_search_contacts),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 32.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
                        )
                    }
                    itemsIndexed(current.results, key = { _, it -> it.contact.row.id }) { place, result ->
                        ResultRow(result, place, current.results.size, onOpen = {
                            keyboard?.hide()
                            onOpenPerson(result.contact.row)
                        }) { calls.call(it, lookupKey = result.contact.row.lookupKey) }
                    }
                }
                if (current.history.isNotEmpty()) {
                    item(key = "history") {
                        Text(
                            stringResource(R.string.title_search_history),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 32.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
                        )
                    }
                    itemsIndexed(current.history, key = { _, it -> "h:${it.entry.numberKey}" }) { place, match ->
                        HistoryResultRow(match, place, current.history.size, onOpen = {
                            keyboard?.hide()
                            onOpenDetails(match.entry.numberKey)
                        }) { calls.call(match.entry.dialed) }
                    }
                }
                if (current.results.isEmpty() && current.history.isEmpty() && !current.noAccess) {
                    item(key = "none") {
                        Text(
                            stringResource(R.string.msg_no_results, current.query),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 16.dp),
                        )
                    }
                }
            }
        }
    }
}

/** "Call 512 34" (SPEC §9): a 40 dp primary circle with the handset, the query as typed. */
@Composable
private fun CallNumberRow(query: String, onCall: () -> Unit) {
    SegmentedListItem(
        onClick = onCall,
        shapes = groupShapes(0, 1),
        colors = settingsRowColors(),
        modifier = Modifier.padding(horizontal = 16.dp),
        leadingContent = {
            Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_call), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(20.dp))
            }
        },
    ) {
        Text(stringResource(R.string.button_call_number, query), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A found contact (SPEC §9): the name, highlighted when the match is in it; otherwise the matched
 * value on the second line, as Contacts' ("Mobile: 512 341 220", "Nickname: Janek"). The call button
 * calls the matched number, or the contact's as on the list.
 */
@Composable
private fun ResultRow(result: SearchResult, place: Int, size: Int, onOpen: () -> Unit, onCall: (String) -> Unit) {
    val contact = result.contact
    val row = contact.row
    val field = result.field
    val phone = if (field?.kind == MatchKind.PHONE) contact.phones.firstOrNull { it.display == field.value } else null
    SegmentedListItem(
        onClick = onOpen,
        shapes = groupShapes(place, size),
        colors = settingsRowColors(),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = if (place < size - 1) 2.dp else 0.dp),
        leadingContent = { Avatar(row.name, row.lookupKey, row.photo, 40.dp, initials = row.initials, large = row.largePhoto) },
        supportingContent = field?.let {
            {
                val line = if (phone != null) phoneLine(phone, result.range) else matchLine(templateOf(it.kind), result.text, result.range)
                Text(line, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        trailingContent = {
            if (phone != null) {
                val label = stringResource(R.string.content_description_call)
                FilledTonalIconButton(onClick = { onCall(phone.number) }) { Icon(painterResource(R.drawable.ic_call), contentDescription = label) }
            } else {
                ContactCallButton(contact) { onCall(it.number) }
            }
        },
    ) {
        Text(if (field == null) highlighted(row.name, result.range) else AnnotatedString(row.name), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** "Nickname: Janek" with the value highlighted (Contacts' templates). */
@Composable
private fun matchLine(@StringRes template: Int, value: String, range: IntRange?): AnnotatedString {
    val marker = "\u0000"
    val text = stringResource(template, marker)
    return buildAnnotatedString {
        append(text.substringBefore(marker))
        append(highlighted(value, range))
        append(text.substringAfter(marker, ""))
    }
}

@StringRes
private fun templateOf(kind: MatchKind): Int = when (kind) {
    MatchKind.PHONETIC -> R.string.label_match_phonetic
    MatchKind.COMPANY -> R.string.label_match_company
    // Names have no second line, numbers their own; the nickname's template stands for the rest
    MatchKind.NICKNAME, MatchKind.NAME, MatchKind.PHONE -> R.string.label_match_nickname
}

/** A number of the history no contact has (SPEC §9): the neutral avatar, the number with the match, its place or country; Call at the end. */
@Composable
private fun HistoryResultRow(match: HistoryMatch, place: Int, size: Int, onOpen: () -> Unit, onCall: () -> Unit) {
    val number = match.entry.number
    val where = match.entry.place
    SegmentedListItem(
        onClick = onOpen,
        shapes = groupShapes(place, size),
        colors = settingsRowColors(),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = if (place < size - 1) 2.dp else 0.dp),
        leadingContent = { CallerAvatar(match.entry.presentation, Caller(number, null, null, null), 40.dp) },
        supportingContent = where?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        trailingContent = {
            FilledTonalIconButton(onClick = onCall) { Icon(painterResource(R.drawable.ic_call), contentDescription = stringResource(R.string.content_description_call)) }
        },
    ) {
        Text(highlighted(match.entry.display, match.range), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
