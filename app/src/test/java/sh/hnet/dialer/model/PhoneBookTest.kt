package sh.hnet.dialer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneBookTest {
    private fun phone(id: Long, number: String, isDefault: Boolean = false) = PhoneEntry(id, number, number, 2, null, isDefault)

    private fun contact(vararg phones: PhoneEntry) = BookContact(ContactRow(1, "k", "Anna Nowak", "Nowak Anna", null, false), phones.toList(), emptyList())

    @Test
    fun theSameNumberTwiceShowsOnceTheDefaultWinning() {
        val phones = PhoneBook.distinct(listOf(phone(1, "+48 601 234 567"), phone(2, "601234567", isDefault = true), phone(3, "22 610 44 18")))
        assertEquals(listOf(2L, 3L), phones.map { it.dataId })
    }

    @Test
    fun callTargetIsTheDefaultOrTheOnlyNumber() {
        assertEquals(2L, contact(phone(1, "601"), phone(2, "602", isDefault = true)).callTarget?.dataId)
        assertEquals(1L, contact(phone(1, "601")).callTarget?.dataId)
        // Several and no default: the menu asks
        assertNull(contact(phone(1, "601"), phone(2, "602")).callTarget)
        assertEquals(1L, contact(phone(1, "601"), phone(2, "602")).shownPhone?.dataId)
    }

    @Test
    fun theOwnerOfATypedNumberWithOrWithoutTheCountryCode() {
        val anna = contact(phone(1, "+48 601 234 567"))
        assertEquals(1L, PhoneBook.owner(listOf(anna), "601234567")?.second?.dataId)
        assertEquals(1L, PhoneBook.owner(listOf(anna), "+48601234567")?.second?.dataId)
        assertNull(PhoneBook.owner(listOf(anna), "60123"))
    }
}
