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

    @Test
    fun pasteTakesTheFirstNumberOutOfText() {
        // A number alone as it is (its signs drop on insert), codes and pauses too
        assertEquals("+48 601 234 567", PhoneNumbers.pasted("+48 601 234 567", "PL"))
        assertEquals("*100#", PhoneNumbers.pasted("*100#", "PL"))
        assertEquals("22 123 45 67,,12", PhoneNumbers.pasted("22 123 45 67,,12", "PL"))
        // Around an address: the number, not the house number
        assertEquals("22 123 45 67", PhoneNumbers.pasted("ul. Długa 5, tel. 22 123 45 67", "pl"))
        assertEquals("+49 30 1234567", PhoneNumbers.pasted("Büro: +49 30 1234567 (Mo–Fr)", "PL"))
        // No valid number in it: a code, else a run of three digits or more (an emergency number isn't a valid one), else nothing
        assertEquals("*100#", PhoneNumbers.pasted("Doładowanie: *100#", "PL"))
        assertEquals("112", PhoneNumbers.pasted("tel. 112", "PL"))
        assertEquals("", PhoneNumbers.pasted("pokój 12", "PL"))
        // A date or a postcode is no short number
        assertEquals("", PhoneNumbers.pasted("Spotkanie 29.11.2026, 00-950 Warszawa", "PL"))
        assertEquals("19191", PhoneNumbers.pasted("Taxi: 19191", "PL"))
        // In the US a year is a valid short number (a carrier's code): a date there is no number either, nor a time
        assertEquals("", PhoneNumbers.pasted("Spotkanie 29.11.2026, 00-950 Warszawa", "US"))
        assertEquals("311", PhoneNumbers.pasted("City services: 311", "US"))
        assertEquals("", PhoneNumbers.pasted("Spotkanie 12.05 o 14:30", "PL"))
        assertEquals("911", PhoneNumbers.pasted("Emergency: 911.", "US"))
        assertEquals("112", PhoneNumbers.pasted("Numer alarmowy: 112.", "PL"))
    }

    @Test
    fun pausesAndWaitsAreSplitOffForFormatting() {
        assertEquals("+48 22 123 45 67" to ",,12", PhoneNumbers.splitPostDial("+48 22 123 45 67,,12"))
        assertEquals("601234567" to ";99", PhoneNumbers.splitPostDial("601234567;99"))
        assertEquals("601234567" to "", PhoneNumbers.splitPostDial("601234567"))
    }
}
