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
     * The region national numbers are read in for their keys: the SIM's country (the user's own, also while roaming: a contact
     * stored as "609 111 222" stays Polish in Germany), else the network's, else the language's; set by the app.
     */
    @Volatile
    var region: String = ""

    /**
     * What a number is known by, without what follows a pause, a wait or an extension ("+48 22 123 45 67,,12" is "+48 22 123 45 67"):
     * [key] its E.164 when it is a valid number where the app reads it ([PhoneNumbers.validNumber]), so numbers of one person agree in any
     * notation (an eight-digit Danish one with and without +45) and numbers that only end alike don't (US 212 and 312 with the same seven digits);
     * else [loose], the last nine digits as Contacts compares them, shorter numbers whole. An invalid number is matched by [loose] only.
     * [national]: written without its country code, so the country it was read in is the app's guess; [code] the country code of a valid one.
     */
    data class NumberKeys(val key: String, val loose: String, val national: Boolean = false, val code: Int = 0) {
        /** [key] is the E.164 of a valid number. */
        val exact: Boolean get() = key.startsWith('+')
    }

    private val cache = object : LinkedHashMap<String, NumberKeys>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, NumberKeys>?): Boolean = size > CACHE_SIZE
    }

    /** [number]'s keys, worked out once per number and regions (the lists ask many times). */
    fun keysOf(number: String): NumberKeys {
        val region = region
        val id = "$region|${PhoneNumbers.homeRegion}|$number"
        synchronized(cache) { cache[id] }?.let { return it }
        // The number as it is called, up to the first pause or wait: a contact's letters are the keys they are on (an address – SIP's alice@sip.example – has none to type)
        val dialable = if ('@' in number) number else NumberInput.ofStored(number).text
        val network = dialable.substringBefore(',').substringBefore(';')
        val digits = network.filter { it in '0'..'9' }
        val loose = if (digits.length > NATIONAL_DIGITS) digits.takeLast(NATIONAL_DIGITS) else digits
        // A code (*100#) is never a number of someone's
        val valid = if (network.any { it == '*' || it == '#' }) null else PhoneNumbers.validNumber(network, region)
        val keys = if (valid == null) NumberKeys(loose, loose) else NumberKeys(valid.e164, loose, valid.national, valid.code)
        synchronized(cache) { cache[id] = keys }
        return keys
    }

    /** What makes two numbers the same ([keysOf]): the key calls of one number share and contacts are matched by. */
    fun numberKey(number: String): String = keysOf(number).key

    /**
     * Whether [number] (a call's) is [stored] (a contact's), as [NumberIndex] finds it: the same E.164 when both are valid, or the same
     * last digits of two numbers of different countries one of which was written without its code (a number read in the wrong country);
     * else the same last digits (one of them can't be read as a number); short numbers whole.
     */
    fun same(stored: String, number: String): Boolean {
        val a = keysOf(stored)
        val b = keysOf(number)
        if (b.loose.length < MIN_OWNER_DIGITS) return false
        if (a.exact && b.exact) return a.key == b.key || (a.loose == b.loose && misread(a, b))
        return a.loose == b.loose
    }

    /** Two valid numbers with the same last digits whose countries differ where one was only guessed: the same number read in the wrong country. */
    private fun misread(a: NumberKeys, b: NumberKeys): Boolean = a.code != b.code && (a.national || b.national)

    /** Whether a call of [number] with its [key] ([CallEntry.numberKey], which the history may have unified) is a call with one of [numbers] (a person's), as [same] finds it. */
    fun isCallOf(numbers: List<String>, key: String, number: String): Boolean = numbers.any { same(it, number) || CallEntry.keyOf(it, Presentation.ALLOWED) == key }

    /**
     * A contact's numbers once each (a number kept by two joined entries shows once): the default one
     * wins, otherwise the first; the storage's order otherwise kept.
     */
    fun distinct(phones: List<PhoneEntry>): List<PhoneEntry> {
        val byKey = LinkedHashMap<String, PhoneEntry>()
        // A number that can't be read is the contact's valid one with its last digits, when there is one
        val exactByLoose = phones.map { keysOf(it.number) }.filter { it.exact }.groupBy({ it.loose }, { it.key }).mapValues { it.value.toSet() }
        for (phone in phones) {
            val keys = keysOf(phone.number)
            val key = (if (keys.exact) keys.key else exactByLoose[keys.loose]?.singleOrNull() ?: keys.key).ifEmpty { phone.number }
            val kept = byKey[key]
            if (kept == null || (phone.isDefault && !kept.isDefault)) byKey[key] = phone
        }
        return byKey.values.toList()
    }

    /** The contact and number [number] belongs to, for the keypad's line ("Anna Nowak, mobile"); null for a number of no contact or too short to tell. */
    fun owner(contacts: List<BookContact>, number: String): Pair<BookContact, PhoneEntry>? {
        // One index per contacts read and regions: the screens ask for one number at a time, often
        val regions = "$region|${PhoneNumbers.homeRegion}"
        val kept = lastIndex
        if (kept != null && kept.contacts === contacts && kept.regions == regions) return kept.index[number]
        val index = ownerIndex(contacts)
        lastIndex = KeptIndex(contacts, regions, index)
        return index[number]
    }

    private class KeptIndex(val contacts: List<BookContact>, val regions: String, val index: NumberIndex<Pair<BookContact, PhoneEntry>>)

    @Volatile
    private var lastIndex: KeptIndex? = null

    /**
     * [owner] for many numbers at once (Recents' rows): every contact's numbers, the first contact in
     * [contacts]' order winning, as [owner] does.
     */
    fun ownerIndex(contacts: List<BookContact>): NumberIndex<Pair<BookContact, PhoneEntry>> {
        val index = NumberIndex<Pair<BookContact, PhoneEntry>>()
        for (contact in contacts) for (phone in contact.phones) index.put(phone.number, contact to phone)
        return index
    }

    /**
     * Numbers to what they belong to, found as [same] finds them: by E.164 between valid numbers, by the
     * last digits where one side can't be read as a number. The first put for a key wins.
     */
    class NumberIndex<T> {
        private val exact = HashMap<String, T>()
        private val loose = HashMap<String, T>()
        private val looseOfInvalid = HashMap<String, T>()

        /** Valid numbers by their last digits, with their country codes (for a number read in the wrong country), all of them and those written without a code. */
        private val looseOfValid = HashMap<String, MutableList<Pair<Int, T>>>()
        private val looseOfNational = HashMap<String, MutableList<Pair<Int, T>>>()

        fun put(number: String, value: T) {
            val keys = keysOf(number)
            if (keys.loose.length < MIN_OWNER_DIGITS) return
            if (keys.exact) {
                exact.putIfAbsent(keys.key, value)
                looseOfValid.getOrPut(keys.loose) { ArrayList(1) } += keys.code to value
                if (keys.national) looseOfNational.getOrPut(keys.loose) { ArrayList(1) } += keys.code to value
            } else {
                looseOfInvalid.putIfAbsent(keys.loose, value)
            }
            loose.putIfAbsent(keys.loose, value)
        }

        operator fun get(number: String): T? {
            val keys = keysOf(number)
            if (keys.loose.length < MIN_OWNER_DIGITS) return null
            if (!keys.exact) return loose[keys.loose]
            exact[keys.key]?.let { return it }
            looseOfInvalid[keys.loose]?.let { return it }
            // Read in the wrong country: any valid one of another country when this one was written without its code, else one so written
            val misread = if (keys.national) looseOfValid[keys.loose] else looseOfNational[keys.loose]
            return misread?.firstOrNull { it.first != keys.code }?.second
        }

        fun contains(number: String): Boolean = get(number) != null
    }

    /** Numbers this short say nothing about whose they are; from it on a short number (a taxi's 19191) matches a contact's only whole. */
    private const val MIN_OWNER_DIGITS = 3

    // Room for a large address book and the whole history: building an index reads every number
    private const val CACHE_SIZE = 16_384
}
