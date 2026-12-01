package sh.hnet.dialer.ui.components

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.animateFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import sh.hnet.dialer.R

/** Room a list leaves under its last row for the main action's pill over it: 56 dp of the pill and 16 dp on either side. */
val MAIN_ACTION_CLEARANCE = 88.dp

/**
 * Where a screen's main action stands: centred at the bottom, over the system's navigation bar, 16 dp from the edges and risen above a showing snackbar ([LocalSnackbarLift]).
 *
 * @param systemBar False on a destination over the app's own navigation bar, which already keeps the page off the system's
 */
@Composable
fun Modifier.mainActionPlace(systemBar: Boolean = true): Modifier {
    val lift by animateDpAsState(LocalSnackbarLift.current, MaterialTheme.motionScheme.defaultSpatialSpec())
    return (if (systemBar) navigationBarsPadding() else this).padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + lift.coerceAtLeast(0.dp))
}

/**
 * A screen's main action as a pill centred at the bottom with its icon and its words (the owner, 1 Dec 2026; decisions-m3 item 9): M3's extended FAB in its full shape, always expanded, on primaryContainer, instead of the family's icon-only FAB in the end corner. The caller aligns it (`Alignment.BottomCenter` with [mainActionPlace]) and keeps [MAIN_ACTION_CLEARANCE] under its list's last row.
 */
@Composable
fun MainActionButton(@DrawableRes icon: Int, text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        icon = { Icon(painterResource(icon), contentDescription = null) },
        text = { Text(text) },
        shape = CircleShape,
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        modifier = modifier,
    )
}

/** One choice of a [MainActionMenu]. */
class MainActionItem(@param:DrawableRes val icon: Int, @param:StringRes val label: Int, val onClick: () -> Unit)

/**
 * A screen's main action that offers a choice (the owner, 1 Dec 2026: the pill unfolds into its choices, as Music's New playlist into Create and Import): the [MainActionButton] pill as the button of M3's FAB menu, its icon turning into Close while open, the choices centred above it. Back or a choice closes it.
 *
 * @param busy The work the menu started goes on: the closed pill shows M3's loading indicator in place of its icon
 * @param visible False hides the closed pill (M3's FAB animation), as while a list scrolls forward; an open menu stays
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MainActionMenu(@DrawableRes icon: Int, text: String, items: List<MainActionItem>, modifier: Modifier = Modifier, busy: Boolean = false, visible: Boolean = true) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    BackHandler(expanded) { expanded = false }
    FloatingActionButtonMenu(
        expanded = expanded,
        horizontalAlignment = Alignment.CenterHorizontally,
        // M3's menu keeps 16 dp of its own under the button (FabMenuButtonPaddingBottom, material3 1.5.0) on top of mainActionPlace's 16 dp: moved down by it, the pill stands where MainActionButton does
        modifier = modifier.offset(y = 16.dp),
        button = {
            ExtendedFloatingActionButton(
                onClick = { expanded = !expanded },
                icon = {
                    Crossfade(expanded, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()) { open ->
                        if (busy && !open) LoadingIndicator(Modifier.size(24.dp))
                        else Icon(painterResource(if (open) R.drawable.ic_close else icon), contentDescription = if (open) stringResource(R.string.button_close) else null)
                    }
                },
                text = { Text(text) },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.animateFloatingActionButton(visible = visible || expanded, alignment = Alignment.BottomCenter),
            )
        },
    ) {
        items.forEach { item ->
            FloatingActionButtonMenuItem(
                onClick = { expanded = false; item.onClick() },
                icon = { Icon(painterResource(item.icon), contentDescription = null) },
                text = { Text(stringResource(item.label)) },
            )
        }
    }
}
