package sh.hnet.dialer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sh.hnet.dialer.model.RememberedSim

class SimMemoryFormatTest {
    @Test
    fun aRememberedSimComesBackAsItWasStored() {
        for (sim in listOf(RememberedSim("0r1-ABC", "com.android.phone/.TelephonyConnectionService/89480", 2, "Play"), RememberedSim("k", "a/b", null, ""))) {
            assertEquals(sim, SimMemory.decode(sim.lookupKey, SimMemory.encode(sim)))
        }
    }

    @Test
    fun aDamagedEntryIsLeftOut() {
        assertNull(SimMemory.decode("k", ""))
        assertNull(SimMemory.decode("k", "only-a-key"))
        assertNull(SimMemory.decode("k", "\u001F2\u001FPlay"))
    }
}
