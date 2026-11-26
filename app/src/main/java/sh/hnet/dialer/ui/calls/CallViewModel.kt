package sh.hnet.dialer.ui.calls

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.calls.CallOutcome
import sh.hnet.dialer.calls.Calling
import sh.hnet.dialer.model.DialAction
import sh.hnet.dialer.model.DialString
import sh.hnet.dialer.model.NumberInput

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
 * Calls from anywhere in the app (the keypad, the lists, search, the person page), one per activity:
 * the action, the Phone permissions it may wait for, and what is said when it can't be done. A call
 * from the keypad clears the keypad's number once it went out.
 */
class CallViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as DialerApplication
    val calling = Calling(application)

    private val events = Channel<CallEvent>(Channel.BUFFERED)
    val eventFlow: Flow<CallEvent> = events.receiveAsFlow()

    /** What waits for the Phone permissions: an action, or (null with [pendingVoicemail]) the voicemail call. */
    private var pending: DialAction? = null
    private var pendingFromKeypad = false
    private var pendingVoicemail = false

    /**
     * Calls [number] (a contact's, a search's): an emergency number, a code or a number as the keypad
     * would. [fromKeypad] for a T9 match: the keypad's digits clear once it went out, as after Call.
     */
    fun call(number: String, fromKeypad: Boolean = false) {
        val text = NumberInput.ofStored(number).text
        val action = DialString.onCall(text, calling::isEmergency) ?: return
        perform(action, fromKeypad)
    }

    /**
     * The permission dialog was dropped without an answer (another request was showing, or the
     * activity went away under it): nothing waits any more, so the next call asks again instead of
     * waiting for an answer that never comes.
     */
    fun permissionDropped() {
        pending = null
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
        val fromKeypad = pendingFromKeypad
        val voicemail = pendingVoicemail
        pending = null
        pendingFromKeypad = false
        pendingVoicemail = false
        if (voicemail) {
            if (calling.canCallVoicemail()) callVoicemail()
            return
        }
        if (action == null) return
        if (granted && perform(action, fromKeypad, asked = true)) return
        val number = when (action) {
            is DialAction.Number -> action.number
            is DialAction.Code -> action.code
            is DialAction.PinCode -> action.code
            else -> return
        }
        if (calling.handOver(number) == CallOutcome.HANDED_OVER && fromKeypad) clearKeypad()
    }

    /** True when the action was taken care of; false when it still waits for the Phone permissions. */
    fun perform(action: DialAction, fromKeypad: Boolean, asked: Boolean = false): Boolean {
        when (calling.perform(action)) {
            CallOutcome.PLACED, CallOutcome.HANDED_OVER -> if (fromKeypad) clearKeypad()
            CallOutcome.CODE_SENT -> {
                if (fromKeypad) clearKeypad()
                events.trySend(CallEvent.CodeSent)
            }
            CallOutcome.NEEDS_PERMISSION -> {
                if (asked) return false
                // One question at a time: a second tap while the dialog is up waits for its answer
                if (pending != null || pendingVoicemail) return true
                pending = action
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
