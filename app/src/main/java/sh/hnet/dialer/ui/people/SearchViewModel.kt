package sh.hnet.dialer.ui.people

import android.app.Application
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.data.HistoryIndex
import sh.hnet.dialer.model.CallStats
import sh.hnet.dialer.model.HistoryMatch
import sh.hnet.dialer.model.MatchKind
import sh.hnet.dialer.model.NumberInput
import sh.hnet.dialer.model.Search
import sh.hnet.dialer.model.SearchField
import sh.hnet.dialer.model.SearchResult
import sh.hnet.dialer.model.T9
import sh.hnet.dialer.model.T9Match

/**
 * What the search shows for [query] (SPEC §9).
 *
 * @param callNumber The query as a number to call, when it reads as one: the first row then
 * @param noAccess Contacts can't be read: the access card stands in for their results
 * @param history The history's numbers no contact has that hold the query's digits
 */
data class SearchState(val query: String, val callNumber: String?, val results: List<SearchResult>, val noAccess: Boolean, val history: List<HistoryMatch> = emptyList())

/**
 * The search page's field and results (SPEC §9): the contacts searched as Contacts searches them
 * (names, nicknames, phonetic names, companies, numbers with or without spaces and the country code),
 * in the list's order, names first; then the history's numbers no contact has, by their digits.
 *
 * @param initial The text the page opens with (T9's "All (n)": the typed digits)
 * @param t9 [initial] is the keypad's: until it is edited, the page lists what the keypad matched (T9), all of it
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class SearchViewModel(application: Application, private val initial: String, private val t9: Boolean) : AndroidViewModel(application) {
    private val app = application as DialerApplication

    val field = TextFieldState(initial)

    private val query = snapshotFlow { field.text.toString() }

    /** The contacts and the history read together (once per read of either): T9's order and the history's numbers. */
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

    val state: StateFlow<SearchState?> = combine(app.contactBook.state, index, query.debounce(150)) { book, index, text -> Triple(book, index, text) }
        .mapLatest { (book, index, text) ->
            // Whatever goes wrong for one query, Search stays open with nothing found and the next keystroke tries again
            try {
                val q = text.trim()
                if (q.isEmpty()) return@mapLatest SearchState(q, null, emptyList(), noAccess = book is BookState.NoAccess)
                val number = if (Search.isNumberQuery(q)) NumberInput.of(q).text.takeIf { it.isNotEmpty() } else null
                val countryCode = (book as? BookState.Ready)?.countryCode
                // Only a query that reads as a number (as the contacts' numbers are searched); T9's digits as the keypad matched them
                val asNumber = if (t9 && text == initial) T9.isQuery(q) else Search.isNumberQuery(q)
                val history = if (asNumber) CallStats.findNumbers(index.unknownNumbers, q, countryCode) else emptyList()
                when (book) {
                    // Still reading: nothing yet rather than "No results"
                    BookState.Loading -> null
                    BookState.NoAccess -> SearchState(q, number, emptyList(), noAccess = true, history = history)
                    is BookState.Ready -> {
                        val results = if (t9 && text == initial) T9.find(book.contacts, text, book.countryCode, index.scores).map(::asResult) else Search.find(book.contacts, q, book.countryCode)
                        SearchState(q, number, results, noAccess = false, history = history)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                SearchState(text.trim(), null, emptyList(), noAccess = false)
            }
        }
        // Every keystroke folds every field of every contact: off the main thread, or typing stutters
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** A T9 match as a search result: the matched number on the second line, or the name with its match. */
    private fun asResult(match: T9Match): SearchResult {
        val phone = match.phone
        if (match.numberRange != null) return SearchResult(match.contact, false, SearchField(MatchKind.PHONE, phone.display, phone.type, phone.label), phone.display, match.numberRange)
        return SearchResult(match.contact, true, null, match.contact.row.name, match.nameRange)
    }
}
