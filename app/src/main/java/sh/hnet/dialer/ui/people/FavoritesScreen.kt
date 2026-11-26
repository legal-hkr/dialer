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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.model.BookContact
import sh.hnet.dialer.model.ContactRow
import sh.hnet.dialer.ui.HomeSearchBar
import sh.hnet.dialer.ui.calls.LocalCalls
import sh.hnet.dialer.ui.calls.showMessage
import sh.hnet.dialer.ui.components.Avatar
import sh.hnet.dialer.ui.components.EmptyState

/**
 * The Favorites destination (SPEC §8, board 03): the contacts starred in Contacts, in Contacts' order,
 * as an adaptive grid of 96 dp avatars. A tap calls the default number (or the only one; else the
 * menu of numbers), a long press opens the menu with Open contact. Frequently called comes with stage 3
 * (it is read from the call log).
 */
@Composable
fun FavoritesScreen(onSearch: () -> Unit, onOpenSettings: () -> Unit, onOpenPerson: (ContactRow) -> Unit, snackbars: SnackbarHostState, messageScope: CoroutineScope) {
    val context = LocalContext.current
    val state by (context.applicationContext as DialerApplication).contactBook.state.collectAsStateWithLifecycle()
    val noContactsApp = stringResource(R.string.msg_contacts_app_missing)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxSize().widthIn(max = 600.dp)) {
            HomeSearchBar(onSearch, onOpenSettings)
            when (val current = state) {
                BookState.Loading -> Loading()
                BookState.NoAccess -> ContactsAccessCard(Modifier.padding(horizontal = 16.dp))
                is BookState.Ready -> if (current.favorites.isEmpty()) {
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
                        items(current.favorites, key = { it.row.id }) { contact -> FavoriteTile(contact, onOpenPerson) }
                    }
                }
            }
        }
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
                contact.callTarget?.let { calls.call(it.number) } ?: run { menu = false }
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
                onCall = { calls.call(it.number) },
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
