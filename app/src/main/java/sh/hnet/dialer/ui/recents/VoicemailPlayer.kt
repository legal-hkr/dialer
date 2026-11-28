@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.recents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.model.CallEntry
import sh.hnet.dialer.model.Presentation
import sh.hnet.dialer.ui.calls.LocalCalls

/**
 * A voicemail's player, under its row (SPEC §17.3, board 09): Play/Pause, the wavy progress (flat while
 * paused) and "0:12 / 0:41"; the transcription in quotes when the carrier gave one; where it plays
 * (Phone, the earpiece – the default, as the board and AOSP –, or Speaker), Delete in the error color
 * and Call back. The app's one [sh.hnet.dialer.phone.VoicemailPlayback] plays it; while it plays on
 * the earpiece the volume keys set the call volume.
 */
@Composable
internal fun VoicemailPlayer(entry: CallEntry, onDelete: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as DialerApplication
    val calls = LocalCalls.current
    val state by app.voicemailPlayback.state.collectAsStateWithLifecycle()
    val mine = state?.takeIf { it.id == entry.id }
    val playing = mine?.playing == true
    val preferred by app.voicemailPlayback.speaker.collectAsStateWithLifecycle()
    val speaker = mine?.speaker ?: preferred
    val length = mine?.length ?: (entry.duration * 1000).toInt()
    val position = mine?.position ?: 0
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilledIconButton(onClick = { app.voicemailPlayback.toggle(entry) }, modifier = Modifier.size(40.dp)) {
                if (mine?.loading == true) {
                    LoadingIndicator(color = LocalContentColor.current, modifier = Modifier.size(24.dp))
                } else {
                    Icon(
                        painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow),
                        contentDescription = stringResource(if (playing) R.string.content_description_pause else R.string.content_description_play),
                    )
                }
            }
            LinearWavyProgressIndicator(
                progress = { if (length > 0) (position.toFloat() / length).coerceIn(0f, 1f) else 0f },
                // Flat while paused (SPEC §17.3)
                amplitude = { if (playing) 1f else 0f },
                modifier = Modifier.weight(1f),
            )
            Text(
                stringResource(R.string.label_playback_time, clockText(position), clockText(length)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        entry.transcription?.let {
            Text(stringResource(R.string.label_transcription, it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Where it plays: connected toggle buttons, as Appearance's choices
            Row(Modifier.weight(1f, fill = false).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                listOf(false to R.string.label_play_on_phone, true to R.string.label_play_on_speaker).forEachIndexed { index, (onSpeaker, label) ->
                    ToggleButton(
                        checked = speaker == onSpeaker,
                        onCheckedChange = { if (speaker != onSpeaker) app.voicemailPlayback.route(onSpeaker) },
                        shapes = if (index == 0) ButtonGroupDefaults.connectedLeadingButtonShapes() else ButtonGroupDefaults.connectedTrailingButtonShapes(),
                        colors = ToggleButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
                    ) {
                        Text(stringResource(label), maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onDelete) {
                Icon(painterResource(R.drawable.ic_delete), contentDescription = stringResource(R.string.button_delete), tint = MaterialTheme.colorScheme.error)
            }
            if (entry.presentation == Presentation.ALLOWED && entry.number.isNotBlank()) {
                Spacer(Modifier.width(4.dp))
                FilledTonalIconButton(onClick = { calls.call(entry.number) }) {
                    Icon(painterResource(R.drawable.ic_call), contentDescription = stringResource(R.string.button_call_back))
                }
            }
        }
    }
}

/** "0:12": minutes and seconds of [millis]. */
private fun clockText(millis: Int): String {
    val seconds = (millis / 1000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

