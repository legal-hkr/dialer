package sh.hnet.dialer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.dialer.model.VoicemailSource.Configuration

class VoicemailStatusTest {
    private fun source(configuration: Configuration, occupied: Int? = null, total: Int? = null) = VoicemailSource("carrier.vvm", configuration, occupied, total)

    @Test
    fun aFullMailboxComesFirst() {
        val full = source(Configuration.OK, 20, 20)
        assertEquals(VoicemailProblem.FULL to full, VoicemailStatuses.problem(listOf(source(Configuration.FAILED), full)))
    }

    @Test
    fun aFailedSetupBeforeOneUnderWay() {
        assertEquals(VoicemailProblem.FAILED, VoicemailStatuses.problem(listOf(source(Configuration.CONFIGURING), source(Configuration.FAILED)))?.first)
        assertEquals(VoicemailProblem.ACTIVATING, VoicemailStatuses.problem(listOf(source(Configuration.CONFIGURING)))?.first)
    }

    @Test
    fun noProblemWithRoomOrUnknownQuota() {
        assertNull(VoicemailStatuses.problem(listOf(source(Configuration.OK, 3, 20))))
        assertNull(VoicemailStatuses.problem(listOf(source(Configuration.OK, 20, null))))
        assertNull(VoicemailStatuses.problem(listOf(source(Configuration.OK, 0, 0))))
        assertNull(VoicemailStatuses.problem(emptyList()))
    }

    @Test
    fun theFilterShowsWithASourceSetUpOrUnderWay() {
        assertTrue(VoicemailStatuses.hasVisualVoicemail(listOf(source(Configuration.OK))))
        assertTrue(VoicemailStatuses.hasVisualVoicemail(listOf(source(Configuration.CONFIGURING))))
        assertTrue(VoicemailStatuses.hasVisualVoicemail(listOf(source(Configuration.FAILED))))
        assertFalse(VoicemailStatuses.hasVisualVoicemail(listOf(source(Configuration.OTHER))))
        assertFalse(VoicemailStatuses.hasVisualVoicemail(emptyList()))
    }
}
