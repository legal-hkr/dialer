@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.incall

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.ContentScale
import androidx.graphics.shapes.Morph as ShapeMorph
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.model.CallModel
import sh.hnet.dialer.model.InCallLayout

/**
 * The in-call screen and its keypad as one screen that changes shape (owner, 26 Nov 2026), and the
 * ringing screen turning into its call's screen as it is answered or declined (owner, 29 Nov 2026): the parts both faces have –
 * the avatar, the name, the state line, the panel and End – move and resize into their places, the
 * rest fades. Null where the screen doesn't change (no transition to take part in). The parts are the
 * call [id]'s: another call's face never takes them over. [handed]: this face is the call the ringing
 * face before it was answered or declined on, which hands over its shape in [pose].
 */
class Morph(val shared: SharedTransitionScope, val visibility: AnimatedVisibilityScope, val id: Long, val handed: Boolean, val pose: RingingPose) {
    /** Taking over from the ringing face right now (later changes, as to the keypad, are the usual ones). */
    val handing: Boolean get() = handed && visibility.transition.currentState == EnterExitState.PreEnter
}

/** Where the ringing shape stands (its turn in degrees, its breath), for the call face to take it over. */
@Stable
class RingingPose {
    var angle by mutableFloatStateOf(0f)
    var breath by mutableFloatStateOf(1f)
}

/** What the screen shows: the call, its keypad, its RTT conversation, a call ringing alone or one ringing beside a call going on. */
internal enum class FaceKind { CALL, KEYPAD, RTT, INCOMING, WAITING }

/** Which face: the call and its keypad are one each whatever their call ([id] 0); a ringing face is its call's. */
internal data class FaceKey(val kind: FaceKind, val id: Long) {
    val ringing: Boolean get() = kind == FaceKind.INCOMING || kind == FaceKind.WAITING

    companion object {
        /**
         * [to] is [call], the call the ringing face [from] rang for, answered or declined on that face
         * ([handled]): going on (an RTT call: its conversation), or ended – the same screen either way. Answered elsewhere (the
         * notification, a headset) or ended by the caller, the screen changes at once.
         */
        fun follows(from: FaceKey, to: FaceKey, call: CallModel, handled: Long?): Boolean =
            (to.kind == FaceKind.CALL || to.kind == FaceKind.RTT) && from.ringing && from.id == call.id && from.id == handled

        /** Whether the change from [from] to [to] is shown as it happens: answered or declined here, the keypad, or RTT; any other is at once. */
        fun moves(from: FaceKey, to: FaceKey, call: CallModel, handled: Long?): Boolean = follows(from, to, call, handled) ||
            (from.kind in OWN_FACES && to.kind in OWN_FACES)

        /** The faces of one call going on, which turn into each other: the call, its keypad, its RTT conversation. */
        private val OWN_FACES = setOf(FaceKind.CALL, FaceKind.KEYPAD, FaceKind.RTT)
    }
}

/** A face with what it shows; [going] is the call going on beside a waiting one. */
internal data class Face(val kind: FaceKind, val layout: InCallLayout, val caller: Caller, val going: Caller?) {
    val key: FaceKey get() = FaceKey(kind, if (kind == FaceKind.INCOMING || kind == FaceKind.WAITING) layout.call.id else 0L)
}

/** What a face last showed while it was the one shown: a face going away keeps it (the ringing screen stays as it was while it turns into the call). */
internal class FaceHold(var face: Face)

/**
 * The part of both faces known by [key]: one element whose bounds move; [scale] scales the content
 * with them (text, the avatar); [inside] a shared part (End in the panel, the avatar on its shape) it
 * is drawn above it. [fade] off: the same content on both faces (the caller as the ringing screen
 * showed them) is drawn whole on both, so it doesn't dim halfway.
 */
@Composable
internal fun Modifier.morph(morph: Morph?, key: String, scale: Boolean = false, clip: Shape? = null, inside: Boolean = false, fade: Boolean = true): Modifier {
    morph ?: return this
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Rect>()
    return with(morph.shared) {
        val resize = if (scale) SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.Fit, Alignment.Center) else SharedTransitionScope.ResizeMode.RemeasureToBounds
        val state = rememberSharedContentState("$key:${morph.id}")
        val bounds = BoundsTransform { _, _ -> spatial }
        val enter = if (fade) fadeIn() else EnterTransition.None
        val exit = if (fade) fadeOut() else ExitTransition.None
        if (clip == null) {
            sharedBounds(state, morph.visibility, enter = enter, exit = exit, boundsTransform = bounds, resizeMode = resize, zIndexInOverlay = if (inside) 1f else 0f)
        } else {
            // A shaped part (the panel) keeps its corners while it moves above the rest
            sharedBounds(state, morph.visibility, enter = enter, exit = exit, boundsTransform = bounds, resizeMode = resize, clipInOverlayDuringTransition = OverlayClip(clip))
        }
    }
}

/**
 * A part's content laid out at its own size while the part grows into place from the ringing face
 * (the panel from the slider's track), shown as far as the part has grown rather than squeezed.
 */
@Composable
internal fun Modifier.settled(morph: Morph?): Modifier {
    if (morph?.handing != true) return this
    return with(morph.shared) { skipToLookaheadSize() }
}

/**
 * The shape behind the caller (SPEC §4.4): one element drawn only by the face shown, its bounds moving
 * from the other's – the ringing SoftBurst becomes the call's Cookie12 as the call is answered or declined.
 */
@Composable
internal fun Modifier.heroShape(morph: Morph?): Modifier {
    morph ?: return this
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Rect>()
    return with(morph.shared) {
        sharedElement(rememberSharedContentState("$MORPH_SHAPE:${morph.id}"), morph.visibility, boundsTransform = BoundsTransform { _, _ -> spatial })
    }
}

/** SoftBurst while the call rings (0), Cookie12 once it goes on (1): the shape is the state (SPEC: shape morphs carry state). */
private val heroMorph by lazy { ShapeMorph(MaterialShapes.SoftBurst, MaterialShapes.Cookie12Sided) }

/** The hero's outline at a point of its morph, in the unit square; built again only when the point moves. */
internal class HeroPath {
    private var at = Float.NaN
    private val path = Path()

    fun at(progress: Float): Path {
        if (progress != at) {
            path.reset()
            val cubics = heroMorph.asCubics(progress)
            cubics.firstOrNull()?.let { path.moveTo(it.anchor0X, it.anchor0Y) }
            cubics.forEach { path.cubicTo(it.control0X, it.control0Y, it.control1X, it.control1Y, it.anchor1X, it.anchor1Y) }
            path.close()
            at = progress
        }
        return path
    }
}

/** [path] filling the area, turned by [angle] degrees and grown by [breath] around its center. */
internal fun DrawScope.drawHero(path: Path, angle: Float, breath: Float, color: Color) {
    val side = size.minDimension * breath
    rotate(angle, pivot = center) {
        translate(center.x - side / 2, center.y - side / 2) {
            scale(side, side, pivot = Offset.Zero) { drawPath(path, color) }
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
