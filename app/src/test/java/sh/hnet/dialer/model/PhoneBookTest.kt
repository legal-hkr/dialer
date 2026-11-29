package sh.hnet.dialer.model

import com.google.i18n.phonenumbers.PhoneNumberUtil
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneBookTest {
    private fun phone(id: Long, number: String, isDefault: Boolean = false) = PhoneEntry(id, number, number, 2, null, isDefault)

    private fun contact(vararg phones: PhoneEntry) = BookContact(ContactRow(1, "k", "Anna Nowak", "Nowak Anna", null, false), phones.toList(), emptyList())

    @Test
    fun theSameNumberTwiceShowsOnceTheDefaultWinning() {
        PhoneBook.region = "PL"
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

    @After
    fun noRegion() {
        PhoneBook.region = ""
    }

    @Test
    fun aPauseOrAnExtensionIsNoPartOfTheKey() {
        PhoneBook.region = "PL"
        assertEquals("+48221234567", PhoneBook.numberKey("+48 22 123 45 67,,12"))
        assertEquals("+48221234567", PhoneBook.numberKey("22 123 45 67;99"))
        assertEquals("+48221234567", PhoneBook.numberKey("+48 22 123 45 67 wew. 12"))
        val office = BookContact(ContactRow(3, "o", "Biuro", "Biuro", null, false), listOf(phone(5, "+48 22 123 45 67,,12")), emptyList())
        assertEquals(5L, PhoneBook.owner(listOf(office), "+48221234567")?.second?.dataId)
        assertEquals(5L, PhoneBook.ownerIndex(listOf(office))["221234567"]?.second?.dataId)
    }

    @Test
    fun aShortNationalNumberHasOneKeyWithAndWithoutItsCode() {
        // Denmark, Austria, Germany: national numbers of eight digits or fewer, once told apart by their last nine digits
        val util = PhoneNumberUtil.getInstance()
        for (region in listOf("DK", "AT", "DE", "SE", "PL", "GB", "US")) {
            PhoneBook.region = region
            val example = util.getExampleNumber(region)
            val national = util.format(example, PhoneNumberUtil.PhoneNumberFormat.NATIONAL)
            val international = util.format(example, PhoneNumberUtil.PhoneNumberFormat.INTERNATIONAL)
            assertEquals(region, PhoneBook.numberKey(international), PhoneBook.numberKey(national))
            assertTrue(region, PhoneBook.same(international, national))
        }
    }

    @Test
    fun numbersThatOnlyEndAlikeAreNotOne() {
        // US numbers of two area codes with the same seven digits: once one row and one contact
        PhoneBook.region = "US"
        assertNotEquals(PhoneBook.numberKey("+1 212 736 5000"), PhoneBook.numberKey("+1 312 736 5000"))
        assertFalse(PhoneBook.same("+1 212 736 5000", "(312) 736-5000"))
        val ny = BookContact(ContactRow(4, "n", "New York", "New York", null, false), listOf(phone(6, "+1 212 736 5000")), emptyList())
        assertNull(PhoneBook.owner(listOf(ny), "+13127365000"))
        assertNull(PhoneBook.ownerIndex(listOf(ny))["+13127365000"])
        assertEquals(6L, PhoneBook.owner(listOf(ny), "212-736-5000")?.second?.dataId)
    }

    @Test
    fun aNumberThatCantBeReadIsStillMatchedByItsLastDigits() {
        PhoneBook.region = "PL"
        // A stored number libphonenumber doesn't take as valid, and a call from it with the code
        val odd = BookContact(ContactRow(5, "x", "Stary numer", "Stary numer", null, false), listOf(phone(7, "0 601 234 56")), emptyList())
        val keys = PhoneBook.keysOf("0 601 234 56")
        assertFalse(keys.exact)
        assertEquals(7L, PhoneBook.ownerIndex(listOf(odd))["060123456"]?.second?.dataId)
        // A person's numbers find calls either way
        val person = listOf("+48 601 234 567", "0 601 234 56")
        assertTrue(PhoneBook.isCallOf(person, PhoneBook.numberKey("601234567"), "601234567"))
        assertTrue(PhoneBook.isCallOf(person, PhoneBook.numberKey("060123456"), "060123456"))
        assertFalse(PhoneBook.isCallOf(person, PhoneBook.numberKey("+48601234568"), "+48601234568"))
    }

    @Test
    fun aShortNumberFindsItsContactOnlyWhole() {
        PhoneBook.region = "PL"
        val taxi = BookContact(ContactRow(6, "t", "Taxi", "Taxi", null, false), listOf(phone(8, "19191")), emptyList())
        assertEquals(8L, PhoneBook.owner(listOf(taxi), "19 191")?.second?.dataId)
        assertEquals(8L, PhoneBook.ownerIndex(listOf(taxi))["19191"]?.second?.dataId)
        assertNull(PhoneBook.owner(listOf(taxi), "1919"))
        assertNull(PhoneBook.owner(listOf(taxi), "+48 22 191 91"))
        // Too short to say anything
        assertNull(PhoneBook.owner(listOf(BookContact(ContactRow(7, "s", "S", "S", null, false), listOf(phone(9, "12")), emptyList())), "12"))
    }

    @Test
    fun aCodeIsNoOnesNumber() {
        PhoneBook.region = "PL"
        assertFalse(PhoneBook.keysOf("*100#").exact)
    }

    @Test
    fun aNationalNumberReadInTheWrongCountryStillFindsItsContact() {
        // A Polish contact stored without +48 on a phone whose region is Germany's (a German SIM): read as +49 609 111 222, valid there too
        PhoneBook.region = "DE"
        val friend = BookContact(ContactRow(8, "f", "Kasia", "Kasia", null, false), listOf(phone(10, "609 111 222")), emptyList())
        assertTrue(PhoneBook.keysOf("609 111 222").exact)
        assertTrue(PhoneBook.same("609 111 222", "+48609111222"))
        assertEquals(10L, PhoneBook.owner(listOf(friend), "+48609111222")?.second?.dataId)
        // Two numbers both written with their codes are what they say (00 is a code too)
        assertFalse(PhoneBook.same("+49 609 111 222", "+48609111222"))
        assertFalse(PhoneBook.same("0049 609 111 222", "+48609111222"))
        // The person page finds the call the same way
        assertTrue(PhoneBook.isCallOf(listOf("609 111 222"), PhoneBook.numberKey("+48609111222"), "+48609111222"))
    }

    @Test
    fun aPersonsUnreadableNumberFindsItsCallsAlsoOnceTheHistoryGaveThemACode() {
        PhoneBook.region = "PL"
        // A Ukrainian number stored as dialed there, called from Poland: the history unifies the dialed call with the one that came with +380
        val dialed = CallEntry(1, "0671234567", Presentation.ALLOWED, CallKind.OUTGOING, 0)
        val came = CallEntry(2, "+380671234567", Presentation.ALLOWED, CallKind.INCOMING, 1)
        for (call in Recents.unified(listOf(dialed, came))) assertTrue(call.number, PhoneBook.isCallOf(listOf("067 123 4567"), call.numberKey, call.number))
    }
}
