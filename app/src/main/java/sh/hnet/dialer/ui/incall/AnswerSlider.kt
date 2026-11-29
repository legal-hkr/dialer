package sh.hnet.dialer.ui.incall

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.hnet.dialer.R

/** How far past the middle the handle must go to act: 80 % of its way to an end (SPEC §4.2). */
private const val COMMIT = 0.8f

/** How long the handle waits at its end for the screen to change before it comes back. */
private const val RETRY_MS = 3_000L

/**
 * Custom component 2 of SPEC §4.2, `AnswerSlider` (board 06): one track, the handle in its middle –
 * dragged right past 80 % it answers, left past 80 % it declines; let go earlier, it springs back. The
 * track takes the color of what will happen. A tap only nudges the handle both ways as a hint, so a
 * phone woken in a pocket answers nothing. Decline is always on the left, Answer on the right, in any
 * language. Answer and Decline are also custom accessibility actions. Answered or declined, the track grows into the
 * call's control panel and the handle into its End ([morph]).
 */
@Composable
fun AnswerSlider(onAnswer: () -> Unit, onDecline: () -> Unit, modifier: Modifier = Modifier, morph: Morph? = null) {
    val answer by rememberUpdatedState(onAnswer)
    val decline by rememberUpdatedState(onDecline)
    val answerLabel = stringResource(R.string.button_answer)
    val declineLabel = stringResource(R.string.button_decline)
    val sliderLabel = stringResource(R.string.content_description_answer_slider)
    val colors = MaterialTheme.colorScheme
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    // Answered or declined: the handle stays at its end and takes no more drags
    var done by remember { mutableStateOf(false) }
    var past by remember { mutableStateOf(false) }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            BoxWithConstraints(Modifier.fillMaxWidth().height(88.dp)) {
                val reach = with(LocalDensity.current) { (maxWidth / 2 - 8.dp - 36.dp).toPx() }
                val fraction = if (reach > 0) (offset.value / reach).coerceIn(-1f, 1f) else 0f
                val track = when {
                    fraction > 0 -> lerp(colors.surfaceContainerHigh, colors.primaryContainer, (fraction * 2).coerceAtMost(1f))
                    fraction < 0 -> lerp(colors.surfaceContainerHigh, colors.errorContainer, (-fraction * 2).coerceAtMost(1f))
                    else -> colors.surfaceContainerHigh
                }
                val handle = if (fraction < 0) lerp(colors.primary, colors.error, (-fraction * 3).coerceAtMost(1f)) else colors.primary
                val onHandle = if (fraction < 0) lerp(colors.onPrimary, colors.onError, (-fraction * 3).coerceAtMost(1f)) else colors.onPrimary

                // Let go past the point: the call is answered or declined at once (never after the spring, which a screen
                // going away could cut short), then the handle settles at its end
                fun settle() {
                    scope.launch {
                        val at = offset.value / reach
                        val end = when {
                            at >= COMMIT -> reach.also { answer() }
                            at <= -COMMIT -> (-reach).also { decline() }
                            else -> null
                        }
                        if (end == null) {
                            offset.animateTo(0f, spatial)
                            return@launch
                        }
                        done = true
                        offset.animateTo(end, spatial)
                        // Still here after a while (Telecom didn't take it): back to the middle, ready again
                        delay(RETRY_MS)
                        done = false
                        past = false
                        offset.animateTo(0f, spatial)
                    }
                }

                // A pill at the track's height (88 dp); growing into the panel it keeps round corners close to the panel's own
                Box(Modifier.matchParentSize().morph(morph, MORPH_PANEL, clip = PanelShape).background(track, RoundedCornerShape(44.dp)))
                Box(Modifier.align(AbsoluteAlignment.CenterLeft).padding(start = 8.dp).size(72.dp), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_call_end_filled), contentDescription = null, tint = colors.error, modifier = Modifier.size(32.dp))
                }
                Box(Modifier.align(AbsoluteAlignment.CenterRight).padding(end = 8.dp).size(72.dp), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_call_filled), contentDescription = null, tint = colors.primary, modifier = Modifier.size(32.dp))
                }
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .offset { IntOffset(offset.value.roundToInt(), 0) }
                        .morph(morph, MORPH_END, inside = true)
                        // The handle is what TalkBack and Switch Access reach (it takes the tap): Answer and Decline are its actions
                        .semantics {
                            contentDescription = sliderLabel
                            customActions = listOf(
                                CustomAccessibilityAction(answerLabel) { answer(); true },
                                CustomAccessibilityAction(declineLabel) { decline(); true },
                            )
                        }
                        .size(72.dp)
                        .shadow(3.dp, CircleShape)
                        .background(handle, CircleShape)
                        .draggable(
                            rememberDraggableState { delta ->
                                scope.launch {
                                    offset.snapTo((offset.value + delta).coerceIn(-reach, reach))
                                    // A tick as the handle passes the point where letting go acts
                                    val beyond = abs(offset.value) >= reach * COMMIT
                                    if (beyond && !past) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                    past = beyond
                                }
                            },
                            Orientation.Horizontal,
                            enabled = !done,
                            onDragStopped = { settle() },
                        )
                        // A tap is a hint, never an answer: the handle nudges both ways
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = !done) {
                            scope.launch {
                                val nudge = reach * 0.15f
                                offset.animateTo(nudge, spatial)
                                offset.animateTo(-nudge, spatial)
                                offset.animateTo(0f, spatial)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_call_filled), contentDescription = null, tint = onHandle, modifier = Modifier.size(32.dp))
                }
            }
            // The labels under the ends, centered under their 72 dp targets
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                EndLabel(declineLabel)
                EndLabel(answerLabel)
            }
        }
    }
}

@Composable
private fun EndLabel(text: String) {
    Box(Modifier.width(88.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.wrapContentWidth(unbounded = true))
    }
}
