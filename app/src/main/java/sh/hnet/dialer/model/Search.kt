package sh.hnet.dialer.model

import java.text.Normalizer
import java.util.Locale

/*
 * Contacts' search (model/Search.kt), kept in step with it: the same folding of letters, the same
 * number matching with and without the country code. Dialer searches names, nicknames, phonetic
 * names, companies and numbers (SPEC §9); no e-mails or notes, no hidden accounts.
 */

/** What a search can match in a contact, in the order a result's second line prefers them. */
enum class MatchKind { NAME, NICKNAME, PHONETIC, PHONE, COMPANY }

/**
 * One searchable value of a contact.
 *
 * @param type For a phone number: the storage's type code and [label], which the result's line names
 */
data class SearchField(val kind: MatchKind, val value: String, val type: Int = 0, val label: String? = null)

/**
 * A found contact. [field] is null when the match is in the name shown, which is then highlighted
 * at [range]; otherwise [field] is the value that matched, as [text], with the match at [range].
 */
data class SearchResult(val contact: BookContact, val inNames: Boolean, val field: SearchField?, val text: String, val range: IntRange?)

object Search {
    /** Characters a number query may have besides digits. */
    private const val NUMBER_SIGNS = " +-()."

    /** A character without its marks, lower case: "Ł" is "l", "ś" is "s". One character in, one out, so places stay. */
    fun fold(c: Char): Char {
        val lower = c.lowercaseChar()
        if (lower == 'ł') return 'l'
        return Normalizer.normalize(lower.toString(), Normalizer.Form.NFD).firstOrNull() ?: lower
    }

    private fun fold(text: String): String = buildString(text.length) { text.forEach { append(fold(it)) } }

    /** A query with a diacritic is compared exactly, case aside; one without matches with or without them. */
    private fun hasMarks(query: String): Boolean = fold(query) != query.lowercase(Locale.ROOT)

    /** Whether a query reads as a number (SPEC §9): at least three digits and nothing but digits and the signs numbers are written with. */
    fun isNumberQuery(query: String): Boolean = query.count { it.isDigit() } >= 3 && query.all { it.isDigit() || it in NUMBER_SIGNS }

    /** Where [query] starts in [text] at the start of a word; null when it doesn't. */
    fun findText(text: String, query: String): IntRange? {
        val q = query.trim()
        if (q.isEmpty()) return null
        val exact = hasMarks(q)
        val haystack = if (exact) text.lowercase(Locale.ROOT) else fold(text)
        val needle = if (exact) q.lowercase(Locale.ROOT) else fold(q)
        // lowercase() may change a text's length (İ); the places then can't be trusted to highlight
        if (haystack.length != text.length) return null
        var from = 0
        while (true) {
            val at = haystack.indexOf(needle, from)
            if (at < 0) return null
            if (at == 0 || !haystack[at - 1].isLetterOrDigit()) return at until at + needle.length
            from = at + 1
        }
    }

    /**
     * Whether a number query matches [number]: the query's digits anywhere in the number's, also with the region's country code
     * [countryCode] (or 00 and the code) taken off the query's start, or the region's trunk prefix (the UK's and Germany's 0: "07700 900"
     * finds "+44 7700 900123"). Returns the matched digits of [number] as a range over its characters, for the highlight.
     */
    fun findNumber(number: String, query: String, countryCode: String?): IntRange? {
        val queryDigits = query.filter { it.isDigit() }
        if (queryDigits.isEmpty()) return null
        val numberDigits = number.filter { it.isDigit() }
        // The country code typed with + (its digits) or with 00 (LOGIKA §4.3; an addition to Contacts' rule)
        val withoutCode = countryCode?.let { cc -> listOf("00$cc", cc).firstNotNullOfOrNull { prefix -> queryDigits.removePrefix(prefix).takeIf { it != queryDigits && it.length >= 3 } } }
        val withoutTrunk = countryCode?.let(PhoneNumbers::trunkPrefix)?.let { trunk -> queryDigits.removePrefix(trunk).takeIf { it != queryDigits && it.length >= 3 } }
        for (q in listOfNotNull(queryDigits, withoutCode)) {
            val at = numberDigits.indexOf(q)
            if (at >= 0) return digitRange(number, at, q.length)
        }
        // Without its trunk prefix the query is the national number's start: right after the number's country code ("0221" is Cologne, not any 221),
        // or the very start of a number stored nationally without the prefix (the US' "(212) 555-…" for "1212555")
        if (withoutTrunk != null) {
            val international = number.trimStart().startsWith('+') || numberDigits.startsWith("00")
            val starts = listOfNotNull(
                "00$countryCode".takeIf { numberDigits.startsWith(it) }?.length,
                countryCode.takeIf { number.trimStart().startsWith('+') && numberDigits.startsWith(it) }?.length,
                0.takeIf { !international },
            )
            starts.firstOrNull { numberDigits.startsWith(withoutTrunk, it) }?.let { return digitRange(number, it, withoutTrunk.length) }
        }
        return null
    }

    /** The characters of [text] holding its digits from [first] for [count] digits. */
    fun digitRange(text: String, first: Int, count: Int): IntRange? {
        var digit = 0
        var start = -1
        for ((i, c) in text.withIndex()) {
            if (!c.isDigit()) continue
            if (digit == first) start = i
            if (digit == first + count - 1) return start until i + 1
            digit++
        }
        return null
    }

    /** The contacts matching [query], in the order given (the list's): first those matched in a name, then the others. */
    fun find(contacts: List<BookContact>, query: String, countryCode: String?): List<SearchResult> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val number = isNumberQuery(q)
        val names = ArrayList<SearchResult>()
        val others = ArrayList<SearchResult>()
        for (contact in contacts) {
            val result = match(contact, q, number, countryCode) ?: continue
            if (result.inNames) names += result else others += result
        }
        return names + others
    }

    private fun match(contact: BookContact, query: String, number: Boolean, countryCode: String?): SearchResult? {
        if (number) {
            for (field in contact.fields) {
                if (field.kind != MatchKind.PHONE) continue
                findNumber(field.value, query, countryCode)?.let { return SearchResult(contact, false, field, field.value, it) }
            }
            return null
        }
        val name = contact.row.name
        // The name shown first: then there is no second line
        findText(name, query)?.let { return SearchResult(contact, true, null, name, it) }
        for (field in contact.fields.sortedBy { it.kind.ordinal }) {
            if (field.kind == MatchKind.PHONE) continue
            val range = findText(field.value, query) ?: continue
            // A part of the name not shown as such (the middle name, the other order): the name is the line, without a highlight
            if (field.kind == MatchKind.NAME) return SearchResult(contact, true, null, name, null)
            val inNames = field.kind == MatchKind.NICKNAME || field.kind == MatchKind.PHONETIC
            return SearchResult(contact, inNames, field, field.value, range)
        }
        return null
    }
}
