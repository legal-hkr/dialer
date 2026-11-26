package sh.hnet.dialer.model

import java.text.BreakIterator
import java.text.CollationKey
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/*
 * The list's names, letters, order and avatars, copied from Contacts (model/ContactList.kt) and kept
 * in step with it: the same person files under the same letter and has the same letters and color
 * in both apps (the owner, 26 Nov 2026).
 */

/**
 * Settings › Appearance: Contacts' Settings › List without the company line, with Contacts' defaults.
 *
 * @param sortByLast Sorted by family name; names still shown given name first unless [lastFirst]
 * @param lastFirst Names shown as "Last, First" (the storage's alternative display name)
 * @param avatarColors Letter avatars in many colors (Calendar's palette); false keeps the theme's three
 */
data class ListSettings(val sortByLast: Boolean = true, val lastFirst: Boolean = false, val avatarColors: Boolean = true)

/**
 * One contact as the lists show it.
 *
 * @param name The name shown, in the order of [ListSettings.lastFirst]
 * @param sortName The name the list is sorted and filed by, in the order of [ListSettings.sortByLast]
 * @param photo The storage's thumbnail address, or null for the letter avatar
 * @param largePhoto The full photo's address, for avatars larger than the thumbnail
 * @param initials The letter avatar's letters (the first of the given name and of the family name); null to take the name's first letter
 */
data class ContactRow(
    val id: Long,
    val lookupKey: String,
    val name: String,
    val sortName: String,
    val photo: String?,
    val starred: Boolean,
    val initials: String? = null,
    val largePhoto: String? = null,
)

/** What the list draws: a letter's header, then its contacts. */
sealed interface ListEntry {
    val key: Any

    data class Header(val letter: String) : ListEntry {
        override val key: Any get() = "header:$letter"
    }

    data class Contact(val contact: ContactRow) : ListEntry {
        override val key: Any get() = contact.id
    }
}

object ContactList {
    /** What names that start with a digit or a sign file under, last in the list. */
    const val OTHER = "#"

    /** Letters a language keeps apart from their base letter in its alphabet; elsewhere they file under the base letter. */
    private val OWN_LETTERS = mapOf("pl" to "ĄĆĘŁŃÓŚŹŻ")

    /**
     * The letter [name] files under in [locale]: its first letter, upper case, with diacritics
     * dropped unless the language has the letter as its own (Polish Ł, Ś, …); [OTHER] when the name
     * doesn't start with a letter.
     */
    fun letter(name: String, locale: Locale): String {
        // Composed first: a name stored decomposed (macOS, iCloud) starts with the base letter and a separate mark
        val first = Normalizer.normalize(name.trimStart().take(4), Normalizer.Form.NFC).firstOrNull() ?: return OTHER
        if (!first.isLetter()) return OTHER
        val upper = first.toString().uppercase(locale)
        if (upper in OWN_LETTERS[locale.language].orEmpty()) return upper
        // Ł and Ø have no decomposition: they are letters of their own to Unicode, not L and O with a mark
        val base = when (upper) {
            "Ł" -> "L"
            "Ø" -> "O"
            "Đ" -> "D"
            else -> Normalizer.normalize(upper, Normalizer.Form.NFD).filter { it.isLetter() }.take(1).ifEmpty { upper }
        }
        return base
    }

    /**
     * The name the list sorts and files by: the family name, the given name and the middle name ([byLast]), or the given name first – never a title before or after the name ("dr Barbara Szymańska" files under S, not D). [fallback] (the storage's display name) for a contact without these parts: a company, a number, a nickname.
     */
    fun sortName(given: String?, middle: String?, family: String?, byLast: Boolean, fallback: String): String {
        val parts = if (byLast) listOf(family, given, middle) else listOf(given, middle, family)
        return parts.mapNotNull { it?.trim()?.takeIf { part -> part.isNotEmpty() } }.joinToString(" ").ifEmpty { fallback }
    }

    /** [contacts] in [locale]'s order: names without a letter last, then by the language's collation. */
    fun sorted(contacts: List<ContactRow>, locale: Locale): List<ContactRow> {
        val collator = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
        val keyed = contacts.map { Triple(it, letter(it.sortName, locale) == OTHER, collator.getCollationKey(it.sortName.trim())) }
        return keyed.sortedWith(compareBy<Triple<ContactRow, Boolean, CollationKey>> { it.second }.thenBy { it.third }.thenBy { it.first.id }).map { it.first }
    }

    /**
     * The list in [locale]'s order with a header before each letter's contacts; names without a
     * letter come last, under [OTHER]. Order within a letter follows the language's collation.
     */
    fun build(contacts: List<ContactRow>, locale: Locale): List<ListEntry> = entries(sorted(contacts, locale), locale)

    /** [build] for contacts already [sorted]: the headers between them, without sorting again. */
    fun entries(sorted: List<ContactRow>, locale: Locale): List<ListEntry> {
        val entries = ArrayList<ListEntry>(sorted.size + 40)
        val seen = HashSet<String>()
        for (contact in sorted) {
            val letter = letter(contact.sortName, locale)
            // The collation of the language and the letters don't always agree (Swedish Å after Z, Czech Ch after H): a letter that comes back stays under the header before it, as one header per letter is what the list's keys need
            if (seen.add(letter)) entries += ListEntry.Header(letter)
            entries += ListEntry.Contact(contact)
        }
        return entries
    }
}

/** The favorites (as Contacts' favorites row): the starred contacts by the language's collation alone, names without a letter not put last. */
fun ContactList.favorites(contacts: List<ContactRow>, locale: Locale): List<ContactRow> {
    val collator = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
    return contacts.filter { it.starred }.sortedWith(compareBy<ContactRow, String>(collator) { it.sortName.trim() }.thenBy { it.id })
}

object Avatars {
    /** The three theme container pairs a letter avatar takes its fill from. */
    const val TONES = 3

    /** The first character as a reader sees it (a letter with its marks), upper case; [ContactList.OTHER] for a digit or a sign. */
    fun initial(name: String, locale: Locale): String {
        val text = name.trim()
        if (text.isEmpty() || !text[0].isLetter()) return ContactList.OTHER
        val characters = BreakIterator.getCharacterInstance(locale).apply { setText(text) }
        val end = characters.next().takeIf { it != BreakIterator.DONE } ?: text.length
        return text.substring(0, end).uppercase(locale)
    }

    /** The colors of the palette in many colors (Calendar's, without Graphite). */
    const val PALETTE = 11

    /** Which of the [TONES] a contact's avatar takes: by its lookup key, so it stays after a sync and between launches. */
    fun tone(lookupKey: String): Int = Math.floorMod(lookupKey.hashCode(), TONES)

    /** Which of the [PALETTE]'s colors a contact's avatar takes, by its lookup key as [tone]. */
    fun color(lookupKey: String): Int = Math.floorMod(lookupKey.hashCode(), PALETTE)

    /**
     * The letter avatar's letters: the first of the given name and the first of the family name,
     * always in that order; one when only one of them begins with a letter; null when neither does
     * (a nickname or a company alone: the name's first letter then).
     */
    fun initials(given: String?, family: String?, locale: Locale): String? {
        val letters = listOfNotNull(given, family).map { initial(it, locale) }.filter { it != ContactList.OTHER }
        return letters.joinToString("").ifEmpty { null }
    }
}
