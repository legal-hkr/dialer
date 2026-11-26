package sh.hnet.dialer.ui.keypad

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.calls.CallOutcome
import sh.hnet.dialer.calls.Calling
import sh.hnet.dialer.model.DialAction
import sh.hnet.dialer.model.DialString
import sh.hnet.dialer.model.NumberInput
import sh.hnet.dialer.model.PhoneNumbers
import sh.hnet.dialer.phone.PhoneProblem
import sh.hnet.dialer.phone.PhoneProblems
import sh.hnet.dialer.phone.PhoneStateWatcher

/** What the keypad screen has to do for the model: things only a screen can (ask, show). */
sealed interface KeypadEvent {
    /** Call with an empty number and no history to repeat. */
    data object TypeNumber : KeypadEvent

    /** A code went out; the system answers it. */
    data object CodeSent : KeypadEvent

    /** The Phone permissions are needed; what waits for them is kept here, in the model, so a recreated screen still finds it. */
    data object AskPhone : KeypadEvent

    /** Long press on 1 with no voicemail number set. */
    data object NoVoicemailNumber : KeypadEvent

    /** Nothing could take an emergency number (no phone app at all): said, never silent. */
    data object EmergencyNotPlaced : KeypadEvent

    /** A system page the phone doesn't have. */
    data object PageMissing : KeypadEvent

    /** A number or code nothing could take (a device without calling, no system dialer for a code). */
    data object CallFailed : KeypadEvent
}

/** The keypad (SPEC §5): the number kept by the app, what it reads as, the phone's state, and what Call does. */
class KeypadViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as DialerApplication
    private val calling = Calling(application)

    val input: StateFlow<NumberInput> = app.keypadNumber

    /** The phone's problem card, if any (SPEC §11). */
    val problem: StateFlow<PhoneProblem?> = PhoneStateWatcher(application).signals()
        .map { signals -> signals?.let(PhoneProblems::of) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), null)

    private val events = Channel<KeypadEvent>(Channel.BUFFERED)
    val eventFlow: Flow<KeypadEvent> = events.receiveAsFlow()

    /** What waits for the Phone permissions: an action, or (null with [pendingVoicemail]) the voicemail call. */
    private var pending: DialAction? = null
    private var pendingVoicemail = false

    /** Read on each return to the keypad (a SIM put in, a border crossed), not on each key: a binder call each. */
    private var country: String = calling.country()

    fun refreshCountry() {
        country = calling.country()
    }

    fun format(text: String): String = PhoneNumbers.formatTyped(text, country)

    fun isEmergency(text: String): Boolean = text.isNotEmpty() && calling.isEmergency(text)

    /** The line under an unknown number: its place or country, offline. */
    fun place(text: String): String? = if (text.length < MIN_PLACE_DIGITS) null else PhoneNumbers.place(text, country, Locale.getDefault())

    fun key(key: Char) = edit { it.insert(key.toString()) }

    /** Long press: 0 types `+`, 1 calls voicemail. */
    fun longKey(key: Char) {
        when (key) {
            '0' -> edit { it.plus() }
            '1' -> callVoicemail()
        }
    }

    fun insert(chars: String) = edit { it.insert(chars) }

    fun backspace() = edit { it.backspace() }

    fun clear() = app.keypadNumber.update { it.clear() }

    fun placeCursor(index: Int) = app.keypadNumber.update { it.placeCursor(index) }

    /** Every edit: a device or secret code acts the moment it is complete (SPEC §5.6), and the field clears. */
    private fun edit(change: (NumberInput) -> NumberInput) {
        app.keypadNumber.update(change)
        val typed = DialString.onTyped(app.keypadNumber.value.text) ?: return
        clear()
        perform(typed)
    }

    fun call() {
        val text = input.value.text
        val action = DialString.onCall(text, calling::isEmergency)
        if (action == null) {
            // Empty: the last dialed number fills in (as AOSP), if the history can be read
            val last = calling.lastDialed()
            if (last.isNullOrEmpty()) events.trySend(KeypadEvent.TypeNumber) else app.keypadNumber.update { NumberInput.of(last) }
            return
        }
        perform(action)
    }

    /**
     * After the permission dialog. Granted: the waiting action once more, and if Telecom still refuses
     * (the permission's app-op turned off), the system dialer gets it instead of a second question.
     * Refused: the system dialer with the number, as far as an app without the permission gets.
     */
    fun afterPhonePermission(granted: Boolean) {
        val action = pending
        val voicemail = pendingVoicemail
        pending = null
        pendingVoicemail = false
        if (voicemail) {
            if (calling.canCallVoicemail()) callVoicemail()
            return
        }
        if (action == null) return
        if (granted && perform(action, asked = true)) return
        val number = when (action) {
            is DialAction.Number -> action.number
            is DialAction.Code -> action.code
            is DialAction.PinCode -> action.code
            else -> return
        }
        if (calling.handOver(number) == CallOutcome.HANDED_OVER) clear()
    }

    /** True when the action was taken care of; false when it still waits for the Phone permissions. */
    private fun perform(action: DialAction, asked: Boolean = false): Boolean {
        when (calling.perform(action)) {
            CallOutcome.PLACED, CallOutcome.HANDED_OVER -> clear()
            CallOutcome.CODE_SENT -> {
                clear()
                events.trySend(KeypadEvent.CodeSent)
            }
            CallOutcome.NEEDS_PERMISSION -> {
                if (asked) return false
                // One question at a time: a second tap while the dialog is up waits for its answer
                if (pending != null || pendingVoicemail) return true
                pending = action
                events.trySend(KeypadEvent.AskPhone)
            }
            CallOutcome.FAILED -> events.trySend(
                when (action) {
                    is DialAction.Emergency -> KeypadEvent.EmergencyNotPlaced
                    DialAction.DeviceInfo, DialAction.Regulatory -> KeypadEvent.PageMissing
                    else -> KeypadEvent.CallFailed
                },
            )
        }
        return true
    }

    fun callVoicemail() {
        when {
            !calling.canCallVoicemail() -> {
                if (pending != null || pendingVoicemail) return
                pendingVoicemail = true
                events.trySend(KeypadEvent.AskPhone)
            }
            calling.voicemailNumber() == null -> events.trySend(KeypadEvent.NoVoicemailNumber)
            else -> calling.callVoicemail()
        }
    }

    fun openVoicemailSettings() {
        if (calling.openVoicemailSettings() == CallOutcome.FAILED) events.trySend(KeypadEvent.PageMissing)
    }

    fun openAirplaneSettings() {
        if (calling.openAirplaneSettings() == CallOutcome.FAILED) events.trySend(KeypadEvent.PageMissing)
    }

    private companion object {
        /** The phone's state is followed only while the keypad is seen, and a little after (a rotation, a quick look elsewhere). */
        const val STOP_AFTER_MS = 5_000L

        /** No place is guessed from a few digits: an area code needs at least this many. */
        const val MIN_PLACE_DIGITS = 5
    }
}
