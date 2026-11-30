@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.incall

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.telecom.TelecomManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.MainActivity
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.CallStore
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.calls.Callers
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.model.CallModel
import sh.hnet.dialer.model.CallPhase
import sh.hnet.dialer.model.InCallLayout
import sh.hnet.dialer.model.InCallScreen
import sh.hnet.dialer.model.Layout
import sh.hnet.dialer.model.ListSettings
import sh.hnet.dialer.model.Presentation
import sh.hnet.dialer.model.RttTranscript
import sh.hnet.dialer.model.SimChoice
import sh.hnet.dialer.model.StateLine
import sh.hnet.dialer.model.Tile
import sh.hnet.dialer.ui.calls.SimChip
import sh.hnet.dialer.ui.calls.SimSheet
import sh.hnet.dialer.ui.calls.simNameOf
import sh.hnet.dialer.ui.components.Avatar
import sh.hnet.dialer.ui.components.DialogConfirmButton
import sh.hnet.dialer.ui.components.DialogDismissButton
import sh.hnet.dialer.ui.components.LocalAvatarColors
import sh.hnet.dialer.ui.components.ProblemCard

/** Tabular figures, so the running time doesn't jiggle (SPEC §13.1). */
internal fun TextStyle.tabular() = copy(fontFeatureSettings = "tnum")

/**
 * The in-call screen (SPEC §13, board 07): the caller over the control panel, the in-call keypad in
 * its place, the end and the failed call's card (§10.3). [onFinish] closes the activity once there is
 * nothing left to show.
 */
@Composable
fun InCallContent(keypadRequests: Int, onFinish: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as DialerApplication
    val store = app.calls
    val snapshot by store.state.collectAsStateWithLifecycle()
    val rtt by store.rtt.collectAsStateWithLifecycle()
    val book by app.contactBook.state.collectAsStateWithLifecycle()
    val settings by app.preferences.listSettings.collectAsStateWithLifecycle(ListSettings())
    val orphan by app.noScreen.orphan.collectAsStateWithLifecycle()
    val finish by rememberUpdatedState(onFinish)
    // The calls Telecom gave this app; else an emergency call it placed that no screen shows (LOGIKA D7)
    val layout = InCallScreen.of(snapshot.calls, snapshot.audio, snapshot.muted, snapshot.canAddCall)
        ?: orphan?.let { InCallScreen.noScreen(it.since, it.number) }
    if (layout == null) {
        LaunchedEffect(Unit) { finish() }
        return
    }
    val call = layout.call
    val region = remember { app.contactSource.region() }
    // A conference has no number of its own: "Conference (3)" names it (the keypad's row, the morph)
    val ownName = conferenceName(layout.sizes[call.id] ?: 0)
    val caller = if (call.conference) Caller(ownName, null, null, null) else remember(call.number, call.presentation, book) { Callers.of(context, call, book, region) }
    // A held or going-on conference is named by its own participants (a hosted IMS conference has no address)
    val named: (CallModel) -> Caller = { other -> if (other.conference) Caller(conferenceName(context, layout.sizes[other.id] ?: 0), null, null, null) else Callers.of(context, other, book, region) }
    val held = layout.held
    val heldCaller = remember(held?.number, held?.presentation, held?.conference, held?.let { layout.sizes[it.id] }, book) { held?.let(named) }
    // The held row swaps only when Swap would (not while a call is being placed or merged)
    val swaps = layout.tile(Tile.SWAP)?.enabled == true
    val participantCallers = remember(layout.participants, book) { layout.participants.map { it to Callers.of(context, it, book, region) } }
    var participantsOpen by rememberSaveable(call.id) { mutableStateOf(false) }
    var messaging by rememberSaveable(call.id) { mutableStateOf(false) }
    val going = layout.other
    val goingCaller = remember(going?.number, going?.presentation, going?.conference, going?.let { layout.sizes[it.id] }, book) { going?.let(named) }
    var keypad by rememberSaveable(call.id) { mutableStateOf(false) }
    // The ringing call answered or declined on this screen (the slider, the call waiting buttons, a message): only then does the ringing screen turn into its call's
    var handled by remember { mutableStateOf<Long?>(null) }
    // The tones sent in each call, shown again when the keypad comes back (SPEC §13.5), also after another call rang in between
    val sentTones = store.sentTones
    // The system asked for the keypad (onBringToForeground with the dialpad)
    // The keypad belongs to a call going on (one call or an emergency call; never the board, whose call is out of reach)
    // (nor a call End and answer is still answering)
    val keypadFits = (layout.layout == Layout.CALL || layout.layout == Layout.CONFERENCE || layout.layout == Layout.EMERGENCY) && call.id != InCallScreen.NO_SCREEN_ID && call.phase != CallPhase.RINGING
    // (not over an RTT conversation, which has no keypad)
    LaunchedEffect(keypadRequests) { if (keypadRequests > 0 && keypadFits && !layout.showsRtt) keypad = true }
    val keypadShown = keypad && keypadFits && !layout.showsRtt
    // Our ask for RTT turned down or unanswered (LOGIKA §20.2): said once, above the call's controls
    val snackbars = remember { SnackbarHostState() }
    val unavailable = stringResource(R.string.msg_rtt_unavailable)
    LaunchedEffect(Unit) { store.rttFailed.collect { snackbars.showSnackbar(unavailable) } }
    // Touched since the call failed: the card stays (a touch during the call doesn't count)
    var touched by rememberSaveable(call.id, layout.layout) { mutableStateOf(false) }
    // Done with an ended call: the app's snackbar told about a failure that closed by itself; the screen closes unless another call has taken it over
    val done: (Boolean) -> Unit = { notice ->
        if (notice) store.failure.value = CallStore.FailureNotice(call, System.currentTimeMillis(), store.accountOf(call.id))
        store.dismiss(call.id)
        if (store.state.value.live.isEmpty()) finish()
    }

    // The end (SPEC §13.3, §10.3): the screen closes after a moment; a failed call's card stays while it is being looked at
    LaunchedEffect(call.id, layout.finishAfterMs, touched && layout.layout == Layout.FAILED) {
        val after = layout.finishAfterMs ?: return@LaunchedEffect
        if (touched && layout.layout == Layout.FAILED) return@LaunchedEffect
        delay(after)
        done(layout.layout == Layout.FAILED)
    }
    // Back hides the keypad, not the call (SPEC §13.5); on an ended call it closes at once (closed by the user: no snackbar, SPEC §10.3)
    // (the keypad as it shows: a call that failed with its keypad open has none, and Back closes its card)
    BackHandler(enabled = keypadShown) { keypad = false }
    BackHandler(enabled = !keypadShown && layout.finishAfterMs != null) { done(false) }
    // A ringing call is answered or declined, never put away by Back (as AOSP's incoming screen; also while End and answer answers it): Home still leaves it ringing
    BackHandler(enabled = layout.layout == Layout.INCOMING || layout.layout == Layout.WAITING || call.phase == CallPhase.RINGING) {}
    // The conference's participants (SPEC §14.3)
    if (participantsOpen && layout.layout == Layout.CONFERENCE && call.live) {
        val limit = remember(call.id) { store.conferenceLimit(call.id) }
        ParticipantsSheet(
            layout,
            participantCallers,
            limit,
            canAddCall = snapshot.canAddCall,
            onAdd = {
                participantsOpen = false
                addCall(context)
            },
            onSeparate = store::separate,
            onHangUp = store::hangUpParticipant,
            onClose = { participantsOpen = false },
        )
    }
    // A call waiting for its SIM (SPEC §10.2): the SIM remembered for its contact at once, else the sheet; closed without a choice, the call ends
    // (not over a call ringing in: its slider comes first, the sheet comes back after)
    if (layout.layout != Layout.INCOMING && layout.layout != Layout.WAITING) {
        snapshot.live.firstOrNull { it.simChoices != null }?.let { waiting -> WaitingSimSheet(waiting, book, region) }
    }
    // Decline with a message (SPEC §12.3): over the ringing call it belongs to, while it still rings
    if (messaging && (layout.layout == Layout.INCOMING || layout.layout == Layout.WAITING) && call.phase == CallPhase.RINGING && call.canRespondViaText) {
        DeclineMessageSheet(
            caller,
            call.quickResponses,
            onSend = { text ->
                messaging = false
                handled = call.id
                store.declineWithMessage(call.id, text)
            },
            // Telecom loads a call's responses once: edited ones count from the next call, so the sheet closes
            onEditResponses = {
                messaging = false
                editQuickResponses(context)
            },
            onDismiss = { messaging = false },
        )
    }
    // A wait (;) in the number: the rest of the tones go only when the user says so
    call.waitingTones?.let { tones -> WaitingTonesDialog(tones, onSend = { store.continueTones(call.id, true) }, onCancel = { store.continueTones(call.id, false) }) }

    Surface(
        Modifier.fillMaxSize().pointerInput(call.id, layout.layout) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                touched = true
                // A failed call's card being read stays until the user closes it
                if (layout.layout == Layout.FAILED) store.keepEnded(call.id)
            }
        },
        color = MaterialTheme.colorScheme.surface,
    ) {
        CompositionLocalProvider(LocalAvatarColors provides settings.avatarColors) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                // The keypad is the call screen changing shape (owner, 26 Nov 2026): the panel and End stay, the caller folds into a row;
                // so is the ringing screen as its call is answered or declined here (owner, 29 Nov 2026). Any other change of face is at once
                val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
                val kind = when {
                    layout.showsRtt -> FaceKind.RTT
                    keypadShown -> FaceKind.KEYPAD
                    layout.layout == Layout.INCOMING -> FaceKind.INCOMING
                    layout.layout == Layout.WAITING && goingCaller != null -> FaceKind.WAITING
                    else -> FaceKind.CALL
                }
                // RTT takes the keypad's place: back to voice, the call's own face comes back, not a keypad left open
                LaunchedEffect(kind) { if (kind == FaceKind.RTT) keypad = false }
                val face = Face(kind, layout, caller, goingCaller)
                val faces = updateTransition(face.key, label = "in-call face")
                val pose = remember { RingingPose() }
                // Decided once as the face changes: the call the screen is about may still settle during the change (a call held as another is answered)
                val moving = remember(faces.segment) { FaceKey.moves(faces.segment.initialState, faces.segment.targetState, call, handled) }
                SharedTransitionLayout(Modifier.fillMaxSize().widthIn(max = 600.dp).statusBarsPadding().navigationBarsPadding()) {
                    faces.AnimatedContent(
                        transitionSpec = {
                            if (moving) fadeIn(effects) togetherWith fadeOut(effects) else EnterTransition.None togetherWith ExitTransition.None
                        },
                    ) { key ->
                        // A face shows what it last showed while it was the one shown: the ringing screen stays as it was while it turns into the call
                        val hold = remember { FaceHold(face) }
                        val current = key == faces.targetState
                        if (current) hold.face = face
                        val shown = hold.face
                        val ringing = shown.layout.call
                        // Leaving at once (declined, ended, another call): the face going away hands nothing over and isn't drawn
                        val gone = !current && !moving
                        val handed = remember { current && moving && faces.segment.initialState.ringing }
                        val morph = if (gone) null else Morph(this@SharedTransitionLayout, this@AnimatedContent, ringing.id, handed, pose)
                        // Silenced by a volume key, or by Dialer's rules from the start: the screen doesn't move
                        val silenced = ringing.id in snapshot.silenced || ringing.silencedByRule
                        // A face going away takes no touch and is no longer read out: its buttons would act on a call that has moved on (End and answer on a call waiting face fading after Hold and answer)
                        val leaving = if (current) Modifier else Modifier.clearAndSetSemantics {}
                        Box(if (gone) Modifier.fillMaxSize().graphicsLayer { alpha = 0f }.then(leaving) else Modifier.fillMaxSize().then(leaving)) {
                            when {
                                shown.kind == FaceKind.KEYPAD -> InCallKeypad(
                                    shown.layout,
                                    shown.caller,
                                    snapshot.audio,
                                    sentTones[ringing.id].orEmpty(),
                                    onSent = { sentTones[ringing.id] = sentTones[ringing.id].orEmpty() + it },
                                    onHide = { keypad = false },
                                    store = store,
                                    morph = morph,
                                    banner = {
                                        RttRequest(shown.layout, shown.caller, store)
                                        RttSnackbars(snackbars, Modifier.align(Alignment.CenterHorizontally))
                                    },
                                )
                                shown.kind == FaceKind.RTT -> RttScreen(
                                    shown.layout,
                                    shown.caller,
                                    rtt[ringing.id] ?: RttTranscript(),
                                    snapshot.audio,
                                    snapshot.muted,
                                    store,
                                    morph,
                                    held = { if (held != null && heldCaller != null) HeldRow(held, heldCaller, swaps) { store.swap(call.id, held.id) } },
                                )
                                shown.kind == FaceKind.INCOMING -> IncomingScreen(
                                    shown.layout,
                                    shown.caller,
                                    silenced,
                                    region,
                                    morph,
                                    onAnswer = {
                                        handled = ringing.id
                                        store.answer(ringing.id)
                                    },
                                    onDecline = {
                                        handled = ringing.id
                                        store.decline(ringing.id)
                                    },
                                    onDeclineWithMessage = { messaging = true },
                                )
                                shown.kind == FaceKind.WAITING && shown.going != null -> WaitingScreen(
                                    shown.layout,
                                    shown.caller,
                                    shown.going,
                                    silenced,
                                    morph,
                                    // Telecom holds the call going on as it answers
                                    onHoldAndAnswer = {
                                        handled = ringing.id
                                        store.answer(ringing.id)
                                    },
                                    onEndAndAnswer = {
                                        shown.layout.other?.let {
                                            handled = ringing.id
                                            store.endAndAnswer(ringing.id, it.id)
                                        }
                                    },
                                    onDecline = {
                                        handled = ringing.id
                                        store.decline(ringing.id)
                                    },
                                    onDeclineWithMessage = { messaging = true },
                                )
                                else -> Column(Modifier.fillMaxSize()) {
                                    // Two SIMs: the SIM the call goes on with, centered at the top (SPEC §13.1); not on the emergency screen (§14.4)
                                    simNameOf(layout.call.account)?.takeIf { !layout.call.emergency }?.let {
                                        SimChip(it, Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp))
                                    }
                                    // Two calls (SPEC §14.2): the held one in its row over the call going on
                                    if (held != null && heldCaller != null) HeldRow(held, heldCaller, swaps) { store.swap(call.id, held.id) }
                                    RttRequest(layout, caller, store)
                                    when {
                                        call.id == InCallScreen.NO_SCREEN_ID -> EmergencyHero(layout, Modifier.weight(1f)) { NoScreenNotice() }
                                        layout.layout == Layout.EMERGENCY -> EmergencyHero(layout, Modifier.weight(1f))
                                        layout.layout == Layout.CONFERENCE -> ConferenceHero(layout, participantCallers, Modifier.weight(1f))
                                        // Smaller with a held call above it, to fit (SPEC §14.2)
                                        else -> Hero(layout, caller, Modifier.weight(1f), morph, avatar = if (held != null) 120.dp else 144.dp)
                                    }
                                    // Above the controls, never over End
                                    RttSnackbars(snackbars, Modifier.align(Alignment.CenterHorizontally))
                                    when (layout.layout) {
                                        Layout.FAILED -> FailedPanel(call, onClose = { done(false) }, onCallAgain = {
                                            // With the SIM the failed call used; the card stays until the new call takes the screen over
                                            if (!store.callAgain(call)) done(false)
                                        })
                                        else -> CallControlGrid(layout, snapshot.audio, snapshot.muted, store, onKeypad = { keypad = true }, onAddCall = { addCall(context) }, onParticipants = { participantsOpen = true }, morph = morph)
                                    }
                                }
                            }
                            // Above the face going away: touches stop here (Compose hands a touch to the topmost sibling under it only)
                            if (!current) Box(Modifier.matchParentSize().pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() } })
                        }
                    }
                }
            }
        }
    }
}

/** The in-call screen's snackbars (our ask for RTT turned down), as the app's: the family's shape and margins. */
@Composable
private fun RttSnackbars(state: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(state, modifier) { data -> Snackbar(data, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.padding(horizontal = 12.dp)) }
}

/**
 * The other side asks for RTT (SPEC §15): the card over the call (and its keypad), which go on working;
 * a call going on and an emergency call (an emergency centre may ask), not a conference.
 */
@Composable
private fun RttRequest(layout: InCallLayout, caller: Caller, store: CallStore) {
    val call = layout.call
    if (call.rttRequest == null || (layout.layout != Layout.CALL && layout.layout != Layout.EMERGENCY)) return
    RttRequestCard(
        caller.name,
        onDecline = { store.answerRtt(call.id, false) },
        onAccept = { store.answerRtt(call.id, true) },
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
    )
}

/** Add call (SPEC §13.4): the app's Keypad over the call; on the lock screen only after unlocking. */
private fun addCall(context: Context) = unlockedThen(context) {
    context.startActivity(Intent(Intent.ACTION_DIAL).setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/**
 * The system's quick responses page (Telecom's, not shown over the lock screen): asks to unlock first,
 * so the call's screen isn't left hidden behind the keyguard.
 */
private fun editQuickResponses(context: Context) = unlockedThen(context) {
    try {
        context.startActivity(Intent(TelecomManager.ACTION_SHOW_RESPOND_VIA_SMS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // No such page: the responses stay as they are
    }
}

/** [open] at once, or once the user unlocked when the screen is over the lock screen ([context] is the in-call activity). */
private fun unlockedThen(context: Context, open: () -> Unit) {
    val keyguard = context.getSystemService(KeyguardManager::class.java)
    val activity = context as? Activity
    if (keyguard.isKeyguardLocked && activity != null) {
        keyguard.requestDismissKeyguard(activity, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = open()
        })
    } else {
        open()
    }
}

/**
 * The caller (SPEC §13.1, §4.4): the avatar on Cookie12, the name, the type and number (or an unknown
 * number's place), the state line and the marks. Answered or declined on the ringing screen, the ringing SoftBurst
 * becomes the Cookie12 where it stood: it stops turning, settles and takes the call's color.
 */
@Composable
private fun Hero(layout: InCallLayout, caller: Caller, modifier: Modifier, morph: Morph?, avatar: Dp = 144.dp) {
    val call = layout.call
    val handed = morph?.handed == true
    // The caller as the ringing face showed them is drawn whole on both while it moves; later changes (the keypad) crossfade as usual
    val handing = morph?.handing == true
    // The ringing shape's turn, ended on the nearest turn Cookie12 looks the same at (12 sides: every 30°)
    val from = remember { if (handed) morph.pose.angle else 0f }
    val to = remember { (from / 30f).roundToInt() * 30f }
    val breath = remember { if (handed) morph.pose.breath else 1f }
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val progress = morph?.visibility?.transition?.animateFloat(transitionSpec = { spatial }, label = "hero shape") { state ->
        if (state == EnterExitState.PreEnter && handed) 0f else 1f
    }
    val ringingColor = MaterialTheme.colorScheme.primaryContainer
    val callColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val path = remember { HeroPath() }
    Column(modifier.fillMaxWidth().padding(top = 20.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(cookieFor(avatar)), contentAlignment = Alignment.Center) {
            Box(
                Modifier.matchParentSize().heroShape(morph).drawBehind {
                    val at = progress?.value ?: 1f
                    val shape = at.coerceIn(0f, 1f)
                    drawHero(path.at(shape), lerp(from, to, at), lerp(breath, 1f, at), lerp(ringingColor, callColor, shape))
                },
            )
            Box(Modifier.morph(morph, MORPH_AVATAR, scale = true, inside = true, fade = !handing)) { CallerAvatar(call, caller, avatar) }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            caller.name,
            style = MaterialTheme.typography.headlineLargeEmphasized,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.morph(morph, MORPH_NAME, scale = true, fade = !handing),
        )
        caller.detail?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.morph(morph, MORPH_DETAIL, scale = true, fade = !handing),
            )
        }
        Spacer(Modifier.height(8.dp))
        StateText(layout.state, MaterialTheme.typography.titleLarge, modifier = Modifier.morph(morph, MORPH_STATE, scale = true))
        Marks(call, Modifier.padding(top = 8.dp))
    }
}

/** The caller's avatar: the contact's (SPEC §4.5), else the neutral one with what is known of the number. */
@Composable
internal fun CallerAvatar(call: CallModel, caller: Caller, size: Dp) = CallerAvatar(call.presentation, caller, size)

/** The same for a number given as [presentation] says (a call of the history). */
@Composable
fun CallerAvatar(presentation: Presentation, caller: Caller, size: Dp) {
    val contact = caller.contact
    if (contact != null) {
        val row = contact.row
        Avatar(row.name, row.lookupKey, row.photo, size, initials = row.initials, large = row.largePhoto)
        return
    }
    val icon = when (presentation) {
        Presentation.RESTRICTED -> R.drawable.ic_visibility_off
        Presentation.PAYPHONE -> R.drawable.ic_call
        else -> R.drawable.ic_person
    }
    Box(Modifier.size(size).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(size / 2))
    }
}

/** The state line (SPEC §13.3): the running time, or what the call is doing. */
@Composable
internal fun StateText(state: StateLine, style: TextStyle, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (state) {
            StateLine.Dialing -> {
                LoadingIndicator(Modifier.size(20.dp))
                Text(stringResource(R.string.label_state_dialing), style = style, color = color)
            }
            StateLine.Incoming -> Text(stringResource(R.string.label_incoming_call), style = style, color = color)
            is StateLine.Running -> Text(InCallScreen.time(runningSeconds(state.since)), style = style.tabular(), color = color)
            StateLine.OnHold -> {
                Icon(painterResource(R.drawable.ic_pause), contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.label_state_on_hold), style = style, color = color)
            }
            StateLine.Ending -> Text(stringResource(R.string.label_state_ending), style = style, color = color)
            is StateLine.Ended -> Text(
                state.seconds?.let { stringResource(R.string.label_state_ended, InCallScreen.time(it)) } ?: stringResource(R.string.label_state_ended_plain),
                style = style.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Seconds since [since], ticking once a second. */
@Composable
internal fun runningSeconds(since: Long): Long {
    val now by produceState(System.currentTimeMillis(), since) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000 - value % 1_000)
        }
    }
    return if (since > 0) (now - since) / 1000 else 0
}

/** The marks (SPEC §13.2, §15): Wi-Fi calling, HD and RTT while it goes on; VoLTE is the norm and not shown. */
@Composable
internal fun Marks(call: CallModel, modifier: Modifier = Modifier) {
    if (!call.wifi && !call.hd && !call.rtt) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (call.wifi) Mark(R.drawable.ic_wifi_calling, stringResource(R.string.label_mark_wifi))
        if (call.hd) Mark(null, stringResource(R.string.label_mark_hd))
        if (call.rtt) Mark(null, stringResource(R.string.label_feature_rtt))
    }
}

@Composable
internal fun Mark(icon: Int?, text: String, modifier: Modifier = Modifier) {
    Row(
        modifier.height(24.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        icon?.let { Icon(painterResource(it), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp)) }
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * A failed call (SPEC §10.3, board 05): the system's label and description in the problem card in
 * place of the controls, then Close and Call again (the same number, the same SIM).
 */
@Composable
private fun FailedPanel(call: CallModel, onClose: () -> Unit, onCallAgain: () -> Unit) {
    val end = call.end
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ProblemCard(
            R.drawable.ic_phone_disabled,
            end?.label?.takeIf { it.isNotBlank() } ?: stringResource(R.string.title_call_failed),
            end?.description.orEmpty(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            // As a dialog's pair (the owner, 27 Nov 2026; decisions-m3 item 6): the screen interrupts as a dialog does
            OutlinedButton(onClick = onClose) { Text(stringResource(R.string.button_close)) }
            if (!call.number.isNullOrBlank()) {
                Button(onClick = onCallAgain) {
                    Icon(painterResource(R.drawable.ic_call), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.button_call_again))
                }
            }
        }
    }
}

/** The tones after a wait (`;`) in the number (LOGIKA §6.3): sent or dropped by the user's word, as AOSP asks. */
@Composable
private fun WaitingTonesDialog(tones: String, onSend: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        // Back or outside: the tones are dropped and End is in reach again
        onDismissRequest = onCancel,
        icon = { Icon(painterResource(R.drawable.ic_dialpad), contentDescription = null) },
        title = { Text(stringResource(R.string.title_send_tones)) },
        text = { Text(tones, style = MaterialTheme.typography.headlineSmall.tabular()) },
        dismissButton = { DialogDismissButton(onClick = onCancel) { Text(stringResource(R.string.button_cancel)) } },
        confirmButton = { DialogConfirmButton(onClick = onSend) { Text(stringResource(R.string.button_send)) } },
    )
}

/** Whether the call is one the keypad can send tones in. */
internal val CallModel.takesTones: Boolean get() = phase == CallPhase.ACTIVE || phase == CallPhase.DIALING

/** The call's tiles in [layout] by kind, for the grid and the keypad's bottom row. */
internal fun InCallLayout.tile(tile: Tile) = tiles.firstOrNull { it.tile == tile }

/**
 * "Call with" for a call Telecom holds until it has a SIM: the accounts it offers (the app's own list
 * where it has them, else Telecom's names), with Remember for a contact's number. The SIM remembered
 * for the contact is chosen at once, decided only once the memory and the contacts are read, so the
 * sheet doesn't flash first.
 */
@Composable
private fun WaitingSimSheet(call: CallModel, book: BookState, region: String) {
    val context = LocalContext.current
    val app = context.applicationContext as DialerApplication
    val sims by app.sims.state.collectAsStateWithLifecycle()
    val memory by app.simMemory.state.collectAsStateWithLifecycle()
    val offered = call.simChoices.orEmpty()
    val own = sims.accounts.filter { it.key in offered }
    val accounts = if (own.size == offered.size) own else remember(call.id, offered) { app.calls.suggestedSims(call.id) }
    // Not yet known whose number it is, or what was remembered: nothing shown for that moment
    if (memory == null || book is BookState.Loading) return
    val caller = remember(call.number, book) { Callers.of(context, call, book, region) }
    val lookupKey = caller.contact?.row?.lookupKey
    val remembered = lookupKey?.let { memory?.get(it) }?.let { SimChoice.resolve(it, accounts) }?.takeIf { it.enabled }
    val scope = rememberCoroutineScope()
    LaunchedEffect(call.id, remembered?.key) { remembered?.let { app.calls.selectSim(call.id, it.key) } }
    if (remembered != null) return
    val target = caller.detail?.let { stringResource(R.string.label_sim_line, caller.name, it) } ?: caller.name
    SimSheet(
        accounts = accounts,
        target = target,
        remember = lookupKey != null,
        onPick = { key, keep ->
            app.calls.selectSim(call.id, key)
            val account = accounts.firstOrNull { it.key == key }
            if (keep && lookupKey != null && account != null) scope.launch { app.simMemory.remember(lookupKey, account) }
        },
        onDismiss = { app.calls.end(call.id) },
    )
}
