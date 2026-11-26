package sh.hnet.dialer.ui.keypad

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.calls.Calling
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.model.BookContact
import sh.hnet.dialer.model.DialAction
import sh.hnet.dialer.model.DialString
import sh.hnet.dialer.model.NumberInput
import sh.hnet.dialer.model.PhoneBook
import sh.hnet.dialer.model.PhoneEntry
import sh.hnet.dialer.model.PhoneNumbers
import sh.hnet.dialer.model.T9
import sh.hnet.dialer.model.T9Match
import sh.hnet.dialer.phone.PhoneProblem
import sh.hnet.dialer.phone.PhoneProblems
import sh.hnet.dialer.phone.PhoneStateWatcher

/** What only the keypad screen shows: Call with an empty number and no history to repeat. */
sealed interface KeypadEvent {
    data object TypeNumber : KeypadEvent
}

/**
 * T9 for the typed text (SPEC §5.4).
 *
 * @param shown The best matches the keypad shows, best first
 * @param total How many there are, for "All (n)"
 * @param owner The contact whose number is typed whole, for the line under the number ("Anna Nowak, mobile")
 */
data class KeypadMatches(val shown: List<T9Match>, val total: Int, val owner: Pair<BookContact, PhoneEntry>?) {
    companion object {
        val NONE = KeypadMatches(emptyList(), 0, null)
    }
}

/**
 * The keypad (SPEC §5): the number kept by the app, what it reads as, its T9 matches, the phone's
 * state. What Call does is the app's [sh.hnet.dialer.ui.calls.CallViewModel]'s: the edits that act
 * at once (a device or secret code typed whole) and Call return the action for it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KeypadViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as DialerApplication
    private val calling = Calling(application)

    val input: StateFlow<NumberInput> = app.keypadNumber

    /** The phone's problem card, if any (SPEC §11). */
    val problem: StateFlow<PhoneProblem?> = PhoneStateWatcher(application).signals()
        .map { signals -> signals?.let(PhoneProblems::of) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), null)

    /** T9 over the contacts (SPEC §5.4); none without access to them. History numbers come with stage 3. */
    val matches: StateFlow<KeypadMatches> = combine(app.keypadNumber.map { it.text }.distinctUntilChanged(), app.contactBook.state) { text, book -> text to book }
        .mapLatest { (text, book) ->
            if (book !is BookState.Ready || !T9.isQuery(text)) return@mapLatest KeypadMatches.NONE
            val all = T9.find(book.contacts, text, book.countryCode)
            KeypadMatches(all.take(SHOWN), all.size, PhoneBook.owner(book.contacts, text))
        }
        .flowOn(Dispatchers.Default)
        // T9 is a help: whatever goes wrong in it, the keypad keeps calling
        .catch { emit(KeypadMatches.NONE) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), KeypadMatches.NONE)

    private val events = Channel<KeypadEvent>(Channel.BUFFERED)
    val eventFlow: Flow<KeypadEvent> = events.receiveAsFlow()

    /** Read on each return to the keypad (a SIM put in, a border crossed), not on each key: a binder call each. */
    private var country: String = calling.country()

    fun refreshCountry() {
        country = calling.country()
    }

    fun format(text: String): String = PhoneNumbers.formatTyped(text, country)

    fun isEmergency(text: String): Boolean = text.isNotEmpty() && calling.isEmergency(text)

    /** The line under an unknown number: its place or country, offline. */
    fun place(text: String): String? = if (text.length < MIN_PLACE_DIGITS) null else PhoneNumbers.place(text, country, Locale.getDefault())

    /** A key: the action to take when the text became a code that acts at once (SPEC §5.6). */
    fun key(key: Char): DialAction? = edit { it.insert(key.toString()) }

    /** Long press on 0 types `+`; long press on 1 (voicemail) is the screen's to pass on. */
    fun plus(): DialAction? = edit { it.plus() }

    fun insert(chars: String): DialAction? = edit { it.insert(chars) }

    fun backspace(): DialAction? = edit { it.backspace() }

    fun clear() = app.keypadNumber.update { it.clear() }

    fun placeCursor(index: Int) = app.keypadNumber.update { it.placeCursor(index) }

    /** Every edit: a device or secret code acts the moment it is complete (SPEC §5.6), and the field clears. */
    private fun edit(change: (NumberInput) -> NumberInput): DialAction? {
        app.keypadNumber.update(change)
        val typed = DialString.onTyped(app.keypadNumber.value.text) ?: return null
        clear()
        return typed
    }

    /** Call: the action for the typed text; null when there is nothing to call, and the last dialed number fills in (as AOSP), if the history can be read. */
    fun call(): DialAction? {
        val text = input.value.text
        DialString.onCall(text, calling::isEmergency)?.let { return it }
        val last = calling.lastDialed()
        if (last.isNullOrEmpty()) events.trySend(KeypadEvent.TypeNumber) else app.keypadNumber.update { NumberInput.of(last) }
        return null
    }

    private companion object {
        /** The phone's state is followed only while the keypad is seen, and a little after (a rotation, a quick look elsewhere). */
        const val STOP_AFTER_MS = 5_000L

        /** No place is guessed from a few digits: an area code needs at least this many. */
        const val MIN_PLACE_DIGITS = 5

        /** T9 rows over the number (SPEC §5.4). */
        const val SHOWN = 3
    }
}
