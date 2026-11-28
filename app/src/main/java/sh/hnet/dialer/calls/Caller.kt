package sh.hnet.dialer.calls

import android.content.Context
import android.telephony.PhoneNumberUtils
import java.util.Locale
import sh.hnet.dialer.R
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.model.BookContact
import sh.hnet.dialer.model.CallModel
import sh.hnet.dialer.model.PhoneBook
import sh.hnet.dialer.model.PhoneEntry
import sh.hnet.dialer.model.PhoneNumbers
import sh.hnet.dialer.model.Presentation
import sh.hnet.dialer.ui.people.typeLabel

/**
 * Who a call is with, as the in-call screen, the call bar and the notification name them (SPEC §13.1).
 *
 * @param name The contact's name, the number, or "Private number" / "Payphone" / "Unknown caller"
 * @param detail The second line: "Mobile: +48 601 234 567" for a contact, an unknown number's place
 * @param contact The contact the number belongs to, for the avatar; null for an unknown number
 * @param kind What the number is, inside a sentence ("Call waiting, mobile"): the type for a contact (the system's in lower case, as on the keypad), an unknown number's place
 */
data class Caller(val name: String, val detail: String?, val contact: BookContact?, val phone: PhoneEntry?, val kind: String? = null)

object Callers {
    /**
     * [call]'s caller with the contacts read so far ([book]); [region] is the phone's country, for
     * an unknown number's formatting and place.
     */
    fun of(context: Context, call: CallModel, book: BookState, region: String): Caller =
        if (call.voicemail) Caller(context.getString(R.string.label_voicemail_call), null, null, null) else of(context, call.number, call.presentation, book, region)

    /** The same for a number ([given]) shown as [presentation] says (a call of the history). */
    fun of(context: Context, given: String?, presentation: Presentation, book: BookState, region: String): Caller =
        of(context, given, presentation, region) { number -> (book as? BookState.Ready)?.let { PhoneBook.owner(it.contacts, number) } }

    /** The same with the contact found by [owner] (an index built once for many numbers). */
    fun of(context: Context, given: String?, presentation: Presentation, region: String, owner: (String) -> Pair<BookContact, PhoneEntry>?): Caller {
        if (presentation == Presentation.RESTRICTED) return Caller(context.getString(R.string.label_hidden_number), null, null, null)
        if (presentation == Presentation.PAYPHONE) return Caller(context.getString(R.string.label_payphone), null, null, null)
        val number = given?.takeIf { it.isNotBlank() } ?: return Caller(context.getString(R.string.label_unknown_caller), null, null, null)
        val found = owner(number)
        if (found != null) {
            val (contact, phone) = found
            val type = typeLabel(context.resources, phone.type, phone.label)
            val detail = if (type.isEmpty()) phone.display else context.getString(R.string.label_match_phone, type, phone.display)
            val kind = if (phone.type != 0) type.lowercase(context.resources.configuration.locales[0]) else type
            // A contact without a name (only a number in it): shown by its number
            val name = contact.row.name.ifBlank { PhoneNumberUtils.formatNumber(number, PhoneNumbers.regionOf(number, region)) ?: number }
            return Caller(name, detail, contact, phone, kind.ifEmpty { null })
        }
        val shown = PhoneNumberUtils.formatNumber(number, PhoneNumbers.regionOf(number, region)) ?: number
        val place = PhoneNumbers.place(number, region, Locale.getDefault())
        return Caller(shown, place, null, null, place)
    }
}
