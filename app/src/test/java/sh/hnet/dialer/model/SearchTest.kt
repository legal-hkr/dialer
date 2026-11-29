package sh.hnet.dialer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    private fun contact(id: Long, name: String, vararg fields: SearchField): BookContact {
        val phones = fields.filter { it.kind == MatchKind.PHONE }.mapIndexed { i, f -> PhoneEntry(id * 10 + i, f.value, f.value, f.type, null, false) }
        return BookContact(ContactRow(id, "k$id", name, name, null, false), phones, fields.toList())
    }

    private val lukasz = contact(1, "Łukasz Świątek", SearchField(MatchKind.PHONE, "+48 601 234 567", 2))
    private val lukas = contact(2, "Lukas Podolski", SearchField(MatchKind.NICKNAME, "Poldi"), SearchField(MatchKind.PHONE, "602 000 000", 2))
    private val anna = contact(3, "Anna Kowalska", SearchField(MatchKind.COMPANY, "Urząd Miasta Poznania"), SearchField(MatchKind.PHONE, "22 610 44 18", 1))
    private val all = listOf(lukasz, lukas, anna)

    @Test
    fun numbersMatchWithAndWithoutSpacesAndTheCountryCode() {
        for (query in listOf("60123", "601 23", "+4860123", "48601234")) {
            assertEquals(query, listOf(1L), Search.find(all, query, "48").map { it.contact.row.id })
        }
    }

    @Test
    fun theHighlightCoversTheMatchedDigitsOfTheShownNumber() {
        val range = Search.findNumber("+48 601 234 567", "601 23", "48")
        assertEquals("601 23", "+48 601 234 567".substring(range!!))
    }

    @Test
    fun aQueryWithoutMarksMatchesLettersWithThem() {
        assertEquals(listOf(1L, 2L), Search.find(all, "lukas", "48").map { it.contact.row.id })
        assertEquals(listOf(1L), Search.find(all, "swiatek", "48").map { it.contact.row.id })
        assertEquals(listOf(1L), Search.find(all, "Ł", "48").map { it.contact.row.id })
    }

    @Test
    fun nameMatchesComeBeforeTheCompany() {
        val results = Search.find(listOf(anna, lukas), "po", "48")
        // Anna's company ("Poznania") is another field, Lukas's name is a name
        assertEquals(listOf(2L, 3L), results.map { it.contact.row.id })
        assertTrue(results[0].inNames)
        assertEquals(MatchKind.COMPANY, results[1].field?.kind)
    }

    @Test
    fun textMatchesAtTheStartOfAWordOnly() {
        assertTrue(Search.find(all, "ukasz", "48").isEmpty())
        assertNull(Search.findText("Pokój 12", "12x"))
        assertTrue(!Search.isNumberQuery("12"))
        assertTrue(Search.isNumberQuery("(22) 123"))
    }

    @Test
    fun aNationalNumberWithItsTrunkPrefixFindsTheInternationalOne() {
        // The UK's 0 before the national number; Poland has none
        assertTrue(Search.findNumber("+44 7700 900123", "07700 900", "44") != null)
        assertTrue(Search.findNumber("+49 30 1234567", "030 1234", "49") != null)
        assertNull(Search.findNumber("+48 601 234 567", "0601", "48"))
        // Only as the national number's start: Cologne's 0221 isn't any 221
        assertNull(Search.findNumber("+49 89 221 5000", "0221", "49"))
        assertTrue(Search.findNumber("+49 221 1234567", "0221", "49") != null)
        // A number stored nationally without the prefix (the US): the query's start is the number's
        assertTrue(Search.findNumber("(212) 555-0123", "1212555", "1") != null)
    }
}
