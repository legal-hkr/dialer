package sh.hnet.dialer.data

import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import sh.hnet.dialer.Preferences
import sh.hnet.dialer.model.BookContact
import sh.hnet.dialer.model.ContactList
import sh.hnet.dialer.model.ListEntry
import sh.hnet.dialer.model.favorites

/** The contacts as every destination sees them. */
sealed interface BookState {
    data object Loading : BookState
    data object NoAccess : BookState

    /**
     * @param contacts Every contact with a number, in the list's order
     * @param entries The Contacts list: letter headers and rows
     * @param favorites The starred contacts in the list's order (as Contacts' favorites)
     * @param countryCode The phone's country calling code, for numbers typed with or without it
     * @param locked Empty only because the phone wasn't unlocked yet since it started (the screens show it as empty; what waits for the names waits on)
     */
    data class Ready(val contacts: List<BookContact>, val entries: List<ListEntry>, val favorites: List<BookContact>, val countryCode: String?, val locked: Boolean = false) : BookState {
        private val byId by lazy { contacts.associateBy { it.row.id } }

        fun contact(id: Long): BookContact? = byId[id]
    }
}

/**
 * The contacts, read once for Favorites, Contacts, Search and T9 (LOGIKA §7): when someone looks,
 * again after every change in the storage (debounced 300 ms, as Contacts), after a change of Settings ›
 * Appearance and in the app's language. Kept a few seconds after the last screen stops looking, so
 * switching destinations doesn't read again.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class ContactBook(private val source: ContactSource, preferences: Preferences, scope: CoroutineScope, unlock: UserUnlock) {
    private val access = MutableStateFlow(source.hasAccess())
    private val locale = MutableStateFlow(Locale.getDefault())

    /** The contacts read last, kept through a read that fails; dropped with access. */
    private var last: BookState.Ready? = null

    val state: StateFlow<BookState> = access.flatMapLatest { granted ->
        if (!granted) return@flatMapLatest flowOf(BookState.NoAccess)
        // Read again at the phone's first unlock: before it the contacts' storage is locked away
        combine(source.changes.debounce(300).onStart { emit(Unit) }, preferences.listSettings, locale, unlock.unlocked) { _, settings, locale, unlocked -> Triple(settings, locale, unlocked) }
            .mapLatest { (settings, locale, unlocked) ->
                if (!unlocked) return@mapLatest BookState.Ready(emptyList(), emptyList(), emptyList(), null, locked = true)
                val contacts = try {
                    source.contacts(settings)
                } catch (_: SecurityException) {
                    // Access taken away while the app ran
                    last = null
                    access.value = false
                    return@mapLatest BookState.NoAccess
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A storage that fails to answer (a provider rejecting a column, a broken database): what was read last stays, else the lists are empty; the keypad, which reads them for T9, must keep calling
                    return@mapLatest last ?: BookState.Ready(emptyList(), emptyList(), emptyList(), null)
                }
                val order = ContactList.sorted(contacts.map { it.row }, locale).withIndex().associate { it.value.id to it.index }
                val sorted = contacts.sortedBy { order[it.row.id] ?: Int.MAX_VALUE }
                val rows = sorted.map { it.row }
                val byId = sorted.associateBy { it.row.id }
                val favorites = ContactList.favorites(rows, locale).mapNotNull { byId[it.id] }
                BookState.Ready(sorted, ContactList.entries(rows, locale), favorites, source.countryCode()).also { last = it }
            }
    }
        // Sorting thousands of names by collation keys is no work for the main thread
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), BookState.Loading)

    /** Back on screen, or after the permission dialog: access may have been given or taken meanwhile. */
    fun refreshAccess() {
        access.value = source.hasAccess()
    }

    fun setLocale(value: Locale) {
        locale.value = value
    }
}
