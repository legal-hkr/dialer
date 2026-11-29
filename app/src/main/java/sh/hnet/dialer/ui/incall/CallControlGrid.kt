@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.incall

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.CallStore
import sh.hnet.dialer.model.AudioRoute
import sh.hnet.dialer.model.AudioState
import sh.hnet.dialer.model.InCallLayout
import sh.hnet.dialer.model.RouteType
import sh.hnet.dialer.model.Tile
import sh.hnet.dialer.model.TileState

/** The control panel's shape, kept by the keypad's panel it turns into. */
internal val PanelShape = RoundedCornerShape(36.dp)

/** The parts the call screen and its keypad share (InCallMorph.kt). */
internal const val MORPH_AVATAR = "avatar"
internal const val MORPH_NAME = "name"
internal const val MORPH_STATE = "state"
internal const val MORPH_PANEL = "panel"
internal const val MORPH_END = "end"
internal const val MORPH_DETAIL = "detail"
internal const val MORPH_SHAPE = "shape"

/**
 * Custom component 3 of SPEC §4.3, `CallControlGrid`: the panel at the bottom (`surface-container`,
 * 36 dp corners) with the tiles in three columns – rounded squares at rest, full pills in `primary`
 * when on: the shape is the state – and End under them.
 */
@Composable
fun CallControlGrid(layout: InCallLayout, audio: AudioState, muted: Boolean, store: CallStore, onKeypad: () -> Unit, onAddCall: () -> Unit, onParticipants: () -> Unit = {}, morph: Morph? = null) {
    val call = layout.call
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = PanelShape,
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp).morph(morph, MORPH_PANEL, clip = PanelShape),
    ) {
        Column(Modifier.settled(morph).padding(start = 14.dp, end = 14.dp, top = 20.dp, bottom = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Three columns; a shorter row is centered, its tiles as wide as a full row's (SPEC §4.3)
                val tileWidth = (maxWidth - 20.dp) / 3
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    layout.tiles.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                            row.forEach { tile ->
                                val tileModifier = Modifier.width(tileWidth)
                                when (tile.tile) {
                                    Tile.MUTE -> ControlTile(tile, R.drawable.ic_mic_off, stringResource(R.string.button_mute), tileModifier) { store.setMuted(!muted) }
                                    Tile.KEYPAD -> ControlTile(tile, R.drawable.ic_dialpad, stringResource(R.string.button_keypad), tileModifier) { onKeypad() }
                                    Tile.AUDIO -> AudioTile(tile, audio, store, tileModifier)
                                    Tile.HOLD -> ControlTile(tile, R.drawable.ic_pause, stringResource(R.string.button_hold), tileModifier) { store.hold(call.id, !tile.checked) }
                                    Tile.ADD_CALL -> ControlTile(tile, R.drawable.ic_add_call, stringResource(R.string.button_add_call), tileModifier) { onAddCall() }
                                    Tile.SWAP -> ControlTile(tile, R.drawable.ic_swap_calls, stringResource(R.string.button_swap), tileModifier) { layout.held?.let { store.swap(call.id, it.id) } }
                                    Tile.MERGE -> ControlTile(tile, R.drawable.ic_call_merge, stringResource(R.string.button_merge), tileModifier) { store.merge(call.id) }
                                    Tile.PARTICIPANTS -> ControlTile(tile, R.drawable.ic_groups, stringResource(R.string.button_participants), tileModifier) { onParticipants() }
                                    Tile.RTT -> ControlTile(tile, R.drawable.ic_rtt, stringResource(R.string.button_rtt), tileModifier) { store.askRtt(call.id) }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            EndButton(enabled = layout.endEnabled, width = 152.dp, Modifier.morph(morph, MORPH_END, inside = true)) { store.end(call.id) }
        }
    }
}

/**
 * One tile (SPEC §4.3): a `ToggleButton` 72 dp high, 24 dp corners at rest and a full pill when on,
 * with its label under it on up to two lines.
 */
@Composable
internal fun ControlTile(state: TileState, icon: Int, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        ToggleButton(
            checked = state.checked,
            onCheckedChange = { onClick() },
            enabled = state.enabled,
            shapes = ToggleButtonShapes(shape = RoundedCornerShape(24.dp), pressedShape = RoundedCornerShape(16.dp), checkedShape = CircleShape),
            colors = ToggleButtonDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
                checkedContainerColor = MaterialTheme.colorScheme.primary,
                checkedContentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            modifier = Modifier.fillMaxWidth().height(72.dp).semantics { contentDescription = label },
        ) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (state.enabled) 1f else 0.38f),
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/**
 * The audio tile (SPEC §13.4): with the earpiece and the speaker only, the Speaker toggle; with more
 * routes, the active route's icon and name, on whenever the sound isn't in the earpiece, and a menu of
 * the phone's routes and the Bluetooth devices.
 */
@Composable
private fun AudioTile(state: TileState, audio: AudioState, store: CallStore, modifier: Modifier) {
    if (!audio.menu) {
        ControlTile(state.copy(checked = audio.speaker), R.drawable.ic_volume_up, stringResource(R.string.button_speaker), modifier) { store.toggleSpeaker() }
        return
    }
    var open by remember { mutableStateOf(false) }
    val current = audio.current
    Box(modifier) {
        ControlTile(state, current?.let { routeIcon(it.type) } ?: R.drawable.ic_volume_up, current?.let { routeName(it) } ?: stringResource(R.string.button_speaker)) { open = true }
        val phone = audio.routes.filter { it.type == RouteType.EARPIECE || it.type == RouteType.SPEAKER || it.type == RouteType.WIRED }
        val devices = audio.routes - phone.toSet()
        val groups = listOf(phone, devices).filter { it.isNotEmpty() }
        DropdownMenuPopup(expanded = open, onDismissRequest = { open = false }) {
            groups.forEachIndexed { groupIndex, group ->
                if (groupIndex > 0) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
                DropdownMenuGroup(shapes = MenuDefaults.groupShape(groupIndex, groups.size)) {
                    group.forEachIndexed { index, route ->
                        val selected = route.key == current?.key
                        SelectableDropdownMenuItem(
                            selected = selected,
                            text = { Text(routeName(route), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(painterResource(routeIcon(route.type)), contentDescription = null, modifier = Modifier.size(20.dp)) },
                            trailingContent = if (selected) ({ Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(20.dp)) }) else null,
                            shapes = MenuDefaults.itemShape(index, group.size),
                            onClick = {
                                open = false
                                store.selectRoute(route.key)
                            },
                        )
                    }
                }
            }
        }
    }
}

internal fun routeIcon(type: RouteType): Int = when (type) {
    RouteType.EARPIECE -> R.drawable.ic_phone_in_talk
    RouteType.SPEAKER -> R.drawable.ic_volume_up
    RouteType.WIRED -> R.drawable.ic_headphones
    RouteType.BLUETOOTH, RouteType.STREAMING -> R.drawable.ic_bluetooth
}

/** A route's name: the phone's own in the app's words, a device's as the system gives it. */
@Composable
internal fun routeName(route: AudioRoute): String = when (route.type) {
    RouteType.EARPIECE -> stringResource(R.string.label_route_phone)
    RouteType.SPEAKER -> stringResource(R.string.label_route_speaker)
    RouteType.WIRED -> stringResource(R.string.label_route_wired)
    else -> route.name
}

/** End (SPEC §4.3): a pill in `error`, a little squarer while pressed. */
@Composable
internal fun EndButton(enabled: Boolean, width: Dp, modifier: Modifier = Modifier, height: Dp = 72.dp, onClick: () -> Unit) {
    val label = stringResource(R.string.content_description_end_call)
    Button(
        onClick = onClick,
        enabled = enabled,
        shapes = ButtonDefaults.shapes(shape = CircleShape, pressedShape = RoundedCornerShape(24.dp)),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
        modifier = modifier.width(width).height(height).semantics { contentDescription = label },
    ) {
        Icon(painterResource(R.drawable.ic_call_end_filled), contentDescription = null, modifier = Modifier.size(32.dp))
    }
}
