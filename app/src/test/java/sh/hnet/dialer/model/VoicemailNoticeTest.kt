package sh.hnet.dialer.model

import org.junit.Assert.assertEquals
import org.junit.Test

class VoicemailNoticeTest {
    private fun show(count: Int?, alert: Boolean = true, noNumber: Boolean = false, forget: Boolean = true) = VoicemailNotice.Show(count, alert, noNumber, forget)

    @Test
    fun countZeroTakesItAwayEvenWhenDismissed() {
        assertEquals(VoicemailNotice.Clear, VoicemailNotices.decide(0, refresh = false, dismissed = true, hasCallIntent = true, hasSettingsIntent = false))
        assertEquals(VoicemailNotice.Clear, VoicemailNotices.decide(0, refresh = true, dismissed = false, hasCallIntent = false, hasSettingsIntent = false))
    }

    @Test
    fun newsAlertsAndForgetsADismissal() {
        assertEquals(show(3), VoicemailNotices.decide(3, refresh = false, dismissed = true, hasCallIntent = true, hasSettingsIntent = false))
        // A second voicemail while the first shows: news again, it sounds
        assertEquals(show(null), VoicemailNotices.decide(null, refresh = false, dismissed = false, hasCallIntent = true, hasSettingsIntent = false))
    }

    @Test
    fun aRefreshIsSilentAndDoesntBringBackADismissal() {
        assertEquals(VoicemailNotice.Stay, VoicemailNotices.decide(2, refresh = true, dismissed = true, hasCallIntent = true, hasSettingsIntent = false))
        assertEquals(show(2, alert = false, forget = false), VoicemailNotices.decide(2, refresh = true, dismissed = false, hasCallIntent = true, hasSettingsIntent = false))
    }

    @Test
    fun countsShownOnlyWhenTheyMeanAnumber() {
        // One is "New voicemail", 255 is CPHS's "unknown", none is "some"
        assertEquals(show(null), VoicemailNotices.decide(1, refresh = false, dismissed = false, hasCallIntent = true, hasSettingsIntent = false))
        assertEquals(show(null), VoicemailNotices.decide(255, refresh = false, dismissed = false, hasCallIntent = true, hasSettingsIntent = false))
        assertEquals(show(254), VoicemailNotices.decide(254, refresh = false, dismissed = false, hasCallIntent = true, hasSettingsIntent = false))
    }

    @Test
    fun onlyTheSettingsIntentMeansNoNumber() {
        assertEquals(show(null, noNumber = true), VoicemailNotices.decide(null, refresh = false, dismissed = false, hasCallIntent = false, hasSettingsIntent = true))
        assertEquals(show(null, noNumber = false), VoicemailNotices.decide(null, refresh = false, dismissed = false, hasCallIntent = false, hasSettingsIntent = false))
    }

    @Test
    fun simsNoLongerActiveLoseTheirNotifications() {
        val shown = listOf("com.android.phone/com.android.services.telephony.TelephonyConnectionService/1", "com.android.phone/com.android.services.telephony.TelephonyConnectionService/2", "voicemail")
        assertEquals(listOf(shown[1]), VoicemailNotices.orphans(shown, setOf("1"), keep = "voicemail"))
        assertEquals(emptyList<String>(), VoicemailNotices.orphans(shown, setOf("1", "2"), keep = "voicemail"))
    }
}
