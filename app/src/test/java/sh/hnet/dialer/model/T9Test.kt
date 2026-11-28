package sh.hnet.dialer.model

import java.text.Normalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class T9Test {
    private fun contact(id: Long, name: String, starred: Boolean = false, vararg numbers: String, fields: List<SearchField> = emptyList()): BookContact {
        val phones = numbers.mapIndexed { i, n -> PhoneEntry(id * 10 + i, n, n, 2, null, i == 0 && numbers.size > 1) }
        return BookContact(ContactRow(id, "k$id", name, name, null, starred), phones, fields + phones.map { SearchField(MatchKind.PHONE, it.display, 2) })
    }

    private val katarzyna = contact(1, "Katarzyna Zielińska", false, "+48 600 111 222")
    private val maria = contact(2, "Maria Łątkowska", false, "+48 22 610 44 18")
    private val piotr = contact(3, "Piotr Lewandowski", true, "+48 601 528 290", "+48 22 111 22 33")
    private val all = listOf(katarzyna, maria, piotr)

    @Test
    fun polishLettersAreOnTheirBaseLettersKeys() {
        assertEquals('5', T9.key('Ł'))
        assertEquals('2', T9.key('ą'))
        assertEquals('9', T9.key('Ż'))
        assertEquals('6', T9.key('ó'))
        assertNull(T9.key('-'))
    }

    @Test
    fun aWordStartSpellsTheDigits() {
        // 528: "Kat" in Katarzyna, "Łąt" in Łątkowska (board 01)
        assertEquals(0 until 3, T9.findInWords("Katarzyna Zielińska", "528"))
        assertEquals(6 until 9, T9.findInWords("Maria Łątkowska", "528"))
        assertNull(T9.findInWords("Mikat", "528"))
    }

    @Test
    fun afterTheStarredTheMostCalledFirstThenTheListsOrder() {
        val ada = contact(1, "Ada Adamska", false, "601000001")
        val adam = contact(2, "Adam Bem", false, "601000002")
        val adela = contact(3, "Adela Cis", false, "601000003")
        val adrian = contact(4, "Adrian Dąb", true, "601000004")
        val found = T9.find(listOf(ada, adam, adela, adrian), "23", "48", scores = mapOf(3L to 5, 2L to 1))
        assertEquals(listOf(4L, 3L, 2L, 1L), found.map { it.contact.row.id })
    }

    @Test
    fun starredFirstThenTheListsOrderAndNumbersAnywhere() {
        val found = T9.find(all, "528", "48")
        // Piotr is starred and matches by the digits in his number; then Katarzyna and Maria by name
        assertEquals(listOf(3L, 1L, 2L), found.map { it.contact.row.id })
        val number = found[0]
        assertEquals("528", number.phone.display.substring(number.numberRange!!))
        assertNull(found[1].numberRange)
        assertEquals("Kat", "Katarzyna Zielińska".substring(found[1].nameRange!!))
    }

    @Test
    fun aNameMatchShowsTheDefaultNumber() {
        val match = T9.find(all, "7468", "48").single()
        assertEquals("+48 601 528 290", match.phone.display)
    }

    @Test
    fun aNumberWithItsCountryCodeMatchesNumbersOnly() {
        assertEquals(listOf(1L), T9.find(all, "+48600", "48").map { it.contact.row.id })
        assertTrue(T9.find(all, "+57", "48").isEmpty())
    }

    @Test
    fun codesPausesAndWaitsAreNoQuery() {
        for (text in listOf("*100#", "123,4", "12;3", "+", "")) assertTrue(text, T9.find(all, text, "48").isEmpty())
    }

    @Test
    fun theNicknameAndCompanyMatchWithoutAHighlight() {
        val janek = contact(4, "Jan Nowak", false, "601 000 000", fields = listOf(SearchField(MatchKind.NICKNAME, "Janek"), SearchField(MatchKind.COMPANY, "Orange")))
        val match = T9.find(listOf(janek), "67264", "48").single()
        assertNull(match.nameRange)
        assertNull(match.numberRange)
    }

    @Test
    fun aMatchRunsOnOverTheNextWords() {
        // "2662669": Anna Now…
        assertEquals("Anna Now", "Anna Nowak".substring(T9.findInWords("Anna Nowak", "2662669")!!))
        assertNull(T9.findInWords("Anna Nowak", "26629"))
    }

    @Test
    fun initialsMatchConsecutiveWords() {
        assertTrue(T9.matchesInitials("Jan Kowalski", "55"))
        assertTrue(T9.matchesInitials("Jan Maria Kowalski", "65"))
        assertTrue(!T9.matchesInitials("Jan Kowalski", "5"))
        val jan = contact(5, "Jan Kowalski", false, "601 000 000")
        assertEquals(listOf(5L), T9.find(listOf(jan), "55", "48").map { it.contact.row.id })
    }

    @Test
    fun aDecomposedNameMatchesAndItsMarksAreHighlighted() {
        val decomposed = Normalizer.normalize("Maria Łątkowska", Normalizer.Form.NFD)
        val range = T9.findInWords(decomposed, "528")!!
        // Ł has no decomposition; ą is a and a combining ogonek, highlighted with it
        assertEquals(Normalizer.normalize("Łąt", Normalizer.Form.NFD), decomposed.substring(range))
    }

    @Test
    fun numbersTypedWithZeroZeroAndTheCountryCode() {
        assertEquals(listOf(1L), T9.find(all, "0048600111", "48").map { it.contact.row.id })
    }

    @Test
    fun lettersWithoutADecompositionHaveTheirKeysAndOthersEndAMatch() {
        // ø as o: Søren is 76736
        assertEquals(0 until 5, T9.findInWords("Søren", "76736"))
        assertNull(T9.findInWords("Søren", "7736"))
        // A Cyrillic letter is on no key: the match stops at it instead of skipping it
        assertNull(T9.findInWords("Aлиса", "24"))
        // A word starting on no key breaks the run of initials
        assertTrue(!T9.matchesInitials("Jan Шмидт Kowalski", "55"))
    }

    @Test
    fun onlyDigitsArePlainT9Queries() {
        assertTrue(T9.isQuery("2"))
        assertTrue(T9.isQuery("+48"))
        assertFalse(T9.isQuery(""))
        assertFalse(T9.isQuery("+"))
        assertFalse(T9.isQuery("*21#"))
        assertFalse(T9.isQuery("12,3"))
    }
}
