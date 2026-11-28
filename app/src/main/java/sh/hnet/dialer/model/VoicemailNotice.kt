package sh.hnet.dialer.model

/** What a voicemail broadcast from Telephony (MWI) does to a SIM's notification (SPEC §17.2, §19.2); pure, tested on the JVM. */
sealed interface VoicemailNotice {
    /** The messages were heard (count 0): taken away; the user's dismissal stays (only news shows it again). */
    data object Clear : VoicemailNotice

    /** A refresh of a notification the user took away: nothing shown. */
    data object Stay : VoicemailNotice

    /**
     * Shown: with [count] in the title when known, sounding only on news ([alert]), saying the number
     * isn't set when Telephony gave only the settings intent ([noNumber]); news forgets a dismissal.
     */
    data class Show(val count: Int?, val alert: Boolean, val noNumber: Boolean, val forgetDismissal: Boolean) : VoicemailNotice
}

object VoicemailNotices {
    /** A count the network gives when it doesn't know (CPHS) or caps at (TS 23.040). */
    const val UNKNOWN_COUNT = 255

    /**
     * The decision for one broadcast.
     *
     * @param count Telephony's count; null when it gave none (the network said only "some")
     * @param refresh Telephony repeats the state (a SIM or carrier change, a new number, the other SIM's news)
     * @param dismissed The user took this SIM's notification away since the last news
     */
    fun decide(count: Int?, refresh: Boolean, dismissed: Boolean, hasCallIntent: Boolean, hasSettingsIntent: Boolean): VoicemailNotice = when {
        count == 0 -> VoicemailNotice.Clear
        refresh && dismissed -> VoicemailNotice.Stay
        else -> VoicemailNotice.Show(
            count = count?.takeIf { it in 2 until UNKNOWN_COUNT },
            alert = !refresh,
            noNumber = !hasCallIntent && hasSettingsIntent,
            forgetDismissal = !refresh,
        )
    }

    /**
     * The shown notifications' tags whose SIM is no longer active: a SIM's tag ends in its account id,
     * which for a SIM is its subscription id; [keep] (the notification of no SIM) is never one.
     */
    fun orphans(shown: Collection<String>, activeSubscriptions: Set<String>, keep: String): List<String> =
        shown.filter { it != keep && it.substringAfterLast('/') !in activeSubscriptions }
}
