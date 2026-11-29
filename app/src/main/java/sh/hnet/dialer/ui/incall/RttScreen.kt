@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.incall

import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.CallStore
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.model.AudioState
import sh.hnet.dialer.model.Emoji
import sh.hnet.dialer.model.GroupPosition
import sh.hnet.dialer.model.InCallLayout
import sh.hnet.dialer.model.RttMessage
import sh.hnet.dialer.model.RttTranscript

/**
 * The RTT view (SPEC §15, board 09; LOGIKA §20.2): the in-call screen turned conversation – the caller
 * in the compact row (as the keypad's, with the RTT mark), the messages, one row of controls (Mute,
 * Speaker, Back to voice where the carrier allows it, End) and the field, with the keyboard open. Our
 * text goes out as it is typed; Enter ends the message. [morph] carries the parts shared with the call;
 * [held] the row of a call held beside it (tapped, the calls swap).
 */
@Composable
internal fun RttScreen(layout: InCallLayout, caller: Caller, transcript: RttTranscript, audio: AudioState, muted: Boolean, store: CallStore, morph: Morph?, held: @Composable () -> Unit = {}) {
    val call = layout.call
    // The field holds our message being typed; it starts from what the conversation kept (RTT back in the same call)
    var field by remember(call.id) { mutableStateOf(TextFieldValue(transcript.draft, TextRange(transcript.draft.length))) }
    val focus = remember { FocusRequester() }
    // The keyboard once the screen has changed shape: opening it midway would move the parts still on their way
    LaunchedEffect(Unit) {
        morph?.let { m -> snapshotFlow { m.visibility.transition.currentState == EnterExitState.Visible }.first { it } }
        focus.requestFocus()
    }
    // Taken over from the ringing face: the caller drawn whole on both, as on the call's face
    val fade = morph?.handing != true
    val list = rememberLazyListState()
    val shown = transcript.messages.filter { it.text.isNotEmpty() }
    // New messages land at the bottom in view, unless the list was scrolled up to read (one read may bring several)
    var counted by remember { mutableIntStateOf(shown.size) }
    LaunchedEffect(shown.lastOrNull()?.order) {
        val added = (shown.size - counted).coerceAtLeast(1)
        counted = shown.size
        // (index 0 is the space under the newest bubble)
        if (list.firstVisibleItemIndex <= added + 1) list.animateScrollToItem(0)
    }
    val enter = {
        if (store.enterRtt(call.id)) field = TextFieldValue("")
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        held()
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.morph(morph, MORPH_AVATAR, scale = true, fade = fade)) { CallerAvatar(call, caller, 40.dp) }
            Column(Modifier.weight(1f)) {
                Text(caller.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.morph(morph, MORPH_NAME, scale = true, fade = fade))
                StateText(layout.state, MaterialTheme.typography.bodyMedium, Modifier.morph(morph, MORPH_STATE, scale = true), MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Marks(call)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // As Messages' conversation (its SPEC §4.1): 75 % of the width, at most 480 dp; one side's messages in a row a group
            val bubble = min(maxWidth * 0.75f, 480.dp)
            val positions = GroupPosition.of(shown)
            // Newest at the bottom, where the field is; the list stays there as text comes
            LazyColumn(Modifier.fillMaxSize(), state = list, reverseLayout = true) {
                item(key = "end", contentType = "end") { Spacer(Modifier.size(12.dp)) }
                items(shown.indices.reversed().toList(), key = { shown[it].order }, contentType = { "bubble" }) { index ->
                    BubbleRow(shown[index], positions[index], bubble, Modifier.animateItem())
                }
            }
        }
        RttControls(layout, audio, muted, store, morph)
        TextField(
            value = field,
            onValueChange = { value ->
                if ('\n' in value.text) {
                    // A line end typed (a hardware keyboard, an IME without Send): Enter
                    val text = value.text.replace("\n", "")
                    field = TextFieldValue(text, TextRange(text.length))
                    store.typeRtt(call.id, text)
                    enter()
                } else {
                    val changed = value.text != field.text
                    field = value
                    if (changed) store.typeRtt(call.id, value.text)
                }
            },
            placeholder = { Text(stringResource(R.string.hint_rtt)) },
            shape = RoundedCornerShape(24.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { enter() }),
            maxLines = 4,
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp).focusRequester(focus),
        )
    }
}

/** The outer corners of a bubble, and the ones between bubbles of a group on the sender's side (as Messages). */
private val OUTER = 20.dp
private val INNER = 6.dp

/**
 * One message (SPEC §15), as Messages draws a message (its SPEC §4.1): the other side's on the left,
 * ours on the right, a group's bubbles close together with tight corners on the sender's side, one to
 * three emoji large without a bubble. The other side's message being typed ends in a blinking cursor.
 */
@Composable
private fun BubbleRow(message: RttMessage, position: GroupPosition, max: Dp, modifier: Modifier = Modifier) {
    val own = !message.remote
    Column(
        horizontalAlignment = if (own) Alignment.End else Alignment.Start,
        modifier = modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = if (position.startsGroup) 12.dp else 2.dp),
    ) {
        val live = message.remote && !message.done
        if (!live && Emoji.onlyEmoji(message.text)) {
            Text(message.text.trim(), fontSize = 40.sp, lineHeight = 48.sp)
            return@Column
        }
        val colors = MaterialTheme.colorScheme
        val shape = bubbleShape(own, position)
        Surface(
            shape = shape,
            color = if (own) colors.primaryContainer else colors.surfaceContainerHigh,
            contentColor = if (own) colors.onPrimaryContainer else colors.onSurface,
            modifier = Modifier.widthIn(max = max),
        ) {
            val style = MaterialTheme.typography.bodyLarge.copy(lineBreak = LineBreak.Simple, hyphens = Hyphens.None)
            val padding = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
            if (live) {
                // The cursor after the last character, blinking in the drawing alone: the text isn't laid out again for it
                var on by remember { mutableStateOf(true) }
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(CURSOR_MS)
                        on = !on
                    }
                }
                var laid by remember { mutableStateOf<TextLayoutResult?>(null) }
                val cursor = colors.primary
                Text(
                    message.text,
                    style = style,
                    onTextLayout = { laid = it },
                    modifier = padding.drawWithContent {
                        drawContent()
                        val layout = laid ?: return@drawWithContent
                        val at = layout.getCursorRect(layout.layoutInput.text.length)
                        if (on) drawRect(cursor, topLeft = Offset(at.left + 1.dp.toPx(), at.top), size = Size(2.dp.toPx(), at.height))
                    },
                )
            } else {
                Text(message.text, style = style, modifier = padding)
            }
        }
    }
}

/** The bubble's corners: 20 dp outside, 6 dp on the sender's side where it touches the group's other bubbles (as Messages). */
private fun bubbleShape(own: Boolean, position: GroupPosition): Shape {
    val above = if (position == GroupPosition.MIDDLE || position == GroupPosition.LAST) INNER else OUTER
    val below = if (position == GroupPosition.FIRST || position == GroupPosition.MIDDLE) INNER else OUTER
    return if (own) {
        RoundedCornerShape(topStart = OUTER, topEnd = above, bottomEnd = below, bottomStart = OUTER)
    } else {
        RoundedCornerShape(topStart = above, topEnd = OUTER, bottomEnd = OUTER, bottomStart = below)
    }
}

/** The RTT view's controls (SPEC §15): Mute and Speaker 64 × 48, Back to voice where the carrier allows it, End 96 × 48. */
@Composable
private fun RttControls(layout: InCallLayout, audio: AudioState, muted: Boolean, store: CallStore, morph: Morph?) {
    val call = layout.call
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SmallTile(checked = muted, icon = R.drawable.ic_mic_off, label = stringResource(R.string.button_mute), enabled = call.canMute) { store.setMuted(!muted) }
        SmallTile(checked = audio.speaker, icon = R.drawable.ic_volume_up, label = stringResource(R.string.button_speaker), enabled = audio.routes.size > 1) { store.toggleSpeaker() }
        if (call.rttDowngrade) {
            val back = stringResource(R.string.content_description_back_to_voice)
            FilledIconButton(
                onClick = { store.stopRtt(call.id) },
                shapes = IconButtonDefaults.shapes(shape = RoundedCornerShape(16.dp), pressedShape = RoundedCornerShape(12.dp)),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = MaterialTheme.colorScheme.onSurface),
                modifier = Modifier.size(64.dp, 48.dp).semantics { contentDescription = back },
            ) {
                Icon(painterResource(R.drawable.ic_phone_in_talk), contentDescription = null, modifier = Modifier.size(24.dp))
            }
        }
        EndButton(enabled = layout.endEnabled, width = 96.dp, Modifier.morph(morph, MORPH_END, inside = true), height = 48.dp) { store.end(call.id) }
    }
}

/** A 64 × 48 dp control of the RTT row: 16 dp corners at rest, a pill when on. */
@Composable
private fun SmallTile(checked: Boolean, icon: Int, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    ToggleButton(
        checked = checked,
        onCheckedChange = { onClick() },
        enabled = enabled,
        shapes = ToggleButtonShapes(shape = RoundedCornerShape(16.dp), pressedShape = RoundedCornerShape(12.dp), checkedShape = CircleShape),
        colors = ToggleButtonDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
            checkedContainerColor = MaterialTheme.colorScheme.primary,
            checkedContentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        modifier = Modifier.size(64.dp, 48.dp).semantics { contentDescription = label },
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
    }
}

/**
 * The other side asks for RTT (SPEC §15, board 09): a card over the call – the call and its tiles go
 * on working; Decline and Accept. Announced once when it appears.
 */
@Composable
internal fun RttRequestCard(name: String, onDecline: () -> Unit, onAccept: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(R.drawable.ic_rtt), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.title_rtt_request, name), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.msg_rtt_request), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(Modifier.align(Alignment.End).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDecline) { Text(stringResource(R.string.button_decline)) }
                Button(onClick = onAccept) { Text(stringResource(R.string.button_accept)) }
            }
        }
    }
}

/** How long the other side's cursor stays on, and off. */
private const val CURSOR_MS = 530L
