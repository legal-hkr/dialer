@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.incall

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.data.formatDialable
import sh.hnet.dialer.model.CallModel
import sh.hnet.dialer.model.CallPhase
import sh.hnet.dialer.model.InCallLayout
import sh.hnet.dialer.model.InCallScreen
import sh.hnet.dialer.ui.calls.SimChip
import sh.hnet.dialer.ui.calls.simNameOf
import sh.hnet.dialer.ui.components.ProblemCard

/**
 * A call ringing alone (SPEC §12.1, board 06): "Incoming call" (with a lock while locked), the caller
 * on the moving SoftBurst, the forwarding line, and the [AnswerSlider]. Over the lock screen all of it
 * works without unlocking. Decline with a message (§12.3) above the slider, where Telecom can send one.
 */
@Composable
internal fun IncomingScreen(layout: InCallLayout, caller: Caller, silenced: Boolean, region: String, morph: Morph?, onAnswer: () -> Unit, onDecline: () -> Unit, onDeclineWithMessage: () -> Unit) {
    val call = layout.call
    val context = LocalContext.current
    val keyguard = context.getSystemService(KeyguardManager::class.java)
    var locked by remember { mutableStateOf(keyguard.isKeyguardLocked) }
    LifecycleResumeEffect(Unit) {
        locked = keyguard.isKeyguardLocked
        onPauseOrDispose { }
    }
    // Unlocked while the screen stays in front (a fingerprint): the lock goes at once
    DisposableEffect(context) {
        val unlocked = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                locked = keyguard.isKeyguardLocked
            }
        }
        // Exported: SystemUI sends it, not the system's own uid; it is protected, so no app can fake it
        context.registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_PRESENT), Context.RECEIVER_EXPORTED)
        onDispose { context.unregisterReceiver(unlocked) }
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        // Two SIMs: the SIM it rings on instead of "Incoming call" (SPEC §12.1)
        val sim = simNameOf(call.account)
        if (sim != null) {
            SimChip(sim, Modifier.padding(top = 16.dp))
        } else {
            Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (locked) Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.label_incoming_call), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(40.dp))
        RingingHero(call, caller, silenced, burst = 208.dp, avatar = 144.dp, morph)
        Spacer(Modifier.height(24.dp))
        Column(Modifier.padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                caller.name,
                style = MaterialTheme.typography.headlineLargeEmphasized,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.morph(morph, MORPH_NAME, scale = true, fade = false),
            )
            caller.detail?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.morph(morph, MORPH_DETAIL, scale = true, fade = false),
                )
            }
            if (call.forwarded) Forwarded(call, region, Modifier.padding(top = 12.dp))
            // A call that is RTT from the start (SPEC §12.1): its mark alone
            if (call.rtt) Mark(null, stringResource(R.string.label_feature_rtt), Modifier.padding(top = 12.dp))
        }
        Spacer(Modifier.weight(1f))
        if (call.canRespondViaText) {
            FilledTonalButton(onClick = onDeclineWithMessage, modifier = Modifier.padding(bottom = 20.dp)) {
                Icon(painterResource(R.drawable.ic_sms), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.button_decline_with_message))
            }
        }
        AnswerSlider(onAnswer, onDecline, Modifier.padding(bottom = 32.dp), morph)
    }
}

/** The network forwarded the call (SPEC §12.1): from which number, when it said. */
@Composable
private fun Forwarded(call: CallModel, region: String, modifier: Modifier) {
    val from = call.forwardedFrom?.let { formatDialable(it, region) }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(painterResource(R.drawable.ic_phone_forwarded), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Text(
            from?.let { stringResource(R.string.label_forwarded_from, it) } ?: stringResource(R.string.label_forwarded),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * A call ringing while another goes on (SPEC §14.1, board 08): the call going on in a row at the top,
 * the ringing caller, and three buttons – the phone is in hand, so no slider. Hold and answer only
 * when the call going on can be held: answering would otherwise end it, which End and answer says.
 * A long press on Decline declines with a message (§14.1), where Telecom can send one.
 */
@Composable
internal fun WaitingScreen(
    layout: InCallLayout,
    caller: Caller,
    other: Caller,
    silenced: Boolean,
    morph: Morph?,
    onHoldAndAnswer: () -> Unit,
    onEndAndAnswer: () -> Unit,
    onDecline: () -> Unit,
    onDeclineWithMessage: () -> Unit,
) {
    val call = layout.call
    val going = layout.other ?: return
    // A long press on Decline: the press held past the system's long-press time opens the message sheet, and its release declines nothing
    val declineInteractions = remember { MutableInteractionSource() }
    var longPressed by remember { mutableStateOf(false) }
    val longPress = LocalViewConfiguration.current.longPressTimeoutMillis
    val haptics = LocalHapticFeedback.current
    val openMessage by rememberUpdatedState(onDeclineWithMessage)
    LaunchedEffect(declineInteractions, call.canRespondViaText) {
        if (!call.canRespondViaText) return@LaunchedEffect
        declineInteractions.interactions.collectLatest { interaction ->
            if (interaction is PressInteraction.Press) {
                longPressed = false
                delay(longPress)
                longPressed = true
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                openMessage()
            }
        }
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp, start = 16.dp, end = 16.dp)) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CallerAvatar(going, other, 40.dp)
                Column(Modifier.weight(1f)) {
                    Text(other.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    GoingLine(going)
                }
            }
        }
        Spacer(Modifier.height(32.dp))
        RingingHero(call, caller, silenced, burst = 176.dp, avatar = 120.dp, morph)
        Spacer(Modifier.height(20.dp))
        Column(Modifier.padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                caller.name,
                style = MaterialTheme.typography.headlineLargeEmphasized,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.morph(morph, MORPH_NAME, scale = true, fade = false),
            )
            Text(
                caller.kind?.let { stringResource(R.string.label_call_waiting, it) } ?: stringResource(R.string.label_call_waiting_plain),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.weight(1f))
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val wide = Modifier.fillMaxWidth().height(56.dp)
            if (layout.holdAndAnswer) {
                Button(onClick = onHoldAndAnswer, modifier = wide) {
                    Icon(painterResource(R.drawable.ic_pause), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.button_hold_and_answer), style = MaterialTheme.typography.titleMedium)
                }
            }
            FilledTonalButton(onClick = onEndAndAnswer, modifier = wide) {
                Icon(painterResource(R.drawable.ic_call_end_filled), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.button_end_and_answer), style = MaterialTheme.typography.titleMedium)
            }
            val withMessage = stringResource(R.string.button_decline_with_message)
            OutlinedButton(
                onClick = { if (longPressed) longPressed = false else onDecline() },
                // The long press as an action too (TalkBack's "double tap and hold")
                modifier = if (call.canRespondViaText) {
                    wide.semantics {
                        onLongClick(withMessage) {
                            onDeclineWithMessage()
                            true
                        }
                    }
                } else {
                    wide
                },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                interactionSource = declineInteractions,
            ) {
                Text(stringResource(R.string.button_decline), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/** What the call going on is doing, under its name in the call waiting row. */
@Composable
private fun GoingLine(call: CallModel) {
    val style = MaterialTheme.typography.bodyMedium
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    when (call.phase) {
        CallPhase.ACTIVE -> Text(stringResource(R.string.label_in_call, InCallScreen.time(runningSeconds(call.connectedAt))), style = style.tabular(), color = color)
        CallPhase.HOLDING -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(painterResource(R.drawable.ic_pause), contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            Text(stringResource(R.string.label_state_on_hold), style = style, color = color)
        }
        else -> Text(stringResource(R.string.label_state_dialing), style = style, color = color)
    }
}

/**
 * The caller on SoftBurst (SPEC §4.4): the shape turns once in about 20 s and breathes (1.00–1.04)
 * while the call rings, the avatar straight on it. Silenced by a volume key, it stops where it is –
 * the only sign of it on the screen. Still when animations are off. Answered, the call's face takes
 * the shape over where it stands ([Morph.pose]).
 */
@Composable
private fun RingingHero(call: CallModel, caller: Caller, silenced: Boolean, burst: Dp, avatar: Dp, morph: Morph?) {
    val angle = remember { Animatable(0f) }
    val scale = remember { Animatable(1f) }
    LaunchedEffect(silenced) {
        // Animations off in the system: an endless loop of instant animations would only spin
        val still = coroutineContext[MotionDurationScale]?.scaleFactor == 0f
        if (silenced || still) {
            scale.animateTo(1f)
            return@LaunchedEffect
        }
        launch { while (true) angle.animateTo(angle.value + 360f, tween(20_000, easing = LinearEasing)) }
        launch {
            while (true) {
                scale.animateTo(1.04f, tween(1_600, easing = FastOutSlowInEasing))
                scale.animateTo(1f, tween(1_600, easing = FastOutSlowInEasing))
            }
        }
    }
    morph?.pose?.let { pose ->
        LaunchedEffect(pose) {
            snapshotFlow { angle.value to scale.value }.collect { (turn, breath) ->
                pose.angle = turn % 360f
                pose.breath = breath
            }
        }
    }
    val color = MaterialTheme.colorScheme.primaryContainer
    val path = remember { HeroPath() }
    Box(Modifier.size(burst), contentAlignment = Alignment.Center) {
        Box(Modifier.matchParentSize().heroShape(morph).drawBehind { drawHero(path.at(0f), angle.value, scale.value, color) })
        Box(Modifier.morph(morph, MORPH_AVATAR, scale = true, inside = true, fade = false)) { CallerAvatar(call, caller, avatar) }
    }
}

/**
 * The emergency call's top (SPEC §14.4, board 08): the "Emergency call" chip, the number large (the one
 * use of display type in the app), the time. [notice] goes under it: the board of a call no screen
 * shows (LOGIKA D7).
 */
@Composable
internal fun EmergencyHero(layout: InCallLayout, modifier: Modifier, notice: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(top = 16.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.height(32.dp).background(MaterialTheme.colorScheme.errorContainer, CircleShape).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(painterResource(R.drawable.ic_emergency_filled), contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.label_emergency_call), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onErrorContainer)
        }
        Spacer(Modifier.height(56.dp))
        Text(layout.call.number.orEmpty(), style = MaterialTheme.typography.displaySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        StateText(layout.state, MaterialTheme.typography.titleLarge)
        notice?.let {
            Spacer(Modifier.height(32.dp))
            it()
        }
    }
}

/** The board's notice (LOGIKA D7): the system's phone app is off, so this call has no screen; how to end it. */
@Composable
internal fun NoScreenNotice() {
    ProblemCard(R.drawable.ic_phone_disabled, stringResource(R.string.title_system_dialer_disabled), stringResource(R.string.msg_no_call_screen))
}
