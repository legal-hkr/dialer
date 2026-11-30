package sh.hnet.dialer.model

/** A call's state as the screen tells them apart (Telecom's `Call.STATE_*`, LOGIKA §6.1). */
enum class CallPhase {
    /** Placed, not yet dialing (Telecom's NEW, CONNECTING, SELECT_PHONE_ACCOUNT, PULLING_CALL). */
    CONNECTING,

    /** Outgoing, dialing or ringing at the other end: Telecom doesn't tell the two apart. */
    DIALING,

    /** Incoming, ringing here (also Telecom's simulated ringing and audio processing before it). */
    RINGING,
    ACTIVE,
    HOLDING,
    DISCONNECTING,
    DISCONNECTED,
}

/** How the network gave the other side's number (Telecom's `PRESENTATION_*`). */
enum class Presentation { ALLOWED, RESTRICTED, PAYPHONE, UNKNOWN }

/**
 * Why a call ended (Telecom's `DisconnectCause`): its code and the system's label and description,
 * already in the user's language.
 */
data class EndReason(val code: Int, val label: String?, val description: String?)

/**
 * One call as the app shows it (LOGIKA §6.1): read from Telecom's `Call.Details` by the call store,
 * without Android types, so the screen's rules are tested on the JVM.
 *
 * @param id The store's key for the call, stable while it exists
 * @param number The other side's number as Telecom gives it; null or empty when hidden or unknown
 * @param connectedAt Wall clock time the call became active (Telecom's connect time); 0 before
 * @param endedAt Wall clock time the store saw it disconnected; 0 before
 * @param supportsHold The call can ever be held (the Hold tile is shown)
 * @param canHold The call can be held now
 * @param emergency An emergency number, or one the network identified as such (LOGIKA §6.8)
 * @param waitingTones The digits after a wait (`;`) in the number, which Telephony sends only once the user agrees; null when nothing waits
 * @param forwarded An incoming call the network forwarded to this phone
 * @param forwardedFrom The number it was forwarded from, when the network gave it
 * @param conference The call is a conference (its participants are calls whose [parentId] is this one)
 * @param parentId The conference this call is a participant of (kept while a leaving participant ends)
 * @param provisional A participant Telecom adds before it names its conference (no parent yet)
 * @param canMerge It can be merged with the other call (or the other call into this conference)
 * @param canSeparate A participant that can be taken out of its conference into a call of its own
 * @param canHangUpParticipant A participant the conference can hang up on alone
 * @param canAddParticipant A conference the network adds people to
 * @param canManage A conference whose participants are known and managed (the network sends them)
 * @param merging A merge with this call is under way (the network's word): Merge and Swap wait
 */
data class CallModel(
    val id: Long,
    val phase: CallPhase,
    val number: String?,
    val presentation: Presentation = Presentation.ALLOWED,
    val incoming: Boolean = false,
    val connectedAt: Long = 0,
    val endedAt: Long = 0,
    val supportsHold: Boolean = false,
    val canHold: Boolean = false,
    val canMute: Boolean = true,
    val wifi: Boolean = false,
    val hd: Boolean = false,
    val emergency: Boolean = false,
    val end: EndReason? = null,
    val waitingTones: String? = null,
    val forwarded: Boolean = false,
    val forwardedFrom: String? = null,
    val conference: Boolean = false,
    val parentId: Long? = null,
    val canMerge: Boolean = false,
    val canSeparate: Boolean = false,
    val canHangUpParticipant: Boolean = false,
    val canAddParticipant: Boolean = false,
    val provisional: Boolean = false,
    val canManage: Boolean = false,
    val merging: Boolean = false,
    /** The calling account's key (the SIM it rings on or goes out with, as `SimAccounts.keyOf`); null while it has none (Telecom waits for one). */
    val account: String? = null,
    /** Telecom waits for a SIM (several, no default, LOGIKA §5): the keys of the accounts it offers; null otherwise. */
    val simChoices: List<String>? = null,
    /** Telecom can decline it with a text message (it sends the text itself, but offers this only with a default SMS app, LOGIKA §6.3). */
    val canRespondViaText: Boolean = false,
    /** The system's quick responses for it; null until Telecom has loaded them. */
    val quickResponses: List<String>? = null,
    /** A call to voicemail (placed as `voicemail:`; Telephony gives it the voicemail number once it goes out). */
    val voicemail: Boolean = false,
    /** Dialer's rules silenced it (LOGIKA §19.5): it rings without sound, only in the shade, never popping up. */
    val silencedByRule: Boolean = false,
    /** An RTT call: text goes both ways as it is typed (LOGIKA §20). */
    val rtt: Boolean = false,
    /** RTT can be asked for in this call (the RTT tile, LOGIKA §20.2; it works while the call goes on). */
    val rttUpgrade: Boolean = false,
    /** Our ask for RTT waits for the other side's answer. */
    val rttRequested: Boolean = false,
    /** The other side asks for RTT: the id Telecom answers it by; null otherwise. */
    val rttRequest: Int? = null,
    /** An RTT call may go back to voice only (Back to voice). */
    val rttDowngrade: Boolean = false,
    /** A ringing call End and answer is answering (SPEC §14.1): the call going on is ending, then Telecom answers this one. */
    val answering: Boolean = false,
) {
    val live: Boolean get() = phase != CallPhase.DISCONNECTED

    /** A conference's participant, not a call of the screen. */
    val participant: Boolean get() = parentId != null || provisional
}

/** The kinds of audio output a call can use (`CallEndpoint`'s types; a car kit is not told apart). */
enum class RouteType { EARPIECE, SPEAKER, WIRED, BLUETOOTH, STREAMING }

/** One audio output: the store's key for it, its kind and its name (a Bluetooth device's own). */
data class AudioRoute(val key: String, val type: RouteType, val name: String)

/**
 * The call's audio outputs (SPEC §13.4): with two (the earpiece and the speaker) the tile is the
 * Speaker toggle; with three or more it shows the active route and opens a menu.
 */
data class AudioState(val routes: List<AudioRoute> = emptyList(), val current: AudioRoute? = null) {
    val menu: Boolean get() = routes.size >= 3

    /** The tile is on whenever the sound isn't in the earpiece. */
    val checked: Boolean get() = current != null && current.type != RouteType.EARPIECE

    val speaker: Boolean get() = current?.type == RouteType.SPEAKER

    /** What the Speaker toggle switches to: the speaker, or back from it to the earpiece (else the first other route). */
    fun toggleTarget(): AudioRoute? = if (speaker) {
        routes.firstOrNull { it.type == RouteType.EARPIECE } ?: routes.firstOrNull { it.type != RouteType.SPEAKER }
    } else {
        routes.firstOrNull { it.type == RouteType.SPEAKER }
    }
}
