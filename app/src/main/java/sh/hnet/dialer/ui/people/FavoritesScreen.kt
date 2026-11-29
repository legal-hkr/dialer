package sh.hnet.dialer.ui.people

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.calls.Callers
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.data.HistoryState
import sh.hnet.dialer.model.BookContact
import sh.hnet.dialer.model.CallStats
import sh.hnet.dialer.model.ContactRow
import sh.hnet.dialer.model.Frequent
import sh.hnet.dialer.model.NumberOwner
import sh.hnet.dialer.model.PhoneBook
import sh.hnet.dialer.model.PhoneNumbers
import sh.hnet.dialer.model.Presentation
import sh.hnet.dialer.ui.HomeSearchBar
import sh.hnet.dialer.ui.calls.LocalCalls
import sh.hnet.dialer.ui.calls.showMessage
import sh.hnet.dialer.ui.components.Avatar
import sh.hnet.dialer.ui.components.EmptyState
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.settingsRowColors
import sh.hnet.dialer.ui.incall.CallerAvatar
import sh.hnet.dialer.ui.welcome.RoleCard
import sh.hnet.dialer.ui.welcome.rememberAccess

/**
 * The Favorites destination (SPEC §8, board 03): the contacts starred in Contacts, in Contacts' order,
 * as an adaptive grid of 96 dp avatars. A tap calls the default number (or the only one; else the
 * menu of numbers), a long press opens the menu with Open contact. Under them Frequently called, read
 * from the call history (§8.2). Without the role, its card first (board 04).
 */
@Composable
fun FavoritesScreen(
    onSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPerson: (ContactRow) -> Unit,
    onOpenDetails: (String) -> Unit,
    snackbars: SnackbarHostState,
    messageScope: CoroutineScope,
) {
    val context = LocalContext.current
    val app = context.applicationContext as DialerApplication
    val state by app.contactBook.state.collectAsStateWithLifecycle()
    val history by app.history.state.collectAsStateWithLifecycle()
    val access = rememberAccess()
    LaunchedEffect(access.state.role) { app.history.refreshAccess() }
    val region = remember { app.contactSource.region() }
    val locale = LocalConfiguration.current.locales[0]
    val resources = LocalResources.current
    // Worked out off the main thread once per read of the contacts or the history; starts from the last result (no flash of the empty state on each visit), null until the first one
    val computed by produceState(FrequentCache.last, state, history, resources) {
        // The history not read yet: nothing to say until it is
        if (history == HistoryState.Loading) return@produceState
        value = withContext(Dispatchers.Default) {
            val calls = (history as? HistoryState.Ready)?.calls ?: return@withContext emptyList()
            val index = (state as? BookState.Ready)?.let { PhoneBook.ownerIndex(it.contacts) } ?: PhoneBook.NumberIndex()
            CallStats.frequent(calls, System.currentTimeMillis()) { number -> index[number]?.first?.row?.let { NumberOwner(it.id, it.starred) } }
                .map { item ->
                    val caller = Callers.of(context, item.number, Presentation.ALLOWED, region) { index[it] }
                    val kind = caller.phone?.let { typeLabel(resources, it.type, it.label) }?.ifEmpty { null }
                        ?: caller.detail
                        ?: if (caller.contact == null) PhoneNumbers.countryName(item.number, region, locale) else null
                    FrequentRow(item, caller, kind)
                }
        }.also { FrequentCache.last = it }
    }
    val frequent = computed.orEmpty()
    val noContactsApp = stringResource(R.string.msg_contacts_app_missing)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxSize().widthIn(max = 600.dp)) {
            HomeSearchBar(onSearch, onOpenSettings)
            RoleCard(access, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            when (val current = state) {
                BookState.Loading -> Loading()
                BookState.NoAccess -> ContactsAccessCard(Modifier.padding(horizontal = 16.dp))
                // Frequently called not worked out yet: nothing rather than an empty state that may be wrong
                is BookState.Ready -> if (current.favorites.isEmpty() && computed == null) {
                    Loading()
                } else if (current.favorites.isEmpty() && frequent.isEmpty()) {
                    EmptyState(R.drawable.ic_star, stringResource(R.string.msg_empty_favorites)) {
                        FilledTonalButton(onClick = { if (!ContactIntents.openContactsApp(context)) messageScope.showMessage(snackbars, noContactsApp) }) {
                            Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.button_open_contacts))
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(104.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // No favorites but people called often: one line instead of the empty state (SPEC §8.3)
                        if (current.favorites.isEmpty()) {
                            item(key = "hint", span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    stringResource(R.string.msg_empty_favorites_short),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                )
                            }
                        }
                        items(current.favorites, key = { it.row.id }) { contact -> FavoriteTile(contact, onOpenPerson) }
                        if (frequent.isNotEmpty()) {
                            item(key = "often", span = { GridItemSpan(maxLineSpan) }) {
                                Column(Modifier.padding(horizontal = 8.dp)) {
                                    Text(
                                        stringResource(R.string.title_often_called),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp).semantics { heading() },
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        frequent.forEachIndexed { index, row -> FrequentRowItem(row, index, frequent.size, onOpenPerson, onOpenDetails) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A row of Frequently called: what it is and who, worked out off the main thread. */
private class FrequentRow(val item: Frequent, val caller: Caller, val kind: String?)

/** Frequently called as worked out last, kept while the app runs (as Recents' names). */
private object FrequentCache {
    @Volatile
    var last: List<FrequentRow>? = null
}

/**
 * One row of Frequently called (SPEC §8.2): as Recents' rows without the direction – the avatar,
 * the name or number, the type or place – and Call at the end. A tap opens the contact's page, or an
 * unknown number's calls.
 */
@Composable
private fun FrequentRowItem(row: FrequentRow, index: Int, count: Int, onOpenPerson: (ContactRow) -> Unit, onOpenDetails: (String) -> Unit) {
    val calls = LocalCalls.current
    val contact = row.caller.contact
    SegmentedListItem(
        onClick = { if (contact != null) onOpenPerson(contact.row) else onOpenDetails(row.item.numberKey) },
        shapes = groupShapes(index, count),
        colors = settingsRowColors(),
        leadingContent = { CallerAvatar(Presentation.ALLOWED, row.caller, 40.dp) },
        supportingContent = row.kind?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        trailingContent = {
            FilledTonalIconButton(onClick = { calls.call(row.item.number) }) {
                Icon(painterResource(R.drawable.ic_call), contentDescription = stringResource(R.string.content_description_call))
            }
        },
    ) {
        Text(row.caller.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** One favorite (SPEC §8.1): the avatar, the name under it on one line; the menu of numbers anchored to the avatar. */
@Composable
private fun FavoriteTile(contact: BookContact, onOpenPerson: (ContactRow) -> Unit) {
    val calls = LocalCalls.current
    val row = contact.row
    // Null: closed; false: the numbers to call (a tap without a default); true: with Open contact (a long press)
    var menu by remember { mutableStateOf<Boolean?>(null) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(onLongClick = { menu = true }) {
                contact.callTarget?.let { calls.call(it.number, lookupKey = row.lookupKey) } ?: run { menu = false }
            }
            .padding(vertical = 4.dp)
            .semantics(mergeDescendants = true) { contentDescription = row.name },
    ) {
        Box {
            Avatar(row.name, row.lookupKey, row.photo, 96.dp, initials = row.initials, large = row.largePhoto)
            NumbersMenu(
                expanded = menu != null,
                phones = contact.phones,
                onDismiss = { menu = null },
                onCall = { calls.call(it.number, lookupKey = row.lookupKey) },
                onOpenPerson = if (menu == true) ({ onOpenPerson(row) }) else null,
            )
        }
        Text(
            row.name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp, end = 4.dp).clearAndSetSemantics {},
        )
    }
}
