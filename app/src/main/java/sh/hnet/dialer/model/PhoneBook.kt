package sh.hnet.dialer.model

/**
 * One phone number of a contact.
 *
 * @param number As stored, which is what is called
 * @param display As shown: [number] formatted for the phone's region (as Contacts shows it)
 * @param type The storage's type code; 0 with [label] for a custom type
 * @param isDefault The contact's default number (`IS_SUPER_PRIMARY`)
 */
data class PhoneEntry(val dataId: Long, val number: String, val display: String, val type: Int, val label: String?, val isDefault: Boolean)

/** A contact with a number, as the destinations, search and T9 see it: its list row, its numbers and what search looks in. */
data class BookContact(val row: ContactRow, val phones: List<PhoneEntry>, val fields: List<SearchField>) {
    /** What a tap on Call calls (LOGIKA §7): the default number, the only one, or null to ask which. */
    val callTarget: PhoneEntry? get() = phones.firstOrNull { it.isDefault } ?: phones.singleOrNull()

    /** The number a row shows when the match is not in a number: the default, else the first. */
    val shownPhone: PhoneEntry? get() = phones.firstOrNull { it.isDefault } ?: phones.firstOrNull()
}

object PhoneBook {
    /** Digits Contacts compares numbers by (its `numberKey`): the national number in most countries, Poland's included. */
    private const val NATIONAL_DIGITS = 9

    /**
     * What makes two numbers the same, as in Contacts: their last nine digits, so "+48 609 111 222"
     * and "609111222" agree in any region; shorter numbers whole.
     */
    fun numberKey(number: String): String {
        val digits = number.filter { it in '0'..'9' }
        return if (digits.length > NATIONAL_DIGITS) digits.takeLast(NATIONAL_DIGITS) else digits
    }

    /**
     * A contact's numbers once each (a number kept by two joined entries shows once): the default one
     * wins, otherwise the first; the storage's order otherwise kept.
     */
    fun distinct(phones: List<PhoneEntry>): List<PhoneEntry> {
        val byKey = LinkedHashMap<String, PhoneEntry>()
        for (phone in phones) {
            val key = numberKey(phone.number).ifEmpty { phone.number }
            val kept = byKey[key]
            if (kept == null || (phone.isDefault && !kept.isDefault)) byKey[key] = phone
        }
        return byKey.values.toList()
    }

    /** The contact and number [number] belongs to, for the keypad's line ("Anna Nowak, mobile"); null for a number of no contact or too short to tell. */
    fun owner(contacts: List<BookContact>, number: String): Pair<BookContact, PhoneEntry>? {
        val key = numberKey(number)
        if (key.length < MIN_OWNER_DIGITS) return null
        for (contact in contacts) {
            val phone = contact.phones.firstOrNull { numberKey(it.number) == key } ?: continue
            return contact to phone
        }
        return null
    }

    /**
     * [owner] for many numbers at once (Recents' rows): every contact's numbers by their key, the
     * first contact in [contacts]' order winning, as [owner] does.
     */
    fun ownerIndex(contacts: List<BookContact>): Map<String, Pair<BookContact, PhoneEntry>> {
        val index = HashMap<String, Pair<BookContact, PhoneEntry>>()
        for (contact in contacts) for (phone in contact.phones) {
            val key = numberKey(phone.number)
            if (key.length >= MIN_OWNER_DIGITS) index.putIfAbsent(key, contact to phone)
        }
        return index
    }

    /** Shorter numbers (service numbers, extensions) say nothing about whose they are. */
    private const val MIN_OWNER_DIGITS = 6
}
