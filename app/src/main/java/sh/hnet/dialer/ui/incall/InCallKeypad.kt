@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.incall

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.CallStore
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.model.AudioState
import sh.hnet.dialer.model.InCallLayout
import sh.hnet.dialer.ui.keypad.DialPad

/**
 * The in-call keypad (SPEC §13.5, board 07): the caller in a compact row, the tones sent in this call,
 * and the control panel turned keypad – the keys (each a DTMF tone while held; the system plays its
 * own local tone by its settings), End where it was, Hide and Speaker beside it. [sent] are the tones
 * of the whole call (kept while the keypad is hidden); [morph] carries the parts shared with the call
 * screen; [banner] a card about the call under its row.
 */
@Composable
fun InCallKeypad(layout: InCallLayout, caller: Caller, audio: AudioState, sent: String, onSent: (Char) -> Unit, onHide: () -> Unit, store: CallStore, morph: Morph?, banner: @Composable ColumnScope.() -> Unit = {}) {
    val call = layout.call
    // The call a tone was started on and not yet stopped: stopped on that very call on release, whatever the screen shows meanwhile
    // (a call ringing in while a key is held), and when the keypad goes away under a held key
    var toneCall by remember { mutableStateOf<Long?>(null) }
    DisposableEffect(Unit) { onDispose { toneCall?.let(store::dtmfUp) } }
    val scroll = rememberScrollState()
    // Long strings scroll to their last tone
    LaunchedEffect(sent) { scroll.animateScrollTo(scroll.maxValue) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.morph(morph, MORPH_AVATAR, scale = true)) { CallerAvatar(call, caller, 40.dp) }
            Column(Modifier.weight(1f)) {
                Text(caller.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.morph(morph, MORPH_NAME, scale = true))
                StateText(layout.state, MaterialTheme.typography.bodyMedium, Modifier.morph(morph, MORPH_STATE, scale = true), MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Marks(call)
        }
        // A card over the call (the other side's ask for RTT): the keypad stays under the fingers
        banner()
        Spacer(Modifier.weight(1f))
        Text(
            sent.toCharArray().joinToString(" "),
            style = MaterialTheme.typography.headlineLarge.copy(letterSpacing = 2.sp),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 24.dp),
        )
        Text(
            stringResource(R.string.label_tones_sent),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 16.dp),
        )
        // The control panel, in the same place and shape; End ends where it stood (the same padding under it)
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = PanelShape,
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp).morph(morph, MORPH_PANEL, clip = PanelShape),
        ) {
            Column(Modifier.padding(top = 20.dp, bottom = 18.dp)) {
                DialPad(
                    onPress = { key ->
                        if (call.takesTones) {
                            store.dtmfDown(call.id, key)
                            toneCall = call.id
                        }
                    },
                    onRelease = {
                        toneCall?.let(store::dtmfUp)
                        toneCall = null
                    },
                    onKey = { key -> if (call.takesTones) onSent(key) },
                    onLongKey = null,
                    voicemailMark = false,
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val hide = stringResource(R.string.content_description_hide_keypad)
                    SquareTile(checked = false, icon = R.drawable.ic_keyboard_hide, label = hide, modifier = Modifier.grow(morph), onClick = onHide)
                    EndButton(enabled = layout.endEnabled, width = 136.dp, Modifier.morph(morph, MORPH_END, inside = true)) { store.end(call.id) }
                    SquareTile(
                        checked = audio.speaker,
                        icon = R.drawable.ic_volume_up,
                        label = stringResource(R.string.button_speaker),
                        enabled = audio.routes.size > 1,
                        modifier = Modifier.grow(morph),
                    ) { store.toggleSpeaker() }
                }
            }
        }
    }
}

/** A 72 × 72 dp tile of the keypad's bottom row (SPEC §13.5): square at rest, a circle when on; it never shrinks. */
@Composable
private fun SquareTile(checked: Boolean, icon: Int, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    ToggleButton(
        checked = checked,
        onCheckedChange = { onClick() },
        enabled = enabled,
        shapes = ToggleButtonShapes(shape = RoundedCornerShape(24.dp), pressedShape = RoundedCornerShape(16.dp), checkedShape = CircleShape),
        colors = ToggleButtonDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
            checkedContainerColor = MaterialTheme.colorScheme.primary,
            checkedContentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        modifier = modifier.size(72.dp).semantics { contentDescription = label },
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
    }
}
