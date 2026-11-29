package sh.hnet.dialer.phone

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.VoicemailContract
import android.telecom.TelecomManager
import androidx.core.net.toUri
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import sh.hnet.dialer.data.CallHistory
import sh.hnet.dialer.model.CallEntry

/**
 * The voicemail being played (SPEC §17.3): which message, whether it loads, plays or waits, where it
 * is, how long it is, and where it plays (the earpiece, or the speaker).
 */
data class Playback(val id: Long, val loading: Boolean, val playing: Boolean, val position: Int, val length: Int, val speaker: Boolean)

/**
 * The one voicemail player of the app (as AOSP's dialer's presenter), alive for the process so a
 * recreated screen or a row scrolled away doesn't stop it; the screen stops it when the row closes or
 * Recents goes, and pauses it when the app leaves.
 *
 * The message comes from the system's voicemail storage: one whose audio isn't there yet is asked of
 * its source first (`ACTION_FETCH_VOICEMAIL`). It plays with audio focus (paused on its loss: a call
 * ringing in, another player); on the earpiece as a voice-communication stream with the proximity
 * lock held, on the speaker as media. It counts as heard once it really plays.
 */
class VoicemailPlayback(private val context: Context, private val history: CallHistory, private val scope: CoroutineScope) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)

    private val _state = MutableStateFlow<Playback?>(null)
    val state: StateFlow<Playback?> = _state

    private val _speaker = MutableStateFlow(false)

    /** Where messages play, chosen before or while one plays, kept for the next (the earpiece at first, as the board and AOSP). */
    val speaker: StateFlow<Boolean> = _speaker

    private val _failures = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** A message that couldn't be played (its audio unreadable or never fetched). */
    val failures: SharedFlow<Unit> = _failures

    private var entry: CallEntry? = null
    private var player: MediaPlayer? = null
    private var prepared = false
    private var wantPlaying = false
    private var heard = false

    /** Counts each opening: what an older one's loader or player reports late is ignored. */
    private var generation = 0

    /** Paused by a passing loss of focus (a notification's sound): played on once the focus is back. */
    private var resumeOnGain = false

    /** The focus is someone else's for now (a call takes it so, ringing and talking): kept, but a Play asks for it again. */
    private var focusLent = false
    private var ticker: Job? = null
    private var loader: Job? = null
    private var focus: AudioFocusRequest? = null
    private val proximity: PowerManager.WakeLock? =
        if (power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "sh.hnet.dialer:voicemail").apply { setReferenceCounted(false) } else null

    /** Plays [message] (or goes on with it); pauses it when it plays; gives up its loading when it loads. */
    fun toggle(message: CallEntry) {
        val current = _state.value
        if (current?.id == message.id && current.playing) {
            pause()
            return
        }
        if (current?.id == message.id && current.loading) {
            // A tap while it loads (the source fetching it, the player preparing): given up
            loader?.cancel()
            release()
            wantPlaying = false
            update { it.copy(loading = false) }
            return
        }
        // Another message, or this one after a failure or a given-up loading (nothing left to play and nothing loading): opened anew
        // (the same message from where it stood: a route changed while paused; a failure put it back at the start)
        if (current?.id != message.id || entry?.voicemailUri != message.voicemailUri || (player == null && loader?.isActive != true)) {
            open(message, _speaker.value, current?.takeIf { it.id == message.id }?.position ?: 0)
        }
        wantPlaying = true
        if (prepared) start() else update { it.copy(loading = true) }
    }

    /** Where messages play; one playing goes on from the same place (the attributes can't change once set, so its player is made again). */
    fun route(speaker: Boolean) {
        if (_speaker.value == speaker) return
        _speaker.value = speaker
        val current = _state.value ?: return
        val message = entry ?: return
        // Not playing and not loading: the next Play opens it with the new route
        if (!wantPlaying) {
            release()
            update { it.copy(speaker = speaker, loading = false) }
            return
        }
        val at = player?.takeIf { prepared }?.currentPosition ?: current.position
        open(message, speaker, at)
        wantPlaying = true
    }

    /** Pauses it (the app left, the user tapped Pause). */
    fun pause() {
        wantPlaying = false
        resumeOnGain = false
        player?.takeIf { prepared && it.isPlaying }?.pause()
        stopped()
        update { it.copy(playing = false, loading = false) }
    }

    /** Lets it go: the row closed, Recents went. */
    fun stop() {
        wantPlaying = false
        loader?.cancel()
        release()
        entry = null
        _state.value = null
    }

    private fun open(message: CallEntry, speaker: Boolean, at: Int = 0) {
        release()
        val opened = ++generation
        entry = message
        heard = !message.unheard
        // An older message's loading goes first: it would otherwise set up its player under this one
        loader?.cancel()
        _state.value = Playback(message.id, loading = true, playing = false, position = at, length = (message.duration * 1000).toInt(), speaker = speaker)
        val uri = message.voicemailUri?.toUri() ?: return failed(opened)
        loader = scope.launch {
            // Its audio fetched by its source first, if it isn't there yet
            if (!hasContent(uri) && !fetch(uri)) {
                failed(opened)
                return@launch
            }
            prepare(uri, speaker, at, opened)
        }
    }

    private fun prepare(uri: Uri, speaker: Boolean, at: Int, opened: Int) {
        if (opened != generation) return
        // Kept before it is set up: one that throws on its source is released with the rest
        val media = MediaPlayer()
        player = media
        try {
            media.apply {
                setAudioAttributes(attributes(speaker))
                setDataSource(context, uri)
                setOnPreparedListener {
                    if (opened != generation) return@setOnPreparedListener
                    prepared = true
                    if (at > 0) it.seekTo(at)
                    update { state -> state.copy(loading = false, length = it.duration.takeIf { d -> d > 0 } ?: state.length) }
                    if (wantPlaying) start()
                }
                setOnCompletionListener {
                    it.seekTo(0)
                    wantPlaying = false
                    stopped()
                    update { state -> state.copy(playing = false, position = 0) }
                }
                setOnErrorListener { _, _, _ ->
                    failed(opened)
                    true
                }
                prepareAsync()
            }
        } catch (_: Exception) {
            failed(opened)
        }
    }

    private fun start(focusHeld: Boolean = false) {
        val media = player ?: return
        val speaker = _state.value?.speaker ?: false
        // A Play while the focus is lent (a call goes on): asked for again, so the system refuses it during the call
        if (!focusHeld && focusLent) {
            focus?.let(audio::abandonAudioFocusRequest)
            focus = null
            focusLent = false
        }
        // Focus kept through a passing loss counts as held: a second request would leave the first one in the system's stack;
        // asked anew during a call, nothing plays, whatever the focus says (the system may grant it beside Telecom's)
        if (!focusHeld && focus == null && (inCall() || !requestFocus(speaker))) {
            // Refused (a call): nothing plays over it, and it says so
            wantPlaying = false
            update { it.copy(playing = false, loading = false) }
            _failures.tryEmit(Unit)
            return
        }
        resumeOnGain = false
        if (!speaker) earpiece(true)
        media.start()
        if (!heard) entry?.let(history::markHeard)
        heard = true
        update { it.copy(playing = true, loading = false) }
        ticker?.cancel()
        ticker = scope.launch {
            while (true) {
                val position = player?.takeIf { prepared }?.currentPosition ?: break
                update { it.copy(position = position) }
                delay(TICK_MS)
            }
        }
    }

    /** Playing stopped (paused, done, failed): the earpiece, the proximity lock and the focus are let go. */
    private fun stopped() {
        ticker?.cancel()
        earpiece(false)
        focus?.let(audio::abandonAudioFocusRequest)
        focus = null
        focusLent = false
    }

    /** [opened]'s loading or player failed; one opened since makes it old news. */
    private fun failed(opened: Int) {
        if (opened != generation) return
        release()
        wantPlaying = false
        // The message stays open: Play tries again from the start
        update { it.copy(playing = false, loading = false, position = 0) }
        _failures.tryEmit(Unit)
    }

    private fun release() {
        stopped()
        player?.release()
        player = null
        prepared = false
    }

    private fun update(change: (Playback) -> Playback) {
        _state.value?.let { _state.value = change(it) }
    }

    private fun attributes(speaker: Boolean): AudioAttributes = AudioAttributes.Builder()
        .setUsage(if (speaker) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_VOICE_COMMUNICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /** A call rings or goes on (Telecom's word, any app's call; the phone's mode for a call); false when it can't be told. Not the communication mode: playing on the earpiece may set it. */
    private fun inCall(): Boolean {
        if (audio.mode in CALL_MODES) return true
        return try {
            context.getSystemService(TelecomManager::class.java)?.isInCall == true
        } catch (_: SecurityException) {
            false
        }
    }

    /** Transient focus (as AOSP's dialer): other sound waits, a call takes it and pauses the message. */
    private fun requestFocus(speaker: Boolean): Boolean {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes(speaker))
            .setOnAudioFocusChangeListener({ change -> focusChanged(change) }, Handler(Looper.getMainLooper()))
            .build()
        val granted = audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) focus = request
        return granted
    }

    /** Lost for good (another player): paused; for a while (a call, ringing or talking, a notification's sound): paused and played on once it's back. */
    private fun focusChanged(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                focusLent = true
                if (!(_state.value?.playing ?: false)) return
                player?.takeIf { prepared && it.isPlaying }?.pause()
                ticker?.cancel()
                earpiece(false)
                resumeOnGain = true
                update { it.copy(playing = false) }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                focusLent = false
                if (resumeOnGain && prepared) start(focusHeld = true)
            }
        }
    }

    /**
     * On the phone: the earpiece – or a headset, when one is connected – as the communication device,
     * and the proximity lock so the cheek doesn't touch the screen; both let go when it stops.
     */
    private fun earpiece(on: Boolean) {
        try {
            if (on) {
                val devices = audio.availableCommunicationDevices
                val device = devices.firstOrNull { it.type in HEADSETS } ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                device?.let(audio::setCommunicationDevice)
                // The proximity lock only at the ear: with a headset the phone may be in the hand or a pocket
                if (device?.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) proximity?.takeIf { !it.isHeld }?.acquire(PROXIMITY_MAX_MS)
            } else {
                audio.clearCommunicationDevice()
                proximity?.takeIf { it.isHeld }?.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
            }
        } catch (_: RuntimeException) {
            // No earpiece (a tablet): it plays where the system puts it
        }
    }

    private suspend fun hasContent(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.query(uri, arrayOf(VoicemailContract.Voicemails.HAS_CONTENT), null, null, null)?.use { c -> c.moveToFirst() && c.getInt(0) == 1 } ?: false
        } catch (_: RuntimeException) {
            false
        }
    }

    /** Asks the message's source to fetch its audio and waits until it has (at most [FETCH_MS]). */
    private suspend fun fetch(uri: Uri): Boolean {
        val source = withContext(Dispatchers.IO) {
            try {
                context.contentResolver.query(uri, arrayOf(VoicemailContract.Voicemails.SOURCE_PACKAGE), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            } catch (_: RuntimeException) {
                null
            }
        } ?: return false
        val arrived = MutableStateFlow(false)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                arrived.value = true
            }
        }
        return try {
            context.contentResolver.registerContentObserver(uri, false, observer)
            context.sendBroadcast(Intent(VoicemailContract.ACTION_FETCH_VOICEMAIL, uri).setPackage(source))
            withTimeoutOrNull(FETCH_MS) {
                while (!hasContent(uri)) {
                    arrived.value = false
                    withTimeoutOrNull(POLL_MS) { while (!arrived.value) delay(50) }
                }
                true
            } ?: false
        } catch (e: CancellationException) {
            // Given up (another message, the row closed): not a failure
            throw e
        } catch (_: RuntimeException) {
            false
        } finally {
            context.contentResolver.unregisterContentObserver(observer)
        }
    }

    private companion object {
        const val TICK_MS = 100L
        const val FETCH_MS = 20_000L
        const val POLL_MS = 1_000L

        /** A safety limit: the lock goes with the playing anyway. */
        const val PROXIMITY_MAX_MS = 30 * 60 * 1000L

        val CALL_MODES = setOf(AudioManager.MODE_IN_CALL, AudioManager.MODE_RINGTONE, AudioManager.MODE_CALL_SCREENING, AudioManager.MODE_CALL_REDIRECT)

        val HEADSETS = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
    }
}
