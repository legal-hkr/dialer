package sh.hnet.dialer.data

import android.telephony.PhoneNumberUtils
import java.util.Locale
import sh.hnet.dialer.model.BookContact
import sh.hnet.dialer.model.CallStats
import sh.hnet.dialer.model.HistoryNumber
import sh.hnet.dialer.model.NumberOwner
import sh.hnet.dialer.model.PhoneBook
import sh.hnet.dialer.model.PhoneEntry
import sh.hnet.dialer.model.PhoneNumbers

/**
 * The contacts and the call history read together, for what needs both (LOGIKA §9.6): whose a number
 * is, the history's numbers no contact has (search, T9), how often each contact was called (T9's
 * order). Empty parts when either can't be read.
 */
class HistoryIndex private constructor(
    private val owners: Map<String, Pair<BookContact, PhoneEntry>>,
    val unknownNumbers: List<HistoryNumber>,
    val scores: Map<Long, Int>,
) {
    fun owner(number: String): Pair<BookContact, PhoneEntry>? = owners[PhoneBook.numberKey(number)]

    companion object {
        val EMPTY = HistoryIndex(emptyMap(), emptyList(), emptyMap())

        /** Read off the main thread: unknown numbers are formatted for [region] and placed (the geocoder) in [locale] here, once per read. */
        fun of(book: BookState, history: HistoryState, now: Long, region: String, locale: Locale): HistoryIndex {
            val owners = (book as? BookState.Ready)?.let { PhoneBook.ownerIndex(it.contacts) }.orEmpty()
            val calls = (history as? HistoryState.Ready)?.calls ?: return HistoryIndex(owners, emptyList(), emptyMap())
            val owner: (String) -> NumberOwner? = { number -> owners[PhoneBook.numberKey(number)]?.first?.row?.let { NumberOwner(it.id, it.starred) } }
            return HistoryIndex(
                owners,
                CallStats.unknownNumbers(calls) { owners.containsKey(PhoneBook.numberKey(it)) }.map { entry ->
                    val place = PhoneNumbers.place(entry.number, region, locale) ?: PhoneNumbers.countryName(entry.number, region, locale)
                    entry.copy(display = PhoneNumberUtils.formatNumber(entry.number, PhoneNumbers.regionOf(entry.number, region)) ?: entry.number, place = place)
                },
                CallStats.contactScores(calls, now, owner),
            )
        }
    }
}
