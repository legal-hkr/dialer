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
import sh.hnet.dialer.model.ContactRow
import sh.hnet.dialer.model.PhoneEntry
import sh.hnet.dialer.model.T9Match
import sh.hnet.dialer.ui.components.Avatar
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.settingsRowColors
import sh.hnet.dialer.ui.people.highlighted
import sh.hnet.dialer.ui.people.phoneLine

/**
 * T9's matches over the number (SPEC §5.4, board 01): "Results" with "All (n)", then up to three
 * segmented rows growing from the bottom, the best match nearest the number. A row's name and number
 * show the match in `primary`; the handset at its end says what a tap does: it calls the number shown.
 * A long press opens the person page.
 */
@Composable
fun T9Results(matches: KeypadMatches, onAll: () -> Unit, onCall: (PhoneEntry) -> Unit, onOpenPerson: (ContactRow) -> Unit) {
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
        val rows = matches.shown.asReversed()
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
            rows.forEachIndexed { index, match -> MatchRow(match, index, rows.size, onCall, onOpenPerson) }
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
