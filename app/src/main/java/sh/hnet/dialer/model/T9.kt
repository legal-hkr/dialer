package sh.hnet.dialer.model

/**
 * One T9 match (SPEC §5.4): the contact, the number the row shows and calls, and what to highlight:
 * [nameRange] in the contact's shown name, [numberRange] in [phone]'s shown form.
 */
data class T9Match(val contact: BookContact, val phone: PhoneEntry, val nameRange: IntRange?, val numberRange: IntRange?)

/**
 * T9 search on the keypad (SPEC §5.4, LOGIKA §4.3): the typed digits against a contact's names,
 * nickname and company on the keys' letters (Polish letters on their base letter's key: Ł on 5,
 * Ą on 2) – from a word's start, on over the next words, or as the words' initials – and against the
 * contact's numbers (the digits anywhere, with or without the country code, also after 00).
 */
object T9 {
    /** The key a character is on; null for a character on no key. Letters lose their marks first (Search's folding). */
    fun key(c: Char): Char? {
        if (c in '0'..'9') return c
        // Letters of their own to Unicode, without a decomposition to their base letter: on the key a reader would look for them
        when (c.lowercaseChar()) {
            'ø' -> return '6'
            'æ' -> return '2'
            'ß' -> return '7'
            'đ' -> return '3'
            'ı' -> return '4'
        }
        return when (Search.fold(c)) {
            'a', 'b', 'c' -> '2'
            'd', 'e', 'f' -> '3'
            'g', 'h', 'i' -> '4'
            'j', 'k', 'l' -> '5'
            'm', 'n', 'o' -> '6'
            'p', 'q', 'r', 's' -> '7'
            't', 'u', 'v' -> '8'
            'w', 'x', 'y', 'z' -> '9'
            else -> null
        }
    }

    /** Whether the keypad's text can be a T9 query: digits, and a `+` only for the numbers (no codes, pauses or waits). */
    fun isQuery(text: String): Boolean = text.isNotEmpty() && text.all { it in '0'..'9' || it == '+' } && text.any { it in '0'..'9' }

    /** A combining mark: part of the letter before it (a name stored decomposed, as iCloud and macOS write it). */
    private fun isMark(c: Char) = Character.getType(c) == Character.NON_SPACING_MARK.toInt()

    private fun inWord(c: Char) = c.isLetterOrDigit() || isMark(c)

    /**
     * Where [text] spells [digits] on the keys from the start of one of its words (LOGIKA §4.3): within
     * the word ("Kat" in Katarzyna) or on over the next words, the spaces between them skipped
     * ("2662669" is "Anna Now"). Combining marks belong to their letter. Null when no word start does.
     */
    fun findInWords(text: String, digits: String): IntRange? {
        if (digits.isEmpty()) return null
        for (start in text.indices) {
            if (!text[start].isLetterOrDigit() || (start > 0 && inWord(text[start - 1]))) continue
            var i = start
            var matched = 0
            var last = -1
            while (matched < digits.length && i < text.length) {
                val c = text[i]
                if (!c.isLetterOrDigit() || isMark(c)) {
                    // A space, a sign or a mark: no key of its own, skipped
                    i++
                    continue
                }
                // A letter on no key (Cyrillic, Greek) ends the match rather than being skipped
                if (key(c) != digits[matched]) break
                last = i
                matched++
                i++
            }
            if (matched == digits.length) {
                // The last letter's marks are highlighted with it
                while (last + 1 < text.length && isMark(text[last + 1])) last++
                return start..last
            }
        }
        return null
    }

    /** Whether [digits] are the keys of the first letters of consecutive words of [text] ("26" is Anna Nowak, "55" Jan Kowalski); two at least. A word starting on no key breaks the run. */
    fun matchesInitials(text: String, digits: String): Boolean {
        if (digits.length < 2) return false
        val initials = text.indices.filter { text[it].isLetterOrDigit() && (it == 0 || !inWord(text[it - 1])) }.map { key(text[it]) ?: ' ' }.joinToString("")
        return initials.contains(digits)
    }

    /**
     * The contacts matching [text] (keypad characters), best first (SPEC §5.4): starred contacts, then
     * the rest by how often they were called ([scores], by contact id), each in the order given (the
     * list's) otherwise. A match in a name shows the contact's default number (else its first); a match
     * in a number shows that number.
     */
    fun find(contacts: List<BookContact>, text: String, countryCode: String?, scores: Map<Long, Int> = emptyMap()): List<T9Match> {
        if (!isQuery(text)) return emptyList()
        val digits = text.filter { it in '0'..'9' }
        // A number typed with its country code is matched as a number only
        val byName = !text.startsWith('+')
        val starred = ArrayList<T9Match>()
        val others = ArrayList<T9Match>()
        for (contact in contacts) {
            val match = match(contact, digits, byName, countryCode) ?: continue
            if (contact.row.starred) starred += match else others += match
        }
        // A stable sort: equal scores keep the list's order
        return starred + others.sortedByDescending { scores[it.contact.row.id] ?: 0 }
    }

    private fun match(contact: BookContact, digits: String, byName: Boolean, countryCode: String?): T9Match? {
        if (byName) {
            val shown = contact.shownPhone ?: return null
            findInWords(contact.row.name, digits)?.let { return T9Match(contact, shown, it, null) }
            // The initials, a part of the name not shown as such, the nickname, the company: the name without a highlight
            if (matchesInitials(contact.row.name, digits)) return T9Match(contact, shown, null, null)
            if (contact.fields.any { it.kind != MatchKind.PHONE && findInWords(it.value, digits) != null }) return T9Match(contact, shown, null, null)
        }
        for (phone in contact.phones) {
            Search.findNumber(phone.display, digits, countryCode)?.let { return T9Match(contact, phone, null, it) }
        }
        return null
    }
}
