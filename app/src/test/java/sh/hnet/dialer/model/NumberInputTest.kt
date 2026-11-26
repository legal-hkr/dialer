package sh.hnet.dialer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberInputTest {

    private fun typed(text: String) = text.fold(NumberInput()) { input, c -> input.insert(c.toString()) }

    @Test
    fun `typing appends at the cursor`() {
        val input = typed("601").placeCursor(1).insert("9")
        assertEquals("6901", input.text)
        assertEquals(2, input.cursor)
        assertTrue(input.cursorPlaced)
    }

    @Test
    fun `delete removes the character before the cursor`() {
        assertEquals(NumberInput("601", 3), typed("6012").backspace())
        assertEquals("612", typed("6012").placeCursor(2).backspace().text)
        assertEquals(typed("601").placeCursor(0), typed("601").placeCursor(0).backspace())
    }

    @Test
    fun `emptied the field forgets the cursor`() {
        val input = typed("6").placeCursor(1).backspace()
        assertEquals(NumberInput(), input)
        assertFalse(input.cursorPlaced)
    }

    @Test
    fun `long press on 0 types plus only where a number can start with it`() {
        assertEquals("+", NumberInput().plus().text)
        assertEquals("+48", NumberInput().plus().insert("48").text)
        assertEquals("480", typed("48").plus().text)
        assertEquals("+048", typed("+48").placeCursor(0).plus().text)
    }

    @Test
    fun `paste keeps digits, codes, pauses and waits, drops letters`() {
        assertEquals("124221580,3", NumberInput().insert("tel. 12-422-15-80, wew. 3").text)
        assertEquals("+48601234567", NumberInput().insert("+48 601 234 567").text)
        assertEquals("*100#", NumberInput().insert("*100#").text)
        assertEquals("1800", NumberInput().insert("1800FLOWERS").text)
    }

    @Test
    fun `plus survives only at the very start`() {
        assertEquals("48601", NumberInput().insert("48").insert("60+1").text)
        assertEquals("48601", typed("48").insert("+601").text)
        assertEquals("+48", NumberInput().insert("++48").text)
    }

    @Test
    fun `nothing goes before a leading plus`() {
        val input = typed("+48601").placeCursor(0)
        assertEquals(1, input.cursor)
        assertEquals("+548601", input.insert("5").text)
    }

    @Test
    fun `tel links lose their parameters and keep pauses and waits`() {
        assertEquals("+48123", NumberInput.ofTelUri("+48123;phone-context=+48").text)
        assertEquals("123,456", NumberInput.ofTelUri("123p456").text)
        assertEquals("123;456", NumberInput.ofTelUri("123W456").text)
        assertEquals("123;456", NumberInput.ofTelUri("123;456").text)
        assertEquals("123,,9", NumberInput.ofTelUri("123;isub=7;postd=pp9").text)
        assertEquals("*100#", NumberInput.ofTelUri("*100#").text)
        assertEquals("123,9", NumberInput.ofTelUri("123;postd=9").text)
        // Letters of a vanity number are not pauses and waits
        assertEquals("1800", NumberInput.ofTelUri("1-800-FLOWERS").text)
    }

    @Test
    fun `a number from outside keeps its dialable characters`() {
        assertEquals(NumberInput("+48601234567", 12), NumberInput.of(" +48 601-234-567 "))
    }

    @Test
    fun storedNumbersKeepTheMeaningOfTheirLetters() {
        assertEquals("18003569377", NumberInput.ofStored("1-800-FLOWERS").text)
        assertEquals("226104418,123", NumberInput.ofStored("22 610 44 18 p123").text)
        assertEquals("226104418;123", NumberInput.ofStored("226104418w123").text)
        assertEquals("226104418,123", NumberInput.ofStored("22 610 44 18 x123").text)
        assertEquals("+48601234567", NumberInput.ofStored("+48 601 234 567").text)
        assertEquals("19269", NumberInput.ofStored("1-XBOX").text)
        // Letters decided per word: a word after digits is a vanity word, not a pause or a wait
        assertEquals("180074992", NumberInput.ofStored("1800PIZZA").text)
        assertEquals("18009256278", NumberInput.ofStored("1 800 WALMART").text)
        assertEquals("18009269", NumberInput.ofStored("1 800 XBOX").text)
        // Extension words before digits
        assertEquals("226104418,12", NumberInput.ofStored("22 610 44 18 wew. 12").text)
        assertEquals("226104418,123", NumberInput.ofStored("22 610 44 18 ext. 123").text)
        assertEquals("123,456;789", NumberInput.ofStored("123p456w789").text)
    }
}
