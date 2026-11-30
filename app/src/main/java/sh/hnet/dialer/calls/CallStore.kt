package sh.hnet.dialer.calls

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.OutcomeReceiver
import android.os.SystemClock
import android.telecom.Call
import android.telecom.CallEndpoint
import android.telecom.CallEndpointException
import android.telecom.Connection
import android.telecom.InCallService
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.PhoneAccountSuggestion
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.telephony.CarrierConfigManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.compose.runtime.mutableStateMapOf
import java.io.IOException
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.model.AudioRoute
import sh.hnet.dialer.model.AudioState
import sh.hnet.dialer.model.CallModel
import sh.hnet.dialer.model.CallPhase
import sh.hnet.dialer.model.EndReason
import sh.hnet.dialer.model.Presentation
import sh.hnet.dialer.model.RouteType
import sh.hnet.dialer.model.RttTranscript
import sh.hnet.dialer.model.SimAccount
import sh.hnet.dialer.phone.SimAccounts

/**
 * The calls as the app sees them (LOGIKA §6.1), one for the process: what [DialerInCallService] hears
 * from Telecom, turned into [CallModel]s for the in-call screen, the call bar and the notification,
 * and the commands they give back. A call that ended stays (as ended) until its screen is done with
 * it ([dismiss]). Everything runs on the main thread.
 */
class CallStore(private val app: DialerApplication) {

    /**
     * @param calls The live calls in the order they came, then the ended ones still shown
     * @param canAddCall Telecom allows another call now (Add call)
     * @param silenced Ringing calls whose ringer the user silenced (a volume key): the incoming screen stops moving
     */
    data class Snapshot(
        val calls: List<CallModel> = emptyList(),
        val audio: AudioState = AudioState(),
        val muted: Boolean = false,
        val canAddCall: Boolean = false,
        val silenced: Set<Long> = emptySet(),
    ) {
        val live: List<CallModel> get() = calls.filter { it.live }
    }

    /** A failed call whose card closed by itself (SPEC §10.3): the app's snackbar offers it again, if the user is in the app; [account] for Call again. */
    data class FailureNotice(val call: CallModel, val at: Long, val account: PhoneAccountHandle?)

    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state.asStateFlow()

    val failure = MutableStateFlow<FailureNotice?>(null)

    /** The in-call screen is in front of the user: a ringing call then needs no heads-up (SPEC §12.2). */
    val screenShown = MutableStateFlow(false)

    private var service: InCallService? = null
    private var nextId = 1L
    private val ids = IdentityHashMap<Call, Long>()
    private val live = LinkedHashMap<Long, Call>()
    private val ended = LinkedHashMap<Long, CallModel>()
    private val emergency = HashMap<Long, Boolean>()
    private val endedAt = HashMap<Long, Long>()
    private val accounts = HashMap<Long, PhoneAccountHandle>()
    private val hdShown = HashMap<PhoneAccountHandle, Boolean>()
    private var endpoints = emptyMap<String, CallEndpoint>()
    private var audio = AudioState()
    private var muted = false
    private var canAddCall = false
    private val silenced = HashSet<Long>()

    /** End and answer (SPEC §14.1): the call to answer once the call being ended is gone, by the call being ended. */
    private var answerAfter: Pair<Long, Long>? = null

    /** Ringing calls End and answer is answering, since when (elapsed time): the screen shows them as the call they are becoming, never the ringing screen again while the other call ends and Telecom answers. */
    private val answering = HashMap<Long, Long>()

    /** Each call's last Telecom state before it began to end: a call that ends held under another isn't the screen's. */
    private val lastStates = HashMap<Long, Int>()

    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) = changed(call)
        override fun onDetailsChanged(call: Call, details: Call.Details) = changed(call)
        override fun onCannedTextResponsesLoaded(call: Call, cannedTextResponses: List<String>) = changed(call)

        // Merging and splitting: who is whose participant, and what can be merged
        override fun onParentChanged(call: Call, parent: Call?) = changed(call)
        override fun onChildrenChanged(call: Call, children: List<Call>) = changed(call)
        override fun onConferenceableCallsChanged(call: Call, conferenceableCalls: List<Call>) = changed(call)

        // A merge under way and its end (the network's word, as AOSP's dialer reads it): Merge and Swap wait meanwhile
        override fun onConnectionEvent(call: Call, event: String, extras: Bundle?) {
            val id = ids[call] ?: return
            when (event) {
                Connection.EVENT_MERGE_START -> merging += id
                Connection.EVENT_MERGE_COMPLETE, Connection.EVENT_CALL_MERGE_FAILED -> merging -= id
                else -> return
            }
            publish()
        }

        // A wait (`;`) in the number: the rest goes only once the user agrees (the screen asks)
        override fun onPostDialWait(call: Call, remainingPostDialSequence: String) {
            val id = ids[call] ?: return
            waitingTones[id] = remainingPostDialSequence
            publish()
        }

        // RTT (LOGIKA §20): on or off, the other side asking for it, our ask turned down
        override fun onRttStatusChanged(call: Call, enabled: Boolean, rttCall: Call.RttCall?) {
            val id = ids[call] ?: return
            if (rttAsked.remove(id)) main.removeCallbacksAndMessages(rttAskToken(id))
            if (enabled) rttRequests.remove(id)
            changed(call)
        }

        override fun onRttRequest(call: Call, id: Int) {
            val key = ids[call] ?: return
            rttRequests[key] = id
            publish()
        }

        // Only an ask of ours: Telecom passes on any failure the network reports (also of a call started with RTT)
        override fun onRttInitiationFailure(call: Call, reason: Int) {
            val id = ids[call] ?: return
            if (!rttAsked.remove(id)) return
            main.removeCallbacksAndMessages(rttAskToken(id))
            rttFailed.tryEmit(id)
            publish()
        }
    }

    /** RTT conversations of the calls, in memory for the call only (LOGIKA §20.4, D15). */
    private val _rtt = MutableStateFlow<Map<Long, RttTranscript>>(emptyMap())
    val rtt: StateFlow<Map<Long, RttTranscript>> = _rtt.asStateFlow()

    /** A call whose RTT our ask didn't bring (the screen says so, LOGIKA §20.2). */
    val rttFailed = MutableSharedFlow<Long>(extraBufferCapacity = 4)

    /** Our asks for RTT waiting for the other side. */
    private val rttAsked = HashSet<Long>()

    /** The other side's asks for RTT, by call: Telecom's id to answer with. */
    private val rttRequests = HashMap<Long, Int>()

    /** What each call's account allows of RTT, read as the call changes (Telephony changes it with the network). */
    private val rttAccounts = HashMap<Long, RttAccount>()

    /** [upgrade]: RTT can be asked for; [toVoice]: Back to voice; read for [handle] in [state] (read again when either changes). */
    private data class RttAccount(val handle: PhoneAccountHandle? = null, val state: Int = -1, val upgrade: Boolean = false, val toVoice: Boolean = false)

    /** The RTT stream each RTT call is read from (a new one each time RTT starts again), with its reader. */
    private val rttStreams = HashMap<Long, RttReader>()

    /**
     * Reads one RTT stream: polled on [rttReading], never a blocking `read` – the framework closes the
     * stream on the main thread when RTT stops, and a read blocked on it would hold that close (an ANR;
     * AOSP's dialer polls too). [on] off: the stream is done with.
     */
    private class RttReader(val stream: Call.RttCall) {
        @Volatile
        var on = true
    }

    /** Where the RTT streams are polled. */
    private val rttReading by lazy { Handler(HandlerThread("rtt-read").apply { start() }.looper) }

    /** Writes to the RTT streams, in order and off the main thread (a pipe may block). */
    private val rttWriter = Executors.newSingleThreadExecutor()

    private val waitingTones = HashMap<Long, String>()

    /** Calls that were a conference's participants (their end is the conference's, not the screen's), with the conference they were in last. */
    private val participants = HashMap<Long, Long>()

    /** Calls a merge is under way with. */
    private val merging = HashSet<Long>()

    /** The accounts Telecom offers a call waiting for its SIM. */
    private val suggested = HashMap<Long, List<PhoneAccountHandle>>()

    /** The tones sent in each call (SPEC §13.5): shown again when the keypad comes back, for the whole call, also after the screen was recreated. */
    val sentTones = mutableStateMapOf<Long, String>()

    /** Calls declined with a message: one message each. */
    private val declinedWithMessage = HashSet<Long>()

    /** Calls placed to voicemail: named so after Telephony gives them the number. */
    private val voicemailCalls = HashSet<Long>()

    /** Calls whose SIM was chosen, until Telecom leaves the wait. */
    private val selected = HashSet<Long>()

    /** A call's offered SIMs with Telecom's own names, for a sheet the app's account list can't fill (no phone permission, not read yet). */
    fun suggestedSims(id: Long): List<SimAccount> = suggested[id].orEmpty().map { handle ->
        val name = runCatching { service?.getSystemService(TelecomManager::class.java)?.getPhoneAccount(handle)?.label?.toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: handle.id
        SimAccount(SimAccounts.keyOf(handle), name, null, esim = false, number = null, enabled = true)
    }

    /** When each conference came to be (first seen as one): its time runs from the merge (SPEC §14.3), not from its host call's start. */
    private val conferenceSince = HashMap<Long, Long>()

    /** Calls seen active before they were conferences (one the other side made a conference of). */
    private val plainCalls = HashSet<Long>()

    /** Participants Telecom added before naming their conference, since when (elapsed time). */
    private val provisionalSince = HashMap<Long, Long>()

    fun attach(service: InCallService) {
        this.service = service
    }

    /**
     * Telecom unbinds when no call is left, or when it hands the calls to another in-call screen (the
     * system dialer for an emergency call, LOGIKA §6.7; a car): nothing live is ours any more, and
     * nothing of the audio, mute or account state may carry over to the next binding (Telecom doesn't
     * repeat the mute state when it binds).
     */
    fun detach(service: InCallService) {
        if (this.service !== service) return
        this.service = null
        for ((id, call) in live) {
            call.unregisterCallback(callback)
            emergency.remove(id)
            endedAt.remove(id)
            accounts.remove(id)
            waitingTones.remove(id)
            // The conversation goes with the calls (D15): no stream is read on, no ask times out later
            rttStreams.remove(id)?.on = false
            main.removeCallbacksAndMessages(rttAskToken(id))
            if (id in _rtt.value) _rtt.value -= id
        }
        rttAsked.clear()
        rttRequests.clear()
        rttAskTokens.clear()
        rttAccounts.clear()
        answering.clear()
        lastStates.clear()
        live.clear()
        ids.clear()
        participants.clear()
        merging.clear()
        suggested.clear()
        selected.clear()
        sentTones.clear()
        voicemailCalls.clear()
        declinedWithMessage.clear()
        conferenceSince.clear()
        plainCalls.clear()
        provisionalSince.clear()
        endpoints = emptyMap()
        audio = AudioState()
        muted = false
        canAddCall = false
        silenced.clear()
        answerAfter = null
        publish()
    }

    fun added(call: Call): CallModel {
        val id = nextId++
        ids[call] = id
        live[id] = call
        call.details.accountHandle?.let { accounts[id] = it }
        val number = call.details.handle?.schemeSpecificPart
        val outgoing = call.details.callDirection == Call.Details.DIRECTION_OUTGOING
        emergency[id] = outgoing && !number.isNullOrBlank() && app.calling.isEmergency(number)
        call.registerCallback(callback, main)
        noteState(id, call)
        syncRtt(id, call)
        // The binding hears only changes of it, from Telecom's starting "yes": read, never assumed
        service?.let { canAddCall = it.canAddCall() }
        selectAccountIfAsked(call)
        // The failed call this one calls again leaves the screen in the same update
        replacing?.let {
            replacing = null
            main.removeCallbacks(replaceTimeout)
            forget(it)
        }
        publish()
        return model(id, call)
    }

    fun removed(call: Call) {
        val id = ids.remove(call) ?: return
        call.unregisterCallback(callback)
        live.remove(id)
        waitingTones.remove(id)
        // The conversation ends with the call: nothing of it is kept (D15)
        rttStreams.remove(id)?.on = false
        main.removeCallbacksAndMessages(rttAskToken(id))
        rttAsked.remove(id)
        rttRequests.remove(id)
        rttAskTokens.remove(id)
        if (id in _rtt.value) _rtt.value -= id
        silenced.remove(id)
        answering.remove(id)
        val wasHeld = lastStates.remove(id) == Call.STATE_HOLDING
        answerPending()
        merging.remove(id)
        // A participant leaving a conference is no ended call of the screen, nor is a call merged into one (IMS ends the originals so;
        // DisconnectCause.REASON_IMS_MERGED_SUCCESSFULLY isn't public, its value is)
        // (Telephony may append its own cause: "IMS_MERGED_SUCCESSFULLY, …")
        // Nor is a call that ended while the screen was another's: one going on (a call declined while another goes on, the one End and answer ended), or, for a call that ended held, any other at all – kept, its "Ended" would come back over a call held later. Others are the screen's calls still there (not participants, not already ended)
        val others = live.filter { (other, c) ->
            other !in participants && c.parent == null && c.details.state != Call.STATE_DISCONNECTING && c.details.state != Call.STATE_DISCONNECTED
        }.values
        val notShown = others.any { it.details.state != Call.STATE_HOLDING } || (wasHeld && others.isNotEmpty())
        if (id in participants || call.details.disconnectCause?.reason?.contains(MERGED) == true || notShown) {
            participants.remove(id)
            forget(id)
            emergency.remove(id)
            endedAt.remove(id)
            accounts.remove(id)
            publish()
            return
        }
        // The last word on it: shown as ended until its screen is done (a safety net drops it after a minute)
        val last = model(id, call).let { if (it.phase == CallPhase.DISCONNECTED) it else it.copy(phase = CallPhase.DISCONNECTED, endedAt = System.currentTimeMillis()) }
        ended[id] = last
        val drop = Runnable { dismiss(id) }
        safetyDrops[id] = drop
        main.postDelayed(drop, KEEP_ENDED_MS)
        publish()
    }

    /** The screen is done with an ended call. */
    fun dismiss(id: Long) {
        if (forget(id)) publish()
    }

    private fun forget(id: Long): Boolean {
        suggested.remove(id)
        selected.remove(id)
        sentTones.remove(id)
        voicemailCalls.remove(id)
        declinedWithMessage.remove(id)
        conferenceSince.remove(id)
        // Kept while the ended call shows: its grid doesn't change in its last moments
        rttAccounts.remove(id)
        plainCalls.remove(id)
        provisionalSince.remove(id)
        kept.remove(id)
        if (ended.remove(id) == null) return false
        safetyDrops.remove(id)?.let(main::removeCallbacks)
        emergency.remove(id)
        endedAt.remove(id)
        accounts.remove(id)
        return true
    }

    /** The in-call screen is gone for good: no ended call is left to come back on the next one. */
    fun dismissEnded() {
        var any = false
        for (id in ended.keys.toList()) any = forget(id) || any
        if (any) publish()
    }

    /** The in-call screen went out of sight (Home, the screen off): a failed card kept for reading is dropped by the safety net again, so it can't come back later over another call; its reason then goes to the app's snackbar. */
    fun screenLeft() {
        for (id in kept) {
            if (id !in ended || id in safetyDrops) continue
            val drop = Runnable {
                ended[id]?.let { failure.value = FailureNotice(it, System.currentTimeMillis(), accounts[id]) }
                dismiss(id)
            }
            safetyDrops[id] = drop
            main.postDelayed(drop, KEEP_ENDED_MS)
        }
    }

    /** The in-call screen is back in sight: the cards kept for reading stay again. */
    fun screenBack() {
        for (id in kept) safetyDrops.remove(id)?.let(main::removeCallbacks)
    }

    /** Failed cards the user touched (kept for reading). */
    private val kept = HashSet<Long>()

    /** A failed call's card the user is reading: not dropped by the safety net (Close, Back or Call again end it). */
    fun keepEnded(id: Long) {
        if (id in ended) kept += id
        safetyDrops.remove(id)?.let(main::removeCallbacks)
    }

    /** The safety net's pending drops of ended calls, by call. */
    private val safetyDrops = HashMap<Long, Runnable>()

    fun endpointsChanged(available: List<CallEndpoint>) {
        endpoints = available.associateBy { it.identifier.toString() }
        audio = AudioState(available.map(::route), audio.current?.takeIf { current -> available.any { it.identifier.toString() == current.key } })
        publish()
    }

    fun endpointChanged(endpoint: CallEndpoint) {
        audio = audio.copy(current = route(endpoint))
        publish()
    }

    fun muteChanged(on: Boolean) {
        muted = on
        publish()
    }

    fun canAddCallChanged(can: Boolean) {
        canAddCall = can
        publish()
    }

    private fun changed(call: Call) {
        val id = ids[call] ?: return
        if (call.details.state == Call.STATE_DISCONNECTED) endedAt.putIfAbsent(id, System.currentTimeMillis())
        noteState(id, call)
        selectAccountIfAsked(call)
        // The SIM it went out with, also when chosen on the sheet after it was added (Call again uses it)
        call.details.accountHandle?.let { accounts[id] = it }
        syncRtt(id, call)
        if (call.details.state != Call.STATE_RINGING && call.details.state != Call.STATE_SIMULATED_RINGING) {
            silenced.remove(id)
            answering.remove(id)
        }
        answerPending()
        publish()
    }

    private fun noteState(id: Long, call: Call) {
        val state = call.details.state
        if (state != Call.STATE_DISCONNECTING && state != Call.STATE_DISCONNECTED) lastStates[id] = state
    }

    /**
     * Telecom asks for an account (several SIMs and no default, LOGIKA §5; a call this app didn't place
     * with its SIM: another app's, a code, voicemail): the accounts it suggests wait for the in-call
     * screen's "Call with" sheet. Never with one SIM (the owner's).
     */
    private fun selectAccountIfAsked(call: Call) {
        val id = ids[call] ?: return
        if (call.details.state != Call.STATE_SELECT_PHONE_ACCOUNT) {
            suggested.remove(id)
            selected.remove(id)
            return
        }
        // Chosen: Telecom says so (the account, then CONNECTING) a moment later; the sheet doesn't come back meanwhile
        if (id in suggested || id in selected || call.details.accountHandle != null) return
        val handles = call.details.intentExtras?.getParcelableArrayList(Call.EXTRA_SUGGESTED_PHONE_ACCOUNTS, PhoneAccountSuggestion::class.java)
            ?.map { it.phoneAccountHandle }.orEmpty()
        // Nothing to call with: ended rather than left waiting for a choice nobody can make
        if (handles.isEmpty()) call.disconnect() else suggested[id] = handles
    }

    /** The sheet's choice for a call waiting for its SIM. */
    fun selectSim(id: Long, key: String) {
        val handle = suggested[id]?.firstOrNull { SimAccounts.keyOf(it) == key } ?: return
        suggested.remove(id)
        // Once: Telecom keeps one pending choice for all calls, so a second answer could reach another call's
        if (!selected.add(id)) return
        live[id]?.phoneAccountSelected(handle, false)
        publish()
    }

    private fun publish() {
        val models = live.map { (id, call) -> model(id, call) } + ended.values.filter { it.id !in live }
        _state.value = Snapshot(models, audio, muted, canAddCall, silenced.toSet())
    }

    private fun model(id: Long, call: Call): CallModel {
        val details = call.details
        val incoming = details.callDirection == Call.Details.DIRECTION_INCOMING
        val phase = when (details.state) {
            Call.STATE_DIALING -> CallPhase.DIALING
            Call.STATE_RINGING, Call.STATE_SIMULATED_RINGING -> CallPhase.RINGING
            // A call a screening app is listening to: ringing to the user if it hasn't been answered yet
            Call.STATE_AUDIO_PROCESSING -> if (incoming && details.connectTimeMillis == 0L) CallPhase.RINGING else CallPhase.ACTIVE
            Call.STATE_ACTIVE -> CallPhase.ACTIVE
            Call.STATE_HOLDING -> CallPhase.HOLDING
            Call.STATE_DISCONNECTING -> CallPhase.DISCONNECTING
            Call.STATE_DISCONNECTED -> CallPhase.DISCONNECTED
            else -> CallPhase.CONNECTING
        }
        val presentation = when (details.handlePresentation) {
            TelecomManager.PRESENTATION_RESTRICTED -> Presentation.RESTRICTED
            TelecomManager.PRESENTATION_PAYPHONE -> Presentation.PAYPHONE
            TelecomManager.PRESENTATION_UNKNOWN, TelecomManager.PRESENTATION_UNAVAILABLE -> Presentation.UNKNOWN
            else -> Presentation.ALLOWED
        }
        val cause = details.disconnectCause
        val current = call.parent?.let { ids[it] }
        if (current != null) participants[id] = current
        val ending = details.state == Call.STATE_DISCONNECTING || details.state == Call.STATE_DISCONNECTED
        // A participant goes on alone (a GSM conference falls apart under two, the network splits it): a call of the screen again
        if (current == null && !ending) participants.remove(id)
        // A leaving participant is taken out of its conference before it ends: still its conference's
        val parent = current ?: if (ending) participants[id] else null
        // Telecom adds a participant it already knows before it names its conference (new, then active, then given its parent):
        // not a call of the screen from its first sighting until the parent comes, for a moment at most
        if (current == null && details.state == Call.STATE_NEW && details.can(Call.Details.CAPABILITY_DISCONNECT_FROM_CONFERENCE)) {
            if (provisionalSince.putIfAbsent(id, SystemClock.elapsedRealtime()) == null) main.postDelayed({ publish() }, PROVISIONAL_MS)
        }
        if (current != null) provisionalSince.remove(id)
        val provisional = provisionalSince[id]?.let { SystemClock.elapsedRealtime() - it < PROVISIONAL_MS } == true
        val conference = details.hasProperty(Call.Details.PROPERTY_CONFERENCE)
        // From the merge; a call of ours the other side turned into its conference keeps its own time
        if (conference) conferenceSince.putIfAbsent(id, if (id in plainCalls) details.connectTimeMillis.coerceAtLeast(0) else System.currentTimeMillis())
        if (!conference && details.state == Call.STATE_ACTIVE) plainCalls += id
        // The network's forwarding history, last hop last; an empty list when it didn't say from where
        val forwardedFrom = details.extras?.getStringArrayList(Connection.EXTRA_LAST_FORWARDED_NUMBER)?.asReversed()
        if (details.handle?.scheme == PhoneAccount.SCHEME_VOICEMAIL) voicemailCalls += id
        val rtt = details.hasProperty(Call.Details.PROPERTY_RTT)
        val account = rttAccount(id, call)
        return CallModel(
            id = id,
            voicemail = id in voicemailCalls,
            // Telecom marks a call a screening service silenced with this extra (its Call.setSilentRingingRequested)
            silencedByRule = details.extras?.getBoolean(Call.EXTRA_SILENT_RINGING_REQUESTED) == true,
            canRespondViaText = details.can(Call.Details.CAPABILITY_RESPOND_VIA_TEXT),
            quickResponses = call.cannedTextResponses,
            phase = phase,
            number = details.handle?.schemeSpecificPart,
            presentation = presentation,
            incoming = incoming,
            connectedAt = if (conference) conferenceSince[id] ?: 0 else details.connectTimeMillis.coerceAtLeast(0),
            endedAt = endedAt[id] ?: 0,
            supportsHold = details.can(Call.Details.CAPABILITY_SUPPORT_HOLD),
            canHold = details.can(Call.Details.CAPABILITY_HOLD),
            canMute = details.can(Call.Details.CAPABILITY_MUTE),
            wifi = details.hasProperty(Call.Details.PROPERTY_WIFI),
            account = details.accountHandle?.let(SimAccounts::keyOf),
            hd = details.hasProperty(Call.Details.PROPERTY_HIGH_DEF_AUDIO) && hdShown(details.accountHandle),
            emergency = emergency[id] == true || details.hasProperty(Call.Details.PROPERTY_NETWORK_IDENTIFIED_EMERGENCY_CALL),
            end = if (phase == CallPhase.DISCONNECTED && cause != null) EndReason(cause.code, cause.label?.toString(), cause.description?.toString()) else null,
            waitingTones = if (phase == CallPhase.ACTIVE) waitingTones[id] else null,
            forwarded = incoming && forwardedFrom != null,
            forwardedFrom = forwardedFrom?.firstOrNull { it.isNotBlank() },
            conference = conference,
            parentId = parent,
            provisional = provisional,
            canMerge = call.conferenceableCalls.isNotEmpty() || details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE),
            canManage = details.can(Call.Details.CAPABILITY_MANAGE_CONFERENCE),
            merging = id in merging,
            simChoices = suggested[id]?.map(SimAccounts::keyOf),
            canSeparate = details.can(Call.Details.CAPABILITY_SEPARATE_FROM_CONFERENCE),
            canHangUpParticipant = details.can(Call.Details.CAPABILITY_DISCONNECT_FROM_CONFERENCE),
            canAddParticipant = details.can(Call.Details.CAPABILITY_ADD_PARTICIPANT),
            rtt = rtt,
            // Only a plain call can ask for RTT (not a conference, its participant or an emergency call); the tile works while it goes on
            rttUpgrade = !rtt && !conference && parent == null && emergency[id] != true && account.upgrade,
            rttRequested = id in rttAsked,
            rttRequest = if (phase == CallPhase.ACTIVE && !rtt) rttRequests[id] else null,
            rttDowngrade = account.toVoice,
            answering = phase == CallPhase.RINGING && answering[id]?.let { SystemClock.elapsedRealtime() - it < ANSWER_WAIT_MS } == true,
        )
    }

    /**
     * What the call's account allows of RTT (LOGIKA §20.2), read again only when its account or state
     * changes (Telephony changes an account's RTT with the network; binder calls stay off most updates):
     * asking for RTT in a call going on needs the account's RTT and, on a SIM, its carrier's upgrade
     * (Orange: none); an account without a SIM (the debug build's test account) has only its own word.
     */
    private fun rttAccount(id: Long, call: Call): RttAccount {
        // A call removed (its last word read once more): nothing kept, nothing asked
        if (id !in live) return rttAccounts[id] ?: RttAccount()
        val handle = call.details.accountHandle
        val state = call.details.state
        rttAccounts[id]?.takeIf { it.handle == handle && it.state == state }?.let { return it }
        val read = rttAccountOf(handle).copy(handle = handle, state = state)
        rttAccounts[id] = read
        return read
    }

    private fun rttAccountOf(handle: PhoneAccountHandle?): RttAccount {
        handle ?: return RttAccount()
        return try {
            val account = app.getSystemService(TelecomManager::class.java)?.getPhoneAccount(handle) ?: return RttAccount()
            val rtt = account.hasCapabilities(PhoneAccount.CAPABILITY_RTT)
            // The account says whether RTT may go back to voice from Android 17; before, its carrier does
            val toVoice = if (Build.VERSION.SDK_INT >= 37) account.hasCapabilities(PhoneAccount.CAPABILITY_CHANGE_RTT_CALL_TO_AUDIO_CALL) else rtt && carrierAllowsRtt(handle, CarrierConfigManager.KEY_RTT_DOWNGRADE_SUPPORTED_BOOL)
            RttAccount(upgrade = rtt && carrierAllowsRtt(handle, CarrierConfigManager.KEY_RTT_UPGRADE_SUPPORTED_BOOL), toVoice = toVoice)
        } catch (_: RuntimeException) {
            // No telephony, or a SIM's account without the phone numbers permission: no RTT
            RttAccount()
        }
    }

    /** Whether the carrier of [handle]'s SIM allows [key] (`KEY_RTT_UPGRADE_SUPPORTED_BOOL`, `KEY_RTT_DOWNGRADE_SUPPORTED_BOOL`); an account without a SIM: yes. */
    private fun carrierAllowsRtt(handle: PhoneAccountHandle, key: String): Boolean {
        // Read with the Phone permissions (the dialer role brings them); without them it can't be told: no
        if (app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return false
        val subId = app.getSystemService(TelephonyManager::class.java)?.getSubscriptionId(handle) ?: return false
        if (subId == SubscriptionManager.INVALID_SUBSCRIPTION_ID) return true
        return app.getSystemService(CarrierConfigManager::class.java)?.getConfigForSubId(subId, key)?.getBoolean(key, false) == true
    }

    /**
     * Follows [id]'s RTT: a new stream is read (and our message being typed goes out whole on it); when
     * RTT stops, the conversation ends its open messages and stays, for RTT coming back in the same call.
     * Asks either way end once the call isn't going on or is RTT.
     */
    private fun syncRtt(id: Long, call: Call) {
        val stream = if (call.isRttActive) call.rttCall else null
        if (stream != null || call.details.state != Call.STATE_ACTIVE) {
            rttRequests.remove(id)
            if (rttAsked.remove(id)) main.removeCallbacksAndMessages(rttAskToken(id))
        }
        if (stream == null) {
            rttStreams.remove(id)?.let { reader ->
                reader.on = false
                _rtt.value[id]?.let { _rtt.value += id to it.closed() }
            }
            return
        }
        if (rttStreams[id]?.stream === stream) return
        rttStreams.remove(id)?.on = false
        val reader = RttReader(stream)
        rttStreams[id] = reader
        _rtt.value += id to (_rtt.value[id] ?: RttTranscript())
        flushRtt(id)
        rttReading.post(object : Runnable {
            override fun run() {
                if (!reader.on) return
                val text = try {
                    stream.readImmediately()
                } catch (_: IOException) {
                    // Closed: RTT or the call ended
                    reader.on = false
                    return
                }
                if (!text.isNullOrEmpty()) {
                    main.post {
                        // A stream RTT has since moved on from adds nothing
                        if (rttStreams[id] === reader) _rtt.value[id]?.let { _rtt.value += id to it.received(text) }
                    }
                }
                rttReading.postDelayed(this, RTT_POLL_MS)
            }
        })
    }

    /** The token of [id]'s pending ask timeout. */
    private fun rttAskToken(id: Long): Any = rttAskTokens.getOrPut(id) { Any() }

    private val rttAskTokens = HashMap<Long, Any>()

    /** Asks the other side for RTT (the RTT tile); unanswered after a while, the ask counts as failed. */
    fun askRtt(id: Long) {
        val call = live[id] ?: return
        if (!rttAsked.add(id)) return
        call.sendRttRequest()
        main.postDelayed({
            if (rttAsked.remove(id)) {
                rttFailed.tryEmit(id)
                publish()
            }
        }, rttAskToken(id), RTT_ASK_MS)
        publish()
    }

    /** Answers the other side's ask for RTT. */
    fun answerRtt(id: Long, accept: Boolean) {
        val request = rttRequests.remove(id) ?: return
        live[id]?.respondToRttRequest(request, accept)
        publish()
    }

    /** Back to voice: RTT ends, the call goes on. */
    fun stopRtt(id: Long) = live[id]?.stopRtt()

    /** Our message as its field now holds it: the change goes out at once (LOGIKA §20.3), while there is a stream. */
    fun typeRtt(id: Long, text: String) {
        val typed = _rtt.value[id]?.typed(text) ?: return
        _rtt.value += id to typed
        flushRtt(id)
    }

    /** Enter: our message ends (only while RTT is on: the line end must reach the other side); whether it did. */
    fun enterRtt(id: Long): Boolean {
        if (id !in rttStreams) return false
        val (next, out) = _rtt.value[id]?.entered() ?: return false
        _rtt.value += id to next
        sendRtt(id, out)
        return true
    }

    private fun flushRtt(id: Long) {
        if (id !in rttStreams) return
        val (next, out) = _rtt.value[id]?.flush() ?: return
        _rtt.value += id to next
        sendRtt(id, out)
    }

    private fun sendRtt(id: Long, text: String) {
        if (text.isEmpty()) return
        val stream = rttStreams[id]?.stream ?: return
        rttWriter.execute {
            try {
                stream.write(text)
            } catch (_: IOException) {
                // The stream closed (RTT or the call ended): nothing more goes
            }
        }
    }

    /** Whether the carrier lets the HD mark show (SPEC §13.2: `KEY_DISPLAY_HD_AUDIO_PROPERTY_BOOL`); read once per account. */
    private fun hdShown(account: PhoneAccountHandle?): Boolean {
        account ?: return false
        // Read with the Phone permissions (the dialer role brings them); without them the platform's default, shown
        if (app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return true
        return hdShown.getOrPut(account) {
            try {
                val telephony = app.getSystemService(TelephonyManager::class.java)
                val config = app.getSystemService(CarrierConfigManager::class.java)
                val subId = telephony.getSubscriptionId(account)
                config.getConfigForSubId(subId, CarrierConfigManager.KEY_DISPLAY_HD_AUDIO_PROPERTY_BOOL).getBoolean(CarrierConfigManager.KEY_DISPLAY_HD_AUDIO_PROPERTY_BOOL, true)
            } catch (_: RuntimeException) {
                // No telephony or no permission: the platform's default, shown
                true
            }
        }
    }

    private fun route(endpoint: CallEndpoint): AudioRoute {
        val type = when (endpoint.endpointType) {
            CallEndpoint.TYPE_EARPIECE -> RouteType.EARPIECE
            CallEndpoint.TYPE_SPEAKER -> RouteType.SPEAKER
            CallEndpoint.TYPE_WIRED_HEADSET -> RouteType.WIRED
            CallEndpoint.TYPE_BLUETOOTH -> RouteType.BLUETOOTH
            else -> RouteType.STREAMING
        }
        return AudioRoute(endpoint.identifier.toString(), type, endpoint.endpointName.toString())
    }

    // Commands from the screen, the call bar and the notification

    fun answer(id: Long) = live[id]?.answer(VideoProfile.STATE_AUDIO_ONLY)

    /** Declines [id] as AOSP's dialer does: the plain reject reaches every calling app's onReject(); the one with a reason reaches only those that handle it (a SIM's do, many VoIP ones and the debug RTT account don't, and the call then went on ringing). */
    fun decline(id: Long) = live[id]?.reject(false, null)

    /**
     * Declines [id] with [text], which Telecom sends to the caller itself (SPEC §12.3): once, and only
     * while it rings – Telecom sends the text before it checks the call's state, so an answered call's
     * caller would get it too.
     */
    fun declineWithMessage(id: Long, text: String) {
        val call = live[id]?.takeIf { it.details.state == Call.STATE_RINGING || it.details.state == Call.STATE_SIMULATED_RINGING } ?: return
        if (!declinedWithMessage.add(id)) return
        call.reject(true, text)
    }

    /** The volume key silenced Telecom's ringer: the calls ringing now stop moving on the screen (SPEC §4.4). */
    fun ringerSilenced() {
        for ((id, call) in live) {
            val state = call.details.state
            if (state == Call.STATE_RINGING || state == Call.STATE_SIMULATED_RINGING) silenced += id
        }
        publish()
    }

    /**
     * End and answer (SPEC §14.1, LOGIKA §6.3): [ending] is disconnected, and [ringing] answered once
     * it is gone (answered at once, Telecom would hold it instead).
     */
    fun endAndAnswer(ringing: Long, ending: Long) {
        val call = live[ending]
        if (call == null) {
            answer(ringing)
            return
        }
        answerAfter = ringing to ending
        startAnswering(ringing)
        call.disconnect()
    }

    /** [id] is being answered from now on: shown so until Telecom answers it, or for [ANSWER_WAIT_MS] at most. */
    private fun startAnswering(id: Long) {
        answering[id] = SystemClock.elapsedRealtime()
        main.postDelayed({ publish() }, ANSWER_WAIT_MS)
        publish()
    }

    private fun answerPending() {
        val (ringing, ending) = answerAfter ?: return
        val call = live[ringing]
        if (call == null) {
            answerAfter = null
            return
        }
        val gone = live[ending]?.details?.state.let { it == null || it == Call.STATE_DISCONNECTED }
        if (!gone) return
        answerAfter = null
        // The wait for Telecom's answer starts now
        answering[ringing] = SystemClock.elapsedRealtime()
        main.postDelayed({ publish() }, ANSWER_WAIT_MS)
        call.answer(VideoProfile.STATE_AUDIO_ONLY)
    }

    /** End: a ringing call is declined, any other disconnected. */
    fun end(id: Long) {
        val call = live[id] ?: return
        val ringing = call.details.state == Call.STATE_RINGING || call.details.state == Call.STATE_SIMULATED_RINGING
        // The plain reject, as in decline()
        if (ringing) call.reject(false, null) else call.disconnect()
    }

    /** The waiting tones: sent ([send]) or dropped. */
    fun continueTones(id: Long, send: Boolean) {
        waitingTones.remove(id)
        live[id]?.postDialContinue(send)
        publish()
    }

    /**
     * Swap (SPEC §14.2): the held call comes back and Telecom holds the one going on; a conference that
     * swaps its own sides (the network's) is asked to.
     */
    fun swap(active: Long, held: Long) {
        val call = live[active]
        if (call != null && call.details.can(Call.Details.CAPABILITY_SWAP_CONFERENCE)) call.swapConference() else live[held]?.unhold()
    }

    /** Merge (SPEC §14.2): [id] with the call the network offers to merge it with, else the conference merges its own. */
    fun merge(id: Long) {
        val call = live[id] ?: return
        val other = call.conferenceableCalls.firstOrNull()
        if (other != null) call.conference(other) else if (call.details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)) call.mergeConference()
    }

    /**
     * The network's limit of a conference's participants (SPEC §14.3: Orange's 5), when the carrier
     * enforces one; read with the Phone permissions.
     */
    fun conferenceLimit(id: Long): Int? {
        val account = live[id]?.details?.accountHandle ?: return null
        if (app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return null
        return try {
            val subId = app.getSystemService(TelephonyManager::class.java).getSubscriptionId(account)
            val config = app.getSystemService(CarrierConfigManager::class.java).getConfigForSubId(subId, CarrierConfigManager.KEY_IS_IMS_CONFERENCE_SIZE_ENFORCED_BOOL, CarrierConfigManager.KEY_IMS_CONFERENCE_SIZE_LIMIT_INT)
            config.getInt(CarrierConfigManager.KEY_IMS_CONFERENCE_SIZE_LIMIT_INT, 0).takeIf { it > 0 && config.getBoolean(CarrierConfigManager.KEY_IS_IMS_CONFERENCE_SIZE_ENFORCED_BOOL, false) }
        } catch (_: RuntimeException) {
            null
        }
    }

    /** A participant out of its conference into a call of its own (SPEC §14.3). */
    fun separate(id: Long) {
        // A call of its own from now on: its end is the screen's again
        participants.remove(id)
        live[id]?.splitFromConference()
    }

    /** One participant hung up on, the conference going on (SPEC §14.3). */
    fun hangUpParticipant(id: Long) = live[id]?.disconnect()

    fun hold(id: Long, on: Boolean) {
        val call = live[id] ?: return
        if (on) call.hold() else call.unhold()
    }

    fun dtmfDown(id: Long, key: Char) = live[id]?.playDtmfTone(key)

    fun dtmfUp(id: Long) = live[id]?.stopDtmfTone()

    fun setMuted(on: Boolean) = service?.setMuted(on)

    fun selectRoute(key: String) {
        val endpoint = endpoints[key] ?: return
        service?.requestCallEndpointChange(endpoint, app.mainExecutor, object : OutcomeReceiver<Void, CallEndpointException> {
            override fun onResult(result: Void?) = Unit

            // Refused (the device went away meanwhile): the route stays as Telecom reports it
            override fun onError(error: CallEndpointException) = Unit
        })
    }

    fun toggleSpeaker() {
        audio.toggleTarget()?.let { selectRoute(it.key) }
    }

    /** Call again (SPEC §10.3): the same number with the same SIM. */
    /**
     * Calls again; true when the call went to Telecom. The failed call stays on the screen until the
     * new one arrives and takes its place (or [PLACING_MS] passes), so the screen neither goes blank
     * nor closes in between.
     */
    fun callAgain(call: CallModel, account: PhoneAccountHandle? = accountOf(call.id)): Boolean {
        val number = call.number?.takeIf { it.isNotBlank() } ?: return false
        if (app.calling.placeWith(number, account) != CallOutcome.PLACED) return false
        replacing = call.id
        main.removeCallbacks(replaceTimeout)
        main.postDelayed(replaceTimeout, PLACING_MS)
        return true
    }

    /** The ended call a call placed again will replace on the screen. */
    private var replacing: Long? = null
    private val replaceTimeout = Runnable { replacing?.let { replacing = null; dismiss(it) } }

    /** The SIM a call used, while the store still holds the call. */
    fun accountOf(id: Long): PhoneAccountHandle? = accounts[id]

    private companion object {
        /** An ended call no screen showed is dropped after this long, so an old card doesn't come back over a held call later. */
        const val KEEP_ENDED_MS = 10_000L

        /** How long a participant added without its conference is kept off the screen. */
        const val PROVISIONAL_MS = 1_000L

        /** The disconnect reason of the calls IMS merged into a conference (DisconnectCause.REASON_IMS_MERGED_SUCCESSFULLY, not public). */
        const val MERGED = "IMS_MERGED_SUCCESSFULLY"

        /** How long the screen waits for a call placed again to arrive. */
        const val PLACING_MS = 3_000L

        /** How often an RTT stream is read (AOSP's dialer: 200 ms). */
        const val RTT_POLL_MS = 100L

        /** How long our ask for RTT waits for the other side before it counts as failed. */
        const val RTT_ASK_MS = 30_000L

        /** How long a call End and answer answers shows as being answered, at most, once asked (the call being ended first, then Telecom). */
        const val ANSWER_WAIT_MS = 5_000L
    }
}
