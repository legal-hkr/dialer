package sh.hnet.dialer.ui.incall

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale

/**
 * The in-call screen and its keypad as one screen that changes shape (owner, 26 Nov 2026): the parts
 * both faces have – the avatar, the name, the state line, the panel and End – move and resize into
 * their places, the rest fades. Null where the screen doesn't change (no transition to take part in).
 */
class Morph(val shared: SharedTransitionScope, val visibility: AnimatedVisibilityScope)

/**
 * The part of both faces known by [key]: one element whose bounds move; [scale] scales the content
 * with them (text, the avatar); [inside] a shared part (End in the panel) it is drawn above it.
 */
@Composable
internal fun Modifier.morph(morph: Morph?, key: String, scale: Boolean = false, clip: Shape? = null, inside: Boolean = false): Modifier {
    morph ?: return this
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Rect>()
    return with(morph.shared) {
        val resize = if (scale) SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.Fit, Alignment.Center) else SharedTransitionScope.ResizeMode.RemeasureToBounds
        val state = rememberSharedContentState(key)
        val bounds = BoundsTransform { _, _ -> spatial }
        if (clip == null) {
            sharedBounds(state, morph.visibility, boundsTransform = bounds, resizeMode = resize, zIndexInOverlay = if (inside) 1f else 0f)
        } else {
            // A shaped part (the panel) keeps its corners while it moves above the rest
            sharedBounds(state, morph.visibility, boundsTransform = bounds, resizeMode = resize, clipInOverlayDuringTransition = OverlayClip(clip))
        }
    }
}

/** A part only the keypad has (Hide, Speaker): it grows from where it stands as the keypad comes, and shrinks away as it goes. */
@Composable
internal fun Modifier.grow(morph: Morph?): Modifier {
    morph ?: return this
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    return with(morph.visibility) {
        animateEnterExit(enter = fadeIn(effects) + scaleIn(spatial, initialScale = 0.4f), exit = fadeOut(effects) + scaleOut(spatial, targetScale = 0.4f))
    }
}
