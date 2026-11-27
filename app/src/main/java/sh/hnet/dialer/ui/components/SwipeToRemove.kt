package sh.hnet.dialer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import sh.hnet.dialer.R

/**
 * The family's swipe to remove (Clock's SwipeToRemove; SPEC §6.4: end to start only): the error
 * container with the delete icon shows behind the row, and the caller removes at once and offers
 * Undo. Clipped to the row's own [shape].
 */
@Composable
fun SwipeToRemove(shape: Shape, modifier: Modifier = Modifier, enabled: Boolean = true, onRemove: () -> Unit, content: @Composable () -> Unit) {
    val dismiss = rememberSwipeToDismissBoxState()
    // Removed, until the list drops the row a frame or two later: kept out of sight rather than springing back
    var removed by remember { mutableStateOf(false) }
    LaunchedEffect(dismiss.currentValue) {
        if (dismiss.currentValue != SwipeToDismissBoxValue.Settled) {
            removed = true
            onRemove()
            // Saved per key: a row put back by Undo would remove itself again
            dismiss.snapTo(SwipeToDismissBoxValue.Settled)
        }
    }
    // Still here a while later (the delete refused, the row back): shown again
    LaunchedEffect(removed) {
        if (removed) {
            delay(SHOW_AGAIN_MS)
            removed = false
        }
    }
    SwipeToDismissBox(
        state = dismiss,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = enabled,
        gesturesEnabled = enabled,
        modifier = modifier.clip(shape),
        backgroundContent = {
            if (dismiss.dismissDirection == SwipeToDismissBoxValue.EndToStart) Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
            }
        },
    ) { Box(Modifier.alpha(if (removed) 0f else 1f)) { content() } }
}

/** How long a removed row stays out of sight while still in the list. */
private const val SHOW_AGAIN_MS = 2_000L
