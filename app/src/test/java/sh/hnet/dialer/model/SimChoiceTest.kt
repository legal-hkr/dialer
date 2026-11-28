package sh.hnet.dialer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SimChoiceTest {
    private val orange = SimAccount("tel/0", "Orange", 1, esim = false, number = "+48600100200", enabled = true)
    private val play = SimAccount("tel/1", "Play", 2, esim = true, number = null, enabled = true)
    private val both = listOf(orange, play)

    private fun remembered(key: String, slot: Int? = null, name: String = "") = RememberedSim("anna", key, slot, name)

    @Test
    fun `one account never chooses`() {
        assertEquals(SimPick.Only, SimChoice.pick(listOf(orange), remembered("tel/1"), null))
        assertEquals(SimPick.Only, SimChoice.pick(emptyList(), null, null))
    }

    @Test
    fun `the remembered SIM wins over the system's default`() {
        assertEquals(SimPick.Account("tel/1", remembered = true), SimChoice.pick(both, remembered("tel/1"), "tel/0"))
    }

    @Test
    fun `without a remembered SIM the default, else the sheet`() {
        assertEquals(SimPick.Account("tel/0", remembered = false), SimChoice.pick(both, null, "tel/0"))
        assertEquals(SimPick.Ask, SimChoice.pick(both, null, null))
        // A default that is no longer in the phone
        assertEquals(SimPick.Ask, SimChoice.pick(both, null, "tel/9"))
    }

    @Test
    fun `a remembered SIM that is gone or off falls back`() {
        assertEquals(SimPick.Account("tel/0", remembered = false), SimChoice.pick(both, remembered("tel/9"), "tel/0"))
        val off = listOf(orange, play.copy(enabled = false))
        assertEquals(SimPick.Ask, SimChoice.pick(off, remembered("tel/1"), null))
    }

    @Test
    fun `a remembered SIM is found again by slot and name after a restore`() {
        val restored = remembered("other/5", slot = 2, name = "Play")
        assertEquals(play, SimChoice.resolve(restored, both))
        // The same slot with another SIM in it is not the one
        assertNull(SimChoice.resolve(remembered("other/5", slot = 2, name = "Plus"), both))
    }

    @Test
    fun `accounts in slot order`() {
        val other = SimAccount("sip/1", "SIP", null, esim = false, number = null, enabled = true)
        assertEquals(listOf(orange, play, other), SimChoice.ordered(listOf(other, play, orange)))
    }
}
