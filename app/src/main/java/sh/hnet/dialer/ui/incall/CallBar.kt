package sh.hnet.dialer.ui.incall

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.calls.Callers
import sh.hnet.dialer.model.CallPhase
import sh.hnet.dialer.model.InCallScreen

/**
 * The call bar (SPEC §3.4, board 10): while a call exists, over the navigation bar on every
 * destination – the caller, "In call, 02:14" or "On hold", and End. A tap goes back to the in-call
 * screen. Nothing without a call, nor for a call only ringing: its notification pops up over the app and
 * says more, and one a rule silenced is meant to stay out of sight (its icon in the status bar is enough). An emergency call no screen shows (LOGIKA D7) has it too, as the way
 * back to its board, with End off: nothing in the app can end it.
 */
@Composable
fun CallBar(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as DialerApplication
    val snapshot by app.calls.state.collectAsStateWithLifecycle()
    val book by app.contactBook.state.collectAsStateWithLifecycle()
    val orphan by app.noScreen.orphan.collectAsStateWithLifecycle()
    // The screen's calls, not a conference's participants
    val live = snapshot.live.filter { !it.participant }
    // The call going on: a ringing call has its notification, and beside a call it must not take End over (SPEC §14.1)
    val call = InCallScreen.primary(live.filter { it.phase != CallPhase.RINGING })
        ?: orphan?.let { InCallScreen.noScreen(it.since, it.number).call } ?: return
    val board = call.id == InCallScreen.NO_SCREEN_ID
    val region = remember { app.contactSource.region() }
    val conference = conferenceName(snapshot.live.count { it.parentId == call.id })
    val caller = if (call.conference) Caller(conference, null, null, null) else remember(call.number, call.presentation, book) { Callers.of(context, call, book, region) }
    val name = if (live.size > 1) stringResource(R.string.label_call_bar_more, caller.name, live.size - 1) else caller.name
    val state = when (call.phase) {
        CallPhase.HOLDING -> stringResource(R.string.label_call_bar_on_hold)
        CallPhase.ACTIVE -> stringResource(R.string.label_call_bar, InCallScreen.time(runningSeconds(call.connectedAt)))
        CallPhase.DISCONNECTING -> stringResource(R.string.label_state_ending)
        else -> stringResource(R.string.label_state_dialing)
    }
    val back = stringResource(R.string.content_description_return_to_call)
    Surface(
        onClick = { context.startActivity(Intent(context, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(24.dp),
        shadowElevation = 6.dp,
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp).height(64.dp).semantics { contentDescription = back },
    ) {
        Row(Modifier.padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CallerAvatar(call, caller, 40.dp)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(state, style = MaterialTheme.typography.bodyMedium.tabular(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FilledIconButton(
                onClick = { app.calls.end(call.id) },
                enabled = !board,
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                modifier = Modifier.size(48.dp),
            ) {
                Icon(painterResource(R.drawable.ic_call_end_filled), contentDescription = stringResource(R.string.content_description_end_call))
            }
        }
    }
}
