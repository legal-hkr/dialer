package sh.hnet.dialer.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneProblemsTest {

    private val normal = PhoneSignals(airplaneMode = false, sim = SimCard.READY, inService = true, wifiCalling = true)

    @Test
    fun `no card while calls go out, also over Wi-Fi alone`() {
        assertNull(PhoneProblems.of(normal))
        assertNull(PhoneProblems.of(normal.copy(wifiCalling = false)))
        assertNull(PhoneProblems.of(normal.copy(inService = false)))
    }

    @Test
    fun `airplane mode tells Wi-Fi calling apart (the owner's readings of 26 Nov 2026)`() {
        assertEquals(PhoneProblem.AIRPLANE_WIFI_CALLING, PhoneProblems.of(normal.copy(airplaneMode = true, inService = false, wifiCalling = true)))
        assertEquals(PhoneProblem.AIRPLANE, PhoneProblems.of(normal.copy(airplaneMode = true, inService = false, wifiCalling = false)))
    }

    @Test
    fun `no service without Wi-Fi calling`() {
        assertEquals(PhoneProblem.NO_SERVICE, PhoneProblems.of(normal.copy(inService = false, wifiCalling = false)))
    }

    @Test
    fun `the SIM comes first`() {
        assertEquals(PhoneProblem.NO_SIM, PhoneProblems.of(normal.copy(sim = SimCard.ABSENT, airplaneMode = true)))
        assertEquals(PhoneProblem.SIM_LOCKED, PhoneProblems.of(normal.copy(sim = SimCard.LOCKED, inService = false, wifiCalling = false)))
    }

    @Test
    fun `with two SIMs one that works is enough, a card only when none can`() {
        assertEquals(SimCard.READY, PhoneProblems.simOf(listOf(SimCard.ABSENT, SimCard.READY)))
        assertEquals(SimCard.READY, PhoneProblems.simOf(listOf(SimCard.LOCKED, SimCard.READY)))
        assertEquals(SimCard.LOCKED, PhoneProblems.simOf(listOf(SimCard.LOCKED, SimCard.ABSENT)))
        assertEquals(SimCard.ABSENT, PhoneProblems.simOf(listOf(SimCard.ABSENT, SimCard.ABSENT)))
        assertEquals(SimCard.ABSENT, PhoneProblems.simOf(emptyList()))
        assertEquals(SimCard.OTHER, PhoneProblems.simOf(listOf(SimCard.OTHER, SimCard.ABSENT)))
    }
}
