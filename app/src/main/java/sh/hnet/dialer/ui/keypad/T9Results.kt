@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.keypad

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.model.ContactRow
import sh.hnet.dialer.model.HistoryMatch
import sh.hnet.dialer.model.PhoneEntry
import sh.hnet.dialer.model.T9Match
import sh.hnet.dialer.ui.components.Avatar
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.settingsRowColors
import sh.hnet.dialer.ui.incall.CallerAvatar
import sh.hnet.dialer.ui.people.highlighted
import sh.hnet.dialer.ui.people.phoneLine

/**
 * T9's matches over the number (SPEC §5.4, board 01): "Results" with "All (n)", then up to three
 * segmented rows growing from the bottom, the best match nearest the number. A row's name and number
 * show the match in `primary`; the handset at its end says what a tap does: it calls the number shown.
 * A long press opens the person page. The history's numbers no contact has come after the contacts
 * (farther from the number): a tap calls, a long press opens their calls.
 */
@Composable
fun T9Results(matches: KeypadMatches, onAll: () -> Unit, onCall: (String, String?) -> Unit, onOpenPerson: (ContactRow) -> Unit, onOpenDetails: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.label_results),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            TextButton(onClick = onAll) { Text(stringResource(R.string.button_all_results, matches.total)) }
        }
        // Best nearest the number: the history's numbers on top, then the contacts, the best last
        val count = matches.shown.size + matches.shownHistory.size
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
            matches.shownHistory.asReversed().forEachIndexed { index, match -> HistoryRow(match, index, count, { onCall(it, null) }, onOpenDetails) }
            matches.shown.asReversed().forEachIndexed { index, match -> MatchRow(match, matches.shownHistory.size + index, count, { onCall(it.number, match.contact.row.lookupKey) }, onOpenPerson) }
        }
    }
}

@Composable
private fun MatchRow(match: T9Match, index: Int, count: Int, onCall: (PhoneEntry) -> Unit, onOpenPerson: (ContactRow) -> Unit) {
    val row = match.contact.row
    SegmentedListItem(
        onClick = { onCall(match.phone) },
        onLongClick = { onOpenPerson(row) },
        shapes = groupShapes(index, count),
        colors = settingsRowColors(),
        leadingContent = { Avatar(row.name, row.lookupKey, row.photo, 40.dp, initials = row.initials, large = row.largePhoto) },
        supportingContent = { Text(phoneLine(match.phone, match.numberRange), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingContent = { Icon(painterResource(R.drawable.ic_call), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
    ) {
        Text(highlighted(row.name, match.nameRange), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A number of the history no contact has: the neutral avatar, the number with the match, its place or country. */
@Composable
private fun HistoryRow(match: HistoryMatch, index: Int, count: Int, onCall: (String) -> Unit, onOpenDetails: (String) -> Unit) {
    val number = match.entry.dialed
    val place = match.entry.place
    SegmentedListItem(
        onClick = { onCall(number) },
        onLongClick = { onOpenDetails(match.entry.numberKey) },
        shapes = groupShapes(index, count),
        colors = settingsRowColors(),
        leadingContent = { CallerAvatar(match.entry.presentation, Caller(number, null, null, null), 40.dp) },
        supportingContent = place?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        trailingContent = { Icon(painterResource(R.drawable.ic_call), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
    ) {
        Text(highlighted(match.entry.display, match.range), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
