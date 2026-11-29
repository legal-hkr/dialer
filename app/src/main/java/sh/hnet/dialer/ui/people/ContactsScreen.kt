@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.people

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.model.ContactRow
import sh.hnet.dialer.model.ListEntry
import sh.hnet.dialer.ui.HomeSearchBar
import sh.hnet.dialer.ui.calls.LocalCalls
import sh.hnet.dialer.ui.calls.showMessage
import sh.hnet.dialer.ui.components.Avatar
import sh.hnet.dialer.ui.components.EmptyState
import sh.hnet.dialer.ui.components.FastScroller
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.settingsRowColors

/**
 * The Contacts destination (SPEC §7.1, board 03): Contacts' list of the contacts with a number – one
 * segmented group per letter, its fast scroller – with a call button on each row; a tap opens the
 * person page. Under the search bar; the no-access card or the empty state in place of the list.
 */
@Composable
fun ContactsScreen(onSearch: () -> Unit, onOpenSettings: () -> Unit, onOpenPerson: (ContactRow) -> Unit, snackbars: SnackbarHostState, messageScope: CoroutineScope) {
    val context = LocalContext.current
    val state by (context.applicationContext as DialerApplication).contactBook.state.collectAsStateWithLifecycle()
    val noContactsApp = stringResource(R.string.msg_no_contacts_app)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxSize().widthIn(max = 600.dp)) {
            HomeSearchBar(onSearch, onOpenSettings)
            when (val current = state) {
                BookState.Loading -> Loading()
                BookState.NoAccess -> ContactsAccessCard(Modifier.padding(horizontal = 16.dp))
                is BookState.Ready -> if (current.entries.isEmpty()) {
                    EmptyState(R.drawable.ic_contacts, stringResource(R.string.msg_empty_contacts)) {
                        FilledTonalButton(onClick = { if (!ContactIntents.newContact(context)) messageScope.showMessage(snackbars, noContactsApp) }) {
                            Icon(painterResource(R.drawable.ic_person_add), contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.button_new_contact))
                        }
                    }
                } else {
                    ContactList(current, onOpenPerson)
                }
            }
        }
    }
}

/** The loading indicator, only once loading takes a moment (as Contacts). */
@Composable
internal fun Loading() {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(300)
        shown = true
    }
    if (shown) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
}

/**
 * The list as Contacts' (its ContactsScreen.ContactList): letter headers and rows in one lazy column
 * keyed by the contacts' ids, each letter's rows one segmented group, the fast scroller on the end edge.
 */
@Composable
private fun ContactList(state: BookState.Ready, onOpenPerson: (ContactRow) -> Unit) {
    val calls = LocalCalls.current
    val listState = rememberLazyListState()
    // The letter of every item, for the fast scroller's bubble
    val sections = remember(state) {
        val sections = ArrayList<String>(state.entries.size)
        var letter = ""
        for (entry in state.entries) {
            if (entry is ListEntry.Header) letter = entry.letter
            sections += letter
        }
        sections
    }
    // A row's place in its letter's group and the group's size
    val places = remember(state) {
        val result = HashMap<Any, Pair<Int, Int>>()
        var group = ArrayList<Any>()
        fun close() {
            group.forEachIndexed { i, key -> result[key] = i to group.size }
            group = ArrayList()
        }
        for (entry in state.entries) if (entry is ListEntry.Header) close() else group += entry.key
        close()
        result
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(state.entries, key = { it.key }, contentType = { it::class }) { entry ->
                when (entry) {
                    is ListEntry.Header -> Text(
                        entry.letter,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 32.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
                    )
                    is ListEntry.Contact -> {
                        val row = entry.contact
                        val contact = state.contact(row.id)
                        val (place, size) = places[entry.key] ?: (0 to 1)
                        SegmentedListItem(
                            onClick = { onOpenPerson(row) },
                            shapes = groupShapes(place, size),
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = if (place < size - 1) 2.dp else 0.dp),
                            colors = settingsRowColors(),
                            leadingContent = { Avatar(row.name, row.lookupKey, row.photo, 40.dp, initials = row.initials, large = row.largePhoto) },
                            trailingContent = contact?.let { { ContactCallButton(it) { phone -> calls.call(phone.number, lookupKey = it.row.lookupKey) } } },
                        ) {
                            Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        FastScroller(listState, sections, Modifier.align(Alignment.TopEnd))
    }
}
