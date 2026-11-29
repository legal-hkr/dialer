@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.incall

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.model.CallModel
import sh.hnet.dialer.model.InCallLayout
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.settingsRowColors

/**
 * The held call over the one going on (SPEC §14.2, board 08): a segmented row – its avatar, name,
 * "On hold" with the pause icon – and Swap at the end; a tap on the row swaps too.
 */
@Composable
internal fun HeldRow(held: CallModel, caller: Caller, enabled: Boolean, onSwap: () -> Unit) {
    val swap = stringResource(R.string.content_description_swap_calls)
    Surface(
        onClick = onSwap,
        enabled = enabled,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, start = 16.dp, end = 16.dp),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CallerAvatar(held, caller, 40.dp)
            Column(Modifier.weight(1f)) {
                Text(caller.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(painterResource(R.drawable.ic_pause), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.label_state_on_hold), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            FilledTonalIconButton(onClick = onSwap, enabled = enabled, modifier = Modifier.size(40.dp).semantics { contentDescription = swap }) {
                Icon(painterResource(R.drawable.ic_swap_calls), contentDescription = null)
            }
        }
    }
}

/**
 * A conference's top (SPEC §14.3, board 08): up to three overlapping 72 dp avatars of its participants
 * (a ring of the surface's color between them), then "+N"; "Conference (3)"; its own time.
 */
@Composable
internal fun ConferenceHero(layout: InCallLayout, callers: List<Pair<CallModel, Caller>>, modifier: Modifier) {
    Column(modifier.fillMaxWidth().padding(top = 32.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // No participant known (yet, or after the end): the group's icon in their place
        if (callers.isEmpty()) {
            Box(Modifier.size(80.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_groups), contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(40.dp))
            }
        } else {
            val shown = callers.take(AVATARS)
            val more = callers.size - shown.size
            val size = 72.dp
            val ring = 4.dp
            // Each overlaps the one before by 16 dp
            Box(Modifier.height(size + ring * 2)) {
                shown.forEachIndexed { index, (call, caller) ->
                    Box(
                        Modifier.offset(x = (size - 16.dp) * index).size(size + ring * 2).background(MaterialTheme.colorScheme.surface, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { CallerAvatar(call, caller, size) }
                }
                if (more > 0) {
                    Box(
                        Modifier.offset(x = (size - 16.dp) * shown.size).size(size + ring * 2).background(MaterialTheme.colorScheme.surface, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(size).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.label_more_avatars, more), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                    }
                }
                // The row's width: the avatars and the "+N" circle, overlapped
                Spacer(Modifier.size(width = (size - 16.dp) * (shown.size + if (more > 0) 1 else 0).coerceAtLeast(1) + 16.dp + ring * 2, height = 1.dp))
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(conferenceName(layout.participants.size), style = MaterialTheme.typography.headlineLargeEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        StateText(layout.state, MaterialTheme.typography.titleLarge)
    }
}

/** At most this many avatars over a conference; the rest as "+N". */
private const val AVATARS = 3

/**
 * The participants (SPEC §14.3): "Participants (3)"; where the network can't add anyone, how to (call
 * and merge) with its limit; where it can, Add participant. Each participant: avatar, name, type;
 * Separate and Hang up where the network allows them. Close at the end.
 *
 * @param limit The network's limit of participants, when it says one
 */
@Composable
internal fun ParticipantsSheet(
    layout: InCallLayout,
    callers: List<Pair<CallModel, Caller>>,
    limit: Int?,
    canAddCall: Boolean,
    onAdd: () -> Unit,
    onSeparate: (Long) -> Unit,
    onHangUp: (Long) -> Unit,
    onClose: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp)) {
            Text(
                stringResource(R.string.title_participants, callers.size),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 8.dp, bottom = 8.dp).semantics { heading() },
            )
            if (layout.call.canAddParticipant) {
                FilledTonalButton(onClick = onAdd, modifier = Modifier.padding(start = 8.dp, bottom = 12.dp)) { Text(stringResource(R.string.button_add_participant)) }
            } else {
                limit?.let {
                    Text(
                        stringResource(R.string.msg_participants_merge_only, it),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp),
                    )
                }
                // The Participants tile took Add call's place: calling the next person starts here
                if (canAddCall) {
                    FilledTonalButton(onClick = onAdd, modifier = Modifier.padding(start = 8.dp, bottom = 12.dp)) { Text(stringResource(R.string.button_add_call)) }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                callers.forEachIndexed { index, (call, caller) -> ParticipantRow(call, caller, groupShapes(index, callers.size), onSeparate, onHangUp) }
            }
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.CenterEnd) {
                TextButton(onClick = onClose) { Text(stringResource(R.string.button_close)) }
            }
        }
    }
}

@Composable
private fun ParticipantRow(call: CallModel, caller: Caller, shapes: ListItemShapes, onSeparate: (Long) -> Unit, onHangUp: (Long) -> Unit) {
    SegmentedListItem(
        shapes = shapes,
        colors = settingsRowColors(),
        leadingContent = { CallerAvatar(call, caller, 40.dp) },
        supportingContent = caller.kind?.let { kind -> { Text(kind.replaceFirstChar { it.titlecase() }, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        trailingContent = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (call.canSeparate) {
                    IconButton(onClick = { onSeparate(call.id) }) {
                        Icon(painterResource(R.drawable.ic_call_split), contentDescription = stringResource(R.string.content_description_separate))
                    }
                }
                if (call.canHangUpParticipant) {
                    IconButton(onClick = { onHangUp(call.id) }) {
                        Icon(painterResource(R.drawable.ic_call_end), contentDescription = stringResource(R.string.content_description_hang_up_participant), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
    ) {
        Text(caller.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The hero's Cookie12 for an avatar of [avatar] (176 dp around 144 dp, as §4.4). */
internal fun cookieFor(avatar: Dp): Dp = avatar * 176f / 144f

/** A conference's name: "Conference (3)" with its participants, plain "Conference" while none is known (no event package yet, or none). */
fun conferenceName(context: Context, size: Int): String =
    if (size > 0) context.getString(R.string.label_conference, size) else context.getString(R.string.label_conference_plain)

@Composable
internal fun conferenceName(size: Int): String =
    if (size > 0) stringResource(R.string.label_conference, size) else stringResource(R.string.label_conference_plain)
