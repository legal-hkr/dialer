package sh.hnet.dialer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DialStringTest {

    private val emergency = setOf("112", "997", "998", "999")
    private fun onCall(text: String) = DialString.onCall(text) { it in emergency }

    @Test
    fun `emergency numbers come before every code rule`() {
        assertEquals(DialAction.Emergency("112"), onCall("112"))
        assertEquals(DialAction.Emergency("999"), onCall("999"))
    }

    @Test
    fun `device codes act when typed`() {
        assertEquals(DialAction.DeviceInfo, DialString.onTyped("*#06#"))
        assertEquals(DialAction.Regulatory, DialString.onTyped("*#07#"))
        assertNull(DialString.onTyped("*#06"))
        assertNull(DialString.onTyped("*#060#"))
    }

    @Test
    fun `secret codes act when typed and pass only their inner part`() {
        assertEquals(DialAction.SecretCode("4636"), DialString.onTyped("*#*#4636#*#*"))
        assertNull(DialString.onTyped("*#*#4636#*#"))
        assertNull(DialString.onTyped("*#*##*#*"))
    }

    @Test
    fun `pin codes go to the system's handler`() {
        assertEquals(DialAction.PinCode("**04*1234*5678*5678#"), onCall("**04*1234*5678*5678#"))
        assertEquals(DialAction.PinCode("**052*12345678*1234*1234#"), onCall("**052*12345678*1234*1234#"))
        // Not finished: a code to the network as anything else ending in #
        assertEquals(DialAction.Number("**04*1234"), onCall("**04*1234"))
    }

    @Test
    fun `ussd and other mmi codes are placed as codes`() {
        assertEquals(DialAction.Code("*100#"), onCall("*100#"))
        assertEquals(DialAction.Code("*#21#"), onCall("*#21#"))
        assertEquals(DialAction.Code("##002#"), onCall("##002#"))
    }

    @Test
    fun `numbers, also with a prefix code, pauses and waits`() {
        assertEquals(DialAction.Number("601234567"), onCall("601234567"))
        assertEquals(DialAction.Number("#31#601234567"), onCall("#31#601234567"))
        assertEquals(DialAction.Number("+48124221580,3;12"), onCall("+48124221580,3;12"))
    }

    @Test
    fun `nothing typed is nothing to call`() {
        assertNull(onCall(""))
    }
}
