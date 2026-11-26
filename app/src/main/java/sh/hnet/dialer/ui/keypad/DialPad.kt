package sh.hnet.dialer.ui.keypad

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.hnet.dialer.R

/** The keys in the grid's order with their base letters (SPEC §4.1): Polish letters are matched by search, not printed. */
private val KEYS = listOf(
    '1' to "", '2' to "ABC", '3' to "DEF",
    '4' to "GHI", '5' to "JKL", '6' to "MNO",
    '7' to "PQRS", '8' to "TUV", '9' to "WXYZ",
    '*' to "", '0' to "+", '#' to "",
)

/**
 * Custom component 1 of SPEC §4.1: the 3 × 4 grid of pill keys that morph to rounded squares while
 * pressed. A key reports its press (for the tone, which sounds while the key is held) and its release;
 * a tap types the key, a long press does the key's second job.
 *
 * @param voicemailMark Key 1 shows the voicemail mark (the keypad, not the in-call keypad)
 */
@Composable
fun DialPad(
    onPress: (Char) -> Unit,
    onRelease: (Char) -> Unit,
    onKey: (Char) -> Unit,
    onLongKey: ((Char) -> Unit)?,
    modifier: Modifier = Modifier,
    keyHeight: Dp = 64.dp,
    voicemailMark: Boolean = true,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        KEYS.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (key, letters) ->
                    DialKey(
                        key = key,
                        letters = letters,
                        voicemailMark = voicemailMark && key == '1',
                        height = keyHeight,
                        onPress = onPress,
                        onRelease = onRelease,
                        onKey = onKey,
                        onLongKey = onLongKey?.takeIf { key == '0' || key == '1' },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DialKey(
    key: Char,
    letters: String,
    voicemailMark: Boolean,
    height: Dp,
    onPress: (Char) -> Unit,
    onRelease: (Char) -> Unit,
    onKey: (Char) -> Unit,
    onLongKey: ((Char) -> Unit)?,
    modifier: Modifier,
) {
    // The collector below outlives recompositions: it always calls the latest handlers
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    val view = LocalView.current
    val interactions = remember { MutableInteractionSource() }
    var pressed by remember { mutableStateOf(false) }
    LaunchedEffect(interactions) {
        interactions.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    pressed = true
                    // The keyboard's touch vibration: the system's setting decides whether it is felt
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    press(key)
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    pressed = false
                    release(key)
                }
            }
        }
    }
    val motion = MaterialTheme.motionScheme
    val colors = MaterialTheme.colorScheme
    // The pill (half the height) becomes a rounded square while pressed: the shape carries the state
    val radius by animateDpAsState(if (pressed) 18.dp else height / 2, motion.fastSpatialSpec(), label = "key shape")
    val container by animateColorAsState(if (pressed) colors.secondaryContainer else colors.surfaceContainerHigh, motion.fastEffectsSpec(), label = "key color")
    val content = if (pressed) colors.onSecondaryContainer else colors.onSurface
    val voicemail = stringResource(R.string.content_description_voicemail_key)
    Box(
        modifier
            .height(height)
            .clip(RoundedCornerShape(radius))
            .background(container)
            .combinedClickable(
                interactionSource = interactions,
                indication = null,
                role = Role.Button,
                onLongClick = onLongKey?.let { { it(key) } },
                onClick = { onKey(key) },
            )
            .semantics { if (voicemailMark) contentDescription = "$key, $voicemail" },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(key.toString(), style = MaterialTheme.typography.headlineMedium, color = content, textAlign = TextAlign.Center)
            when {
                voicemailMark -> Icon(painterResource(R.drawable.ic_voicemail), contentDescription = null, tint = if (pressed) content else colors.onSurfaceVariant, modifier = Modifier.size(14.dp))
                letters.isNotEmpty() -> Text(letters, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.5.sp), color = if (pressed) content else colors.onSurfaceVariant)
            }
        }
    }
}

/**
 * The keypad's own tones (SPEC §4.1): only when the system's "Dial pad tones" is on and the ringer is
 * normal (silent and vibrate keep the keypad quiet, as the system's phone app does). Read again on
 * every return to the keypad, as the user may have changed them meanwhile.
 */
class KeyTones(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var generator: ToneGenerator? = null
    private var enabled = false

    /** The key whose tone sounds: releasing another key (two fingers) doesn't cut it. */
    private var playing: Char? = null

    fun refresh() {
        enabled = Settings.System.getInt(context.contentResolver, Settings.System.DTMF_TONE_WHEN_DIALING, 1) == 1 && audio.ringerMode == AudioManager.RINGER_MODE_NORMAL
        if (enabled && generator == null) {
            generator = try {
                ToneGenerator(AudioManager.STREAM_DTMF, TONE_VOLUME)
            } catch (_: RuntimeException) {
                // The audio system refused one (too many in use): the keypad stays silent rather than fail
                null
            }
        }
    }

    fun start(key: Char) {
        if (!enabled) return
        val tone = TONES[key] ?: return
        generator?.startTone(tone)
        playing = key
    }

    /** The tone of [key] stops when that key is released; null stops any (the screen paused). */
    fun stop(key: Char? = null) {
        if (key != null && key != playing) return
        generator?.stopTone()
        playing = null
    }

    fun release() {
        generator?.release()
        generator = null
        playing = null
    }

    private companion object {
        /** On the DTMF stream's own volume, as the system's keypad. */
        const val TONE_VOLUME = 80

        val TONES = mapOf(
            '0' to ToneGenerator.TONE_DTMF_0, '1' to ToneGenerator.TONE_DTMF_1, '2' to ToneGenerator.TONE_DTMF_2,
            '3' to ToneGenerator.TONE_DTMF_3, '4' to ToneGenerator.TONE_DTMF_4, '5' to ToneGenerator.TONE_DTMF_5,
            '6' to ToneGenerator.TONE_DTMF_6, '7' to ToneGenerator.TONE_DTMF_7, '8' to ToneGenerator.TONE_DTMF_8,
            '9' to ToneGenerator.TONE_DTMF_9, '*' to ToneGenerator.TONE_DTMF_S, '#' to ToneGenerator.TONE_DTMF_P,
        )
    }
}
