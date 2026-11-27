package sh.hnet.dialer.model

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneNumbersTest {

    private val polish = Locale.forLanguageTag("pl-PL")

    @Test
    fun `numbers are grouped as their country writes them while typed`() {
        assertEquals("601 234 567", PhoneNumbers.formatTyped("601234567", "pl"))
        assertEquals("+48 601 234 567", PhoneNumbers.formatTyped("+48601234567", "pl"))
        assertEquals("+49 30 123456", PhoneNumbers.formatTyped("+4930123456", "pl"))
    }

    @Test
    fun `codes, pauses and waits stay as typed`() {
        assertEquals("*100#", PhoneNumbers.formatTyped("*100#", "pl"))
        assertEquals("601234567,3", PhoneNumbers.formatTyped("601234567,3", "pl"))
    }

    @Test
    fun `the cursor counts typed characters, not the formatting`() {
        val formatted = "601 234 567"
        assertEquals(0, PhoneNumbers.formattedIndex(formatted, 0))
        assertEquals(3, PhoneNumbers.formattedIndex(formatted, 3))
        assertEquals(5, PhoneNumbers.formattedIndex(formatted, 4))
        assertEquals(formatted.length, PhoneNumbers.formattedIndex(formatted, 9))
        assertEquals(3, PhoneNumbers.typedIndex(formatted, 4))
        assertEquals(9, PhoneNumbers.typedIndex(formatted, 99))
        // Each typed index survives the round trip
        (0..9).forEach { assertEquals(it, PhoneNumbers.typedIndex(formatted, PhoneNumbers.formattedIndex(formatted, it))) }
    }

    @Test
    fun `a domestic landline shows its place`() {
        assertEquals("Kraków", PhoneNumbers.place("124221580", "pl", polish))
        assertEquals("Kraków", PhoneNumbers.place("+48124221580", "pl", polish))
    }

    @Test
    fun `a domestic mobile shows nothing`() {
        assertNull(PhoneNumbers.place("601234567", "pl", polish))
        assertNull(PhoneNumbers.place("+48601234567", "PL", polish))
    }

    @Test
    fun `a foreign number shows its country in the phone's language`() {
        assertEquals("Niemcy", PhoneNumbers.place("+4930123456", "pl", polish))
        assertEquals("Wielka Brytania", PhoneNumbers.place("+442079460958", "pl", polish))
        assertEquals("Germany", PhoneNumbers.place("+4930123456", "pl", Locale.US))
    }

    @Test
    fun `an invalid number shows nothing`() {
        assertNull(PhoneNumbers.place("12345", "pl", polish))
        assertNull(PhoneNumbers.place("abc", "pl", polish))
    }

    @Test
    fun `a number without a code invalid on the network is read in the phone's region`() {
        PhoneNumbers.homeRegion = "PL"
        try {
            // A Polish mobile typed on a US network: Poland, not nothing
            assertEquals("PL", PhoneNumbers.regionOf("600100200", "us"))
            assertEquals("Polska", PhoneNumbers.countryName("600100200", "us", polish))
            assertEquals("Kraków", PhoneNumbers.place("124221580", "us", polish))
            // Valid on the network, or with its own code: the network's
            assertEquals("us", PhoneNumbers.regionOf("2125550100", "us"))
            assertEquals("us", PhoneNumbers.regionOf("+4930123456", "us"))
            // Valid nowhere: the network's
            assertEquals("us", PhoneNumbers.regionOf("12345", "us"))
        } finally {
            PhoneNumbers.homeRegion = null
        }
    }
}
