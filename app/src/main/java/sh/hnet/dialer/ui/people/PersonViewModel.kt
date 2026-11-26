package sh.hnet.dialer.ui.people

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.data.PersonDetails

/** The person page's states (SPEC §7.2). */
sealed interface PersonState {
    data object Loading : PersonState

    /** Deleted while the page was open: it closes with `msg_contact_gone`. */
    data object Gone : PersonState

    /** Access to contacts taken away (or a page restored after it was): it closes without a word, the destinations show the access card. */
    data object Unavailable : PersonState

    data class Ready(val details: PersonDetails) : PersonState
}

/**
 * The person page's contact, by its lookup key (which follows it through a sync or a join): read when
 * the page opens and again after every change in the storage or of Settings › Appearance.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class PersonViewModel(application: Application, private val lookupKey: String, private val id: Long) : AndroidViewModel(application) {
    private val app = application as DialerApplication

    /** The contact read last, kept through a read that fails. */
    private var last: PersonState.Ready? = null

    val state: StateFlow<PersonState> = combine(app.contactSource.changes.debounce(300).onStart { emit(Unit) }, app.preferences.listSettings) { _, settings -> settings }
        .mapLatest { settings ->
            val details = try {
                app.contactSource.details(lookupKey, id, settings)
            } catch (_: SecurityException) {
                return@mapLatest PersonState.Unavailable
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A storage that fails to answer: what was read last stays; with nothing read yet, back to where the page was opened from
                return@mapLatest last ?: PersonState.Unavailable
            }
            if (details == null) PersonState.Gone else PersonState.Ready(details).also { last = it }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PersonState.Loading)
}
