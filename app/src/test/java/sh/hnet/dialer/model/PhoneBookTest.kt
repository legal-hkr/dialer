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

    @Test
    fun theIndexAgreesWithTheOwnerSearch() {
        // Recents and the notifications go through the index, the keypad through owner(): the same contact for a number either way
        val anna = contact(phone(1, "+48 601 234 567"))
        val piotr = BookContact(ContactRow(2, "p", "Piotr", "Piotr", null, false), listOf(phone(2, "601 234 567"), phone(3, "12 345 67 89")), emptyList())
        val contacts = listOf(anna, piotr)
        val index = PhoneBook.ownerIndex(contacts)
        for (number in listOf("+48601234567", "601234567", "0048 601 234 567", "123456789", "12345", "")) {
            assertEquals(number, PhoneBook.owner(contacts, number)?.first?.row?.id, index[PhoneBook.numberKey(number)]?.first?.row?.id)
        }
        // The first contact with the number wins in both
        assertEquals(1L, index[PhoneBook.numberKey("601234567")]?.first?.row?.id)
    }
}
