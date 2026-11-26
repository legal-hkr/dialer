package sh.hnet.dialer.model

import java.util.Locale

/** The in-call screen's tiles (SPEC §4.3), in the grid's order. RTT comes with stage 6, Swap, Merge and Participants with 4a. */
enum class Tile { MUTE, KEYPAD, AUDIO, HOLD, ADD_CALL }

/** A shown tile: whether it works now and whether it is on. A tile the call never offers isn't in the list at all. */
data class TileState(val tile: Tile, val enabled: Boolean, val checked: Boolean)

/** What the line under the caller says (SPEC §13.3). */
sealed interface StateLine {
    data object Dialing : StateLine

    /** Ringing here (the incoming screen and call waiting say it their own way). */
    data object Incoming : StateLine

    /** The running time from [since] (wall clock). */
    data class Running(val since: Long) : StateLine
    data object OnHold : StateLine
    data object Ending : StateLine

    /** Ended normally, after [seconds]; null when it never connected. */
    data class Ended(val seconds: Long?) : StateLine
}

/**
 * Which of the screen's layouts shows: one call (§13), a call ringing alone (§12.1), a call ringing
 * while another goes on (§14.1), an emergency call (§14.4), a failed call (§10.3). Two calls and the
 * conference come with 4a.
 */
enum class Layout { CALL, INCOMING, WAITING, EMERGENCY, FAILED }

/**
 * The in-call screen for one moment (LOGIKA §6.1: a pure function of the calls).
 *
 * @param call The call the screen is about
 * @param endEnabled End can still be pressed
 * @param finishAfterMs The screen closes itself after this long (ended 1.5 s, failed 5 s); null while the call goes on
 * @param other Call waiting: the call going on, shown above the ringing one
 * @param holdAndAnswer Call waiting: the call going on can be held (else answering ends it, so only End and answer is offered)
 */
data class InCallLayout(
    val call: CallModel,
    val layout: Layout,
    val state: StateLine,
    val tiles: List<TileState>,
    val endEnabled: Boolean,
    val finishAfterMs: Long?,
    val other: CallModel? = null,
    val holdAndAnswer: Boolean = false,
)

object InCallScreen {
    /** A normal end shows "Ended" this long before the screen closes (SPEC §13.3). */
    const val ENDED_MS = 1_500L

    /** A failed call's card closes itself after this long unless touched (SPEC §10.3). */
    const val FAILED_MS = 5_000L

    // Telecom's DisconnectCause codes (stable public constants, written out so the rules run on the JVM)
    private const val ERROR = 1
    private const val BUSY = 7
    private const val RESTRICTED = 8
    private const val OTHER = 9
    private const val CONNECTION_MANAGER_NOT_SUPPORTED = 10

    /**
     * Whether an end is a failure the user should read (LOGIKA §6.4): busy, an error, a barred call,
     * an unsupported call, or "other" with the system's own label. A local or remote hang-up, a
     * cancel, a missed or rejected call, answered elsewhere, pulled: a normal end.
     */
    fun isFailure(end: EndReason?): Boolean = when (end?.code) {
        BUSY, ERROR, RESTRICTED, CONNECTION_MANAGER_NOT_SUPPORTED -> true
        OTHER -> !end.label.isNullOrBlank()
        else -> false
    }

    /**
     * The call the screen is about: one being placed first (the user just asked for it), then the
     * ringing one, the active one, one ending; then the latest ended one the screen hasn't shown yet
     * (a second call that failed while the first is on hold gets its card, 4a shows both); the held
     * one last.
     */
    fun primary(calls: List<CallModel>): CallModel? {
        val order = listOf(CallPhase.CONNECTING, CallPhase.DIALING, CallPhase.RINGING, CallPhase.ACTIVE, CallPhase.DISCONNECTING)
        for (phase in order) calls.lastOrNull { it.phase == phase }?.let { return it }
        calls.filter { it.phase == CallPhase.DISCONNECTED }.maxByOrNull { it.endedAt }?.let { return it }
        return calls.lastOrNull { it.phase == CallPhase.HOLDING }
    }

    fun of(calls: List<CallModel>, audio: AudioState, muted: Boolean, canAddCall: Boolean): InCallLayout? {
        val call = primary(calls) ?: return null
        if (call.phase == CallPhase.DISCONNECTED) {
            val failed = isFailure(call.end)
            val seconds = if (call.connectedAt > 0 && call.endedAt >= call.connectedAt) (call.endedAt - call.connectedAt) / 1000 else null
            return InCallLayout(
                call,
                when {
                    failed -> Layout.FAILED
                    call.emergency -> Layout.EMERGENCY
                    else -> Layout.CALL
                },
                StateLine.Ended(seconds),
                tiles(call, audio, muted, canAddCall).map { it.copy(enabled = false) },
                endEnabled = false,
                finishAfterMs = if (failed) FAILED_MS else ENDED_MS,
            )
        }
        val state = when (call.phase) {
            CallPhase.CONNECTING, CallPhase.DIALING -> StateLine.Dialing
            CallPhase.RINGING -> StateLine.Incoming
            CallPhase.ACTIVE -> StateLine.Running(call.connectedAt)
            CallPhase.HOLDING -> StateLine.OnHold
            CallPhase.DISCONNECTING, CallPhase.DISCONNECTED -> StateLine.Ending
        }
        val ending = call.phase == CallPhase.DISCONNECTING
        val tiles = tiles(call, audio, muted, canAddCall).let { list -> if (ending) list.map { it.copy(enabled = false) } else list }
        if (call.phase == CallPhase.RINGING) {
            // The call going on while this one rings: the active one, else any other (held, being placed)
            // A call already ending isn't one going on: the new call rings alone
            val others = calls.filter { it.live && it.id != call.id && it.phase != CallPhase.RINGING && it.phase != CallPhase.DISCONNECTING }
            val other = others.lastOrNull { it.phase == CallPhase.ACTIVE } ?: others.lastOrNull()
                ?: return InCallLayout(call, Layout.INCOMING, state, tiles, endEnabled = true, finishAfterMs = null)
            // One call to hold (a second held call is more than a phone line keeps)
            val holdAndAnswer = others.size == 1 && (other.phase == CallPhase.HOLDING || other.canHold)
            return InCallLayout(call, Layout.WAITING, state, tiles, endEnabled = true, finishAfterMs = null, other = other, holdAndAnswer = holdAndAnswer)
        }
        val layout = if (call.emergency) Layout.EMERGENCY else Layout.CALL
        return InCallLayout(call, layout, state, tiles, endEnabled = !ending, finishAfterMs = null)
    }

    /**
     * An emergency call this app placed that runs with no screen (LOGIKA D7): the emergency layout
     * with every control off (none can reach the call), the number and the time since [since].
     */
    fun noScreen(since: Long, number: String): InCallLayout {
        val call = CallModel(NO_SCREEN_ID, CallPhase.ACTIVE, number, connectedAt = since, emergency = true)
        val tiles = listOf(Tile.AUDIO, Tile.KEYPAD, Tile.MUTE).map { TileState(it, enabled = false, checked = false) }
        return InCallLayout(call, Layout.EMERGENCY, StateLine.Running(since), tiles, endEnabled = false, finishAfterMs = null)
    }

    /** The id of the screenless call's stand-in, never one the store gives. */
    const val NO_SCREEN_ID = -1L

    /**
     * The tiles (SPEC §4.3, §13.3, §14.4): Mute, Keypad and the audio tile always (an emergency call has
     * only these, as Speaker, Keypad, Mute); Hold when the call can ever be held, Add call always. While
     * dialing only the first three work.
     */
    private fun tiles(call: CallModel, audio: AudioState, muted: Boolean, canAddCall: Boolean): List<TileState> {
        val connected = call.phase == CallPhase.ACTIVE || call.phase == CallPhase.HOLDING
        val list = mutableListOf(
            TileState(Tile.MUTE, enabled = call.canMute, checked = muted),
            TileState(Tile.KEYPAD, enabled = connected || call.phase == CallPhase.DIALING || call.phase == CallPhase.CONNECTING, checked = false),
            TileState(Tile.AUDIO, enabled = audio.routes.size > 1, checked = audio.checked),
        )
        if (call.emergency) return list.reversed()
        if (call.supportsHold || call.canHold || call.phase == CallPhase.HOLDING) {
            val holding = call.phase == CallPhase.HOLDING
            list += TileState(Tile.HOLD, enabled = holding || (call.phase == CallPhase.ACTIVE && call.canHold), checked = holding)
        }
        list += TileState(Tile.ADD_CALL, enabled = connected && canAddCall, checked = false)
        return list
    }

    /** "02:14", "1:02:14" past an hour (SPEC §13.1): the running time and the call's length. */
    fun time(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec) else String.format(Locale.ROOT, "%02d:%02d", m, sec)
    }
}
