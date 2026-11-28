package sh.hnet.dialer.model

import java.text.Normalizer
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Contacts' ContactListTest for the copied code: the same person files, sorts and looks the same in both apps. */
class ContactListTest {
    private val pl = Locale.forLanguageTag("pl")
    private val en = Locale.ENGLISH

    private fun row(id: Long, name: String) = ContactRow(id, "key$id", name, name, null, false)

    @Test
    fun polishLettersFileUnderThemselvesInPolish() {
        assertEquals("Ł", ContactList.letter("Łukasz", pl))
        assertEquals("Ś", ContactList.letter("świątek", pl))
        assertEquals("E", ContactList.letter("Émile", pl))
        assertEquals("L", ContactList.letter("Łukasz", en))
        assertEquals("#", ContactList.letter("+48 601 234 567", pl))
    }

    @Test
    fun polishOrderPutsLStrokeAfterLAndOtherLast() {
        val entries = ContactList.build(listOf(row(1, "Łukasz"), row(2, "112"), row(3, "Lena"), row(4, "Mateusz"), row(5, "anna")), pl)
        assertEquals(listOf("A", "L", "Ł", "M", "#"), entries.filterIsInstance<ListEntry.Header>().map { it.letter })
        assertEquals(listOf("anna", "Lena", "Łukasz", "Mateusz", "112"), entries.filterIsInstance<ListEntry.Contact>().map { it.contact.name })
        // The book's order is the list's
        assertEquals(listOf("anna", "Lena", "Łukasz", "Mateusz", "112"), ContactList.sorted(entries.filterIsInstance<ListEntry.Contact>().map { it.contact }.reversed(), pl).map { it.name })
    }

    @Test
    fun decomposedNamesFileUnderTheirOwnLetter() {
        val decomposed = Normalizer.normalize("Śliwa", Normalizer.Form.NFD)
        val entries = ContactList.build(listOf(row(1, "Sikora"), row(2, decomposed), row(3, "Świątek")), pl)
        assertEquals(listOf("S", "Ś"), entries.filterIsInstance<ListEntry.Header>().map { it.letter })
    }

    @Test
    fun aLetterTheCollationBringsBackGetsNoSecondHeader() {
        val entries = ContactList.build(listOf(row(1, "Anna"), row(2, "Zoe"), row(3, "Åsa")), Locale.forLanguageTag("sv"))
        val keys = entries.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun aTitleDoesNotDecideWhereANameFiles() {
        assertEquals("Szymańska Barbara", ContactList.sortName("Barbara", null, "Szymańska", byLast = true, fallback = "dr Szymańska, Barbara"))
        assertEquals("Barbara Szymańska", ContactList.sortName("Barbara", " ", "Szymańska", byLast = false, fallback = "dr Barbara Szymańska"))
        assertEquals("Przychodnia Pod Lipami", ContactList.sortName(null, null, null, byLast = true, fallback = "Przychodnia Pod Lipami"))
    }

    @Test
    fun avatarsAsInContacts() {
        assertEquals("JK", Avatars.initials("Jan", "Kowalski", pl))
        assertEquals("ŁŻ", Avatars.initials("łucja", "żak", pl))
        assertEquals(null, Avatars.initials(null, null, pl))
        assertEquals("Ś", Avatars.initial("świątek", pl))
        // The color by the lookup key, as Contacts picks it (String.hashCode modulo the palette of 11): pinned, so a change in either app shows
        assertEquals(6, Avatars.color("0r12-ABC"))
        assertTrue(Avatars.tone("0r12-ABC") in 0 until Avatars.TONES)
    }
}
