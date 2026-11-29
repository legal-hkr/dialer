package sh.hnet.dialer.ui.calls

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.CallOutcome
import sh.hnet.dialer.calls.Calling
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.model.BookContact
import sh.hnet.dialer.model.DialAction
import sh.hnet.dialer.model.DialString
import sh.hnet.dialer.model.NumberInput
import sh.hnet.dialer.model.PhoneBook
import sh.hnet.dialer.model.PhoneEntry
import sh.hnet.dialer.model.SimChoice
import sh.hnet.dialer.model.SimPick
import sh.hnet.dialer.phone.SimState
import sh.hnet.dialer.ui.people.typeLabel

/** What the call host has to do for the model: things only a screen can (ask, show). */
sealed interface CallEvent {
    /** A code went out; the system answers it. */
    data object CodeSent : CallEvent

    /** The Phone permissions are needed; what waits for them is kept in the model, so a recreated screen still finds it. */
    data object AskPhone : CallEvent

    /** Long press on 1 with no voicemail number set. */
    data object NoVoicemailNumber : CallEvent

    /** Nothing could take an emergency number (no phone app at all): said, never silent. */
    data object EmergencyNotPlaced : CallEvent

    /** A system page the phone doesn't have. */
    data object PageMissing : CallEvent

    /** A number or code nothing could take (a device without calling, no system dialer for a code). */
    data object CallFailed : CallEvent
}

/**
 * "Call with" (SPEC §10.2): a call waiting for its SIM – the number, the contact it belongs to (whose
 * choice can be remembered), the line under the title, and whether it came from the keypad.
 */
data class SimRequest(val number: String, val lookupKey: String?, val target: String, val fromKeypad: Boolean, val sims: SimState)

/**
 * Calls from anywhere in the app (the keypad, the lists, search, the person page), one per activity:
 * the action, the Phone permissions it may wait for, and what is said when it can't be done. A call
 * from the keypad clears the keypad's number once it went out.
 */
class CallViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as DialerApplication
    val calling = Calling(application)

    private val events = Channel<CallEvent>(Channel.BUFFERED)

    private val _simRequest = MutableStateFlow<SimRequest?>(null)

    /** A call waiting for the "Call with" sheet; null while none. */
    val simRequest: StateFlow<SimRequest?> = _simRequest
    val eventFlow: Flow<CallEvent> = events.receiveAsFlow()

    /** What waits for the Phone permissions: an action, or (null with [pendingVoicemail]) the voicemail call. */
    private var pending: DialAction? = null
    private var pendingFromKeypad = false

    /** A call waiting for the SIM memory's first read. */
    private var deciding = false

    /** The SIM chosen for the waiting action (the menu, the sheet); null: chosen again once it may call. */
    private var pendingSim: String? = null
    private var pendingLookupKey: String? = null
    private var pendingVoicemail = false

    /**
     * Calls [number] (a contact's, a search's): an emergency number, a code or a number as the keypad
     * would. [fromKeypad] for a T9 match: the keypad's digits clear once it went out, as after Call.
     * [lookupKey]: the contact the screen called it for, whose SIM is used and remembered (two contacts may share a number).
     */
    fun call(number: String, fromKeypad: Boolean = false, lookupKey: String? = null) {
        // A SIP address (a call of a SIP account in the history) is called as it is: its letters aren't a vanity number's
        val action = if (Calling.isSipAddress(number)) DialAction.Number(number.trim()) else DialString.onCall(NumberInput.ofStored(number).text, calling::isEmergency) ?: return
        perform(action, fromKeypad, lookupKey = lookupKey)
    }

    /**
     * The permission dialog was dropped without an answer (another request was showing, or the
     * activity went away under it): nothing waits any more, so the next call asks again instead of
     * waiting for an answer that never comes.
     */
    fun permissionDropped() {
        pending = null
        pendingSim = null
        pendingLookupKey = null
        pendingFromKeypad = false
        pendingVoicemail = false
    }

    /**
     * After the permission dialog. Granted: the waiting action once more, and if Telecom still refuses
     * (the permission's app-op turned off), the system dialer gets it instead of a second question.
     * Refused: the system dialer with the number, as far as an app without the permission gets.
     */
    fun afterPhonePermission(granted: Boolean) {
        val action = pending
        val sim = pendingSim
        val lookupKey = pendingLookupKey
        val fromKeypad = pendingFromKeypad
        val voicemail = pendingVoicemail
        pending = null
        pendingSim = null
        pendingLookupKey = null
        pendingFromKeypad = false
        pendingVoicemail = false
        if (voicemail) {
            if (calling.canCallVoicemail()) callVoicemail()
            return
        }
        if (action == null) return
        // The SIM chosen before the question (the menu, the sheet) stays the call's
        if (granted && (if (sim != null) withAccount(action, sim, app.sims.current(), fromKeypad, asked = true) else perform(action, fromKeypad, asked = true, lookupKey = lookupKey))) return
        handOver(action, fromKeypad)
    }

    /** True when the action was taken care of; false when it still waits for the Phone permissions. */
    fun perform(action: DialAction, fromKeypad: Boolean, asked: Boolean = false, lookupKey: String? = null): Boolean {
        // Two SIMs or more (LOGIKA §5): the remembered, the default, or the sheet; never for emergency numbers or codes, nor a SIP address (Telecom picks its account)
        if (action is DialAction.Number && !Calling.isSipAddress(action.number) && calling.canCall()) {
            val sims = app.sims.current()
            if (sims.accounts.size > 1) return withSim(action.number, sims, fromKeypad, asked, lookupKey)
        }
        return outcome(calling.perform(action), action, null, fromKeypad, asked, lookupKey)
    }

    /** What an attempt came to; false when it still waits for the Phone permissions after they were asked ([asked]). */
    private fun outcome(outcome: CallOutcome, action: DialAction, simKey: String?, fromKeypad: Boolean, asked: Boolean, lookupKey: String? = null): Boolean {
        when (outcome) {
            CallOutcome.PLACED, CallOutcome.HANDED_OVER -> if (fromKeypad) clearKeypad()
            CallOutcome.CODE_SENT -> {
                if (fromKeypad) clearKeypad()
                events.trySend(CallEvent.CodeSent)
            }
            CallOutcome.NEEDS_PERMISSION -> {
                if (asked) return false
                // Granted but refused all the same (its app-op off): the system dialer, never a second question in a loop
                if (calling.canCall()) {
                    handOver(action, fromKeypad)
                    return true
                }
                // One question at a time: a second tap while the dialog is up waits for its answer
                if (pending != null || pendingVoicemail) return true
                pending = action
                pendingSim = simKey
                pendingLookupKey = lookupKey
                pendingFromKeypad = fromKeypad
                events.trySend(CallEvent.AskPhone)
            }
            CallOutcome.FAILED -> events.trySend(
                when (action) {
                    is DialAction.Emergency -> CallEvent.EmergencyNotPlaced
                    DialAction.DeviceInfo, DialAction.Regulatory -> CallEvent.PageMissing
                    else -> CallEvent.CallFailed
                },
            )
        }
        return true
    }

    private fun handOver(action: DialAction, fromKeypad: Boolean) {
        val number = when (action) {
            is DialAction.Number -> action.number
            is DialAction.Code -> action.code
            is DialAction.PinCode -> action.code
            else -> return
        }
        if (calling.handOver(number) == CallOutcome.HANDED_OVER && fromKeypad) clearKeypad()
    }

    /** The SIM for [number] chosen at once from what was read (no wait between the tap and the call, so a second tap finds the keypad cleared). */
    private fun withSim(number: String, sims: SimState, fromKeypad: Boolean, asked: Boolean, given: String? = null): Boolean {
        // The contact the screen called for, else whoever the number belongs to
        val owner = given?.let { ownerByKey(it, number) } ?: ownerOf(number)
        val lookupKey = given ?: owner?.first?.row?.lookupKey
        val memory = app.simMemory.state.value
        if (lookupKey != null && memory == null) {
            // The memory not read yet (a call right after the start): waited for once, other taps meanwhile ignored
            if (deciding) return true
            deciding = true
            viewModelScope.launch {
                app.simMemory.all.first()
                deciding = false
                if (!withSim(number, sims, fromKeypad, asked, given)) handOver(DialAction.Number(number), fromKeypad)
            }
            return true
        }
        val remembered = lookupKey?.let { memory?.get(it) }
        return when (val pick = SimChoice.pick(sims.accounts, remembered, sims.defaultKey)) {
            is SimPick.Account -> withAccount(DialAction.Number(number), pick.key, sims, fromKeypad, asked)
            SimPick.Only -> withAccount(DialAction.Number(number), null, sims, fromKeypad, asked)
            SimPick.Ask -> {
                _simRequest.value = SimRequest(number, lookupKey, target(number, owner), fromKeypad, sims)
                true
            }
        }
    }

    private fun withAccount(action: DialAction, key: String?, sims: SimState, fromKeypad: Boolean, asked: Boolean): Boolean =
        outcome(calling.performWith(action, key?.let { sims.handles[it] }), action, key, fromKeypad, asked)

    /** The contact known by [lookupKey] with its entry for [number], from the contacts read so far. */
    private fun ownerByKey(lookupKey: String, number: String): Pair<BookContact, PhoneEntry>? {
        val contact = (app.contactBook.state.value as? BookState.Ready)?.contacts?.firstOrNull { it.row.lookupKey == lookupKey } ?: return null
        val phone = contact.phones.firstOrNull { PhoneBook.same(it.number, number) } ?: contact.phones.firstOrNull { it.number == number } ?: return null
        return contact to phone
    }

    /** The contact [number] belongs to, from the contacts read so far. */
    private fun ownerOf(number: String): Pair<BookContact, PhoneEntry>? =
        (app.contactBook.state.value as? BookState.Ready)?.let { PhoneBook.owner(it.contacts, number) }

    /** The sheet's line: "Anna Nowak, komórka +48 601 234 567", or the number alone. */
    private fun target(number: String, owner: Pair<BookContact, PhoneEntry>?): String {
        val shown = app.contactSource.displayNumber(number)
        val (contact, phone) = owner ?: return shown
        val kind = typeLabel(app.resources, phone.type, phone.label).let { if (phone.type != 0) it.lowercase(app.resources.configuration.locales[0]) else it }
        return if (kind.isEmpty()) app.getString(R.string.label_sim_line, contact.row.name, shown) else app.getString(R.string.label_call_with_target, contact.row.name, kind, shown)
    }

    /** A SIM from the call button's menu (SPEC §10.1): this call only, the memory unchanged; a code goes to that SIM too. */
    fun callWith(number: String, key: String, fromKeypad: Boolean) {
        val action = DialString.onCall(NumberInput.ofStored(number).text, calling::isEmergency) ?: return
        // An emergency number is never the menu's to route
        if (action is DialAction.Number || action is DialAction.Code || action is DialAction.PinCode) {
            withAccount(action, key, app.sims.current(), fromKeypad, asked = false)
        } else {
            perform(action, fromKeypad)
        }
    }

    /** The sheet's choice: called with it, and remembered for the contact when [remember]. */
    fun chooseSim(key: String, remember: Boolean) {
        val request = _simRequest.value ?: return
        _simRequest.value = null
        withAccount(DialAction.Number(request.number), key, request.sims, request.fromKeypad, asked = false)
        val account = request.sims.account(key)
        if (remember && request.lookupKey != null && account != null) viewModelScope.launch { app.simMemory.remember(request.lookupKey, account) }
    }

    /** The sheet closed without a choice: nothing is called. */
    fun dismissSimRequest() {
        _simRequest.value = null
    }

    private fun clearKeypad() {
        app.keypadNumber.value = NumberInput()
    }

    fun callVoicemail() {
        when {
            !calling.canCallVoicemail() -> {
                if (pending != null || pendingVoicemail) return
                pendingVoicemail = true
                events.trySend(CallEvent.AskPhone)
            }
            calling.voicemailNumber() == null -> events.trySend(CallEvent.NoVoicemailNumber)
            else -> calling.callVoicemail()
        }
    }

    /** A system page the phone doesn't have: said in the app's snackbar. */
    fun openPageMissing() {
        events.trySend(CallEvent.PageMissing)
    }

    fun openVoicemailSettings() {
        if (calling.openVoicemailSettings() == CallOutcome.FAILED) events.trySend(CallEvent.PageMissing)
    }

    fun openAirplaneSettings() {
        if (calling.openAirplaneSettings() == CallOutcome.FAILED) events.trySend(CallEvent.PageMissing)
    }

    fun openSystemDialerSettings() {
        if (calling.openSystemDialerSettings() == CallOutcome.FAILED) events.trySend(CallEvent.PageMissing)
    }
}
