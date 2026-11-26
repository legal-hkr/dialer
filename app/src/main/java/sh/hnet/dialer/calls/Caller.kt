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
    fun of(context: Context, call: CallModel, book: BookState, region: String): Caller {
        if (call.presentation == Presentation.RESTRICTED) return Caller(context.getString(R.string.label_hidden_number), null, null, null)
        if (call.presentation == Presentation.PAYPHONE) return Caller(context.getString(R.string.label_payphone), null, null, null)
        val number = call.number?.takeIf { it.isNotBlank() } ?: return Caller(context.getString(R.string.label_unknown_caller), null, null, null)
        val owner = (book as? BookState.Ready)?.let { PhoneBook.owner(it.contacts, number) }
        if (owner != null) {
            val (contact, phone) = owner
            val type = typeLabel(context.resources, phone.type, phone.label)
            val detail = if (type.isEmpty()) phone.display else context.getString(R.string.label_match_phone, type, phone.display)
            val kind = if (phone.type != 0) type.lowercase(context.resources.configuration.locales[0]) else type
            return Caller(contact.row.name, detail, contact, phone, kind.ifEmpty { null })
        }
        val shown = PhoneNumberUtils.formatNumber(number, region) ?: number
        val place = PhoneNumbers.place(number, region, Locale.getDefault())
        return Caller(shown, place, null, null, place)
    }
}
