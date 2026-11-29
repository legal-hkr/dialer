package sh.hnet.dialer.ui.keypad

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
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
import kotlinx.coroutines.withContext
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.calls.Calling
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.data.HistoryIndex
import sh.hnet.dialer.data.HistoryState
import sh.hnet.dialer.model.BookContact
import sh.hnet.dialer.model.CallKind
import sh.hnet.dialer.model.CallStats
import sh.hnet.dialer.model.DialAction
import sh.hnet.dialer.model.DialString
import sh.hnet.dialer.model.HistoryMatch
import sh.hnet.dialer.model.NumberInput
import sh.hnet.dialer.model.PhoneBook
import sh.hnet.dialer.model.PhoneEntry
import sh.hnet.dialer.model.PhoneNumbers
import sh.hnet.dialer.model.Presentation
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
 * T9's matches (SPEC §5.4): the contacts' first, then the history's numbers no contact has.
 *
 * @param shown The contacts' rows shown, best first (at most three together with [shownHistory])
 * @param shownHistory The history's numbers shown after them, filling what the contacts leave
 * @param total Everything matched, for "All (n)"
 * @param owner The contact whose number is typed whole, for the line under the number ("Anna Nowak, mobile")
 */
data class KeypadMatches(val shown: List<T9Match>, val shownHistory: List<HistoryMatch>, val total: Int, val owner: Pair<BookContact, PhoneEntry>?) {
    val isEmpty: Boolean get() = shown.isEmpty() && shownHistory.isEmpty()

    companion object {
        val NONE = KeypadMatches(emptyList(), emptyList(), 0, null)
    }
}

/** The typed [text]'s emergency answer and place, as [KeypadViewModel.typed] works them out. */
data class TypedInfo(val text: String, val emergency: Boolean, val place: String?)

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

    /** The contacts and the history read together: T9's order and the history's numbers (once per read of either, not per key). */
    private val index = combine(app.contactBook.state, app.history.state) { book, history -> book to history }
        .mapLatest { (book, history) ->
            // A help for the order and the history's numbers: whatever goes wrong in it, the rest goes on without it
            try {
                HistoryIndex.of(book, history, System.currentTimeMillis(), app.contactSource.region(), app.resources.configuration.locales[0])
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                HistoryIndex.EMPTY
            }
        }
        .flowOn(Dispatchers.Default)

    /** T9 over the contacts, ordered by how often they were called, then the history's other numbers (SPEC §5.4). */
    val matches: StateFlow<KeypadMatches> = combine(app.keypadNumber.map { it.text }.distinctUntilChanged(), app.contactBook.state, index) { text, book, index -> Triple(text, book, index) }
        .mapLatest { (text, book, index) ->
            // T9 is a help: whatever goes wrong in it for one number, the keypad keeps calling and the next key tries again
            try {
                if (!T9.isQuery(text)) return@mapLatest KeypadMatches.NONE
                val ready = book as? BookState.Ready
                val contacts = ready?.let { T9.find(it.contacts, text, it.countryCode, index.scores) }.orEmpty()
                val history = CallStats.findNumbers(index.unknownNumbers, text, ready?.countryCode)
                val shown = contacts.take(SHOWN)
                KeypadMatches(shown, history.take(SHOWN - shown.size), contacts.size + history.size, ready?.let { PhoneBook.owner(it.contacts, text) })
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                KeypadMatches.NONE
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), KeypadMatches.NONE)

    private val events = Channel<KeypadEvent>(Channel.BUFFERED)
    val eventFlow: Flow<KeypadEvent> = events.receiveAsFlow()

    /** Read on each return to the keypad (a SIM put in, a border crossed), not on each key: a binder call each. */
    private var country: String = calling.country()

    fun refreshCountry() {
        country = calling.country()
    }

    fun format(text: String): String = PhoneNumbers.formatTyped(text, country)

    /**
     * What the line under the number says about the typed text: an emergency number (the platform's
     * answer, a call to Telephony) and an unknown number's place (the geocoder, which reads its data
     * from disk at first use) – worked out off the main thread, a keystroke behind at most. Call asks
     * the platform again itself, so an emergency number is never missed.
     */
    val typed: StateFlow<TypedInfo> = app.keypadNumber.map { it.text }.distinctUntilChanged()
        .mapLatest { text ->
            // As T9: whatever goes wrong for one number, the next key tries again
            try {
                val emergency = isEmergency(text)
                TypedInfo(text, emergency, if (emergency) null else place(text))
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                TypedInfo(text, false, null)
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), TypedInfo("", false, null))

    fun isEmergency(text: String): Boolean = text.isNotEmpty() && calling.isEmergency(text)

    /** The line under an unknown number: its place or country, offline. */
    fun place(text: String): String? = if (text.length < MIN_PLACE_DIGITS) null else PhoneNumbers.place(text, country, Locale.getDefault())

    /** A key: the action to take when the text became a code that acts at once (SPEC §5.6). */
    fun key(key: Char): DialAction? = edit { it.insert(key.toString()) }

    /** Long press on 0 types `+`; long press on 1 (voicemail) is the screen's to pass on. */
    fun plus(): DialAction? = edit { it.plus() }

    fun insert(chars: String): DialAction? = edit { it.insert(chars) }

    /** Paste: a number written alone as it is, else the first number in the text (an address with a phone number in it). */
    suspend fun paste(text: String): DialAction? {
        val region = country
        return insert(withContext(Dispatchers.Default) { PhoneNumbers.pasted(text, region) })
    }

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
        // The last number called, from the history already read (a query of the call log otherwise)
        val last = (app.history.state.value as? HistoryState.Ready)?.calls?.firstOrNull { it.kind == CallKind.OUTGOING && it.presentation == Presentation.ALLOWED }?.number ?: calling.lastDialed()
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
