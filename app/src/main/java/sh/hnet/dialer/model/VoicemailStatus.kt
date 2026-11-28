package sh.hnet.dialer.model

/**
 * A visual voicemail source's state, as it writes it to the system's voicemail storage
 * (`VoicemailContract.Status`): its package, how far its setup got, and the mailbox's quota.
 */
data class VoicemailSource(val sourcePackage: String, val configuration: Configuration, val quotaOccupied: Int?, val quotaTotal: Int?) {
    enum class Configuration { OK, CONFIGURING, FAILED, OTHER }
}

/** What the Voicemail filter says above its messages (SPEC §17.3); pure, tested on the JVM. */
enum class VoicemailProblem { FULL, ACTIVATING, FAILED }

object VoicemailStatuses {
    /** The first problem of the sources, most pressing first: a full mailbox, then a failed setup, then one under way. */
    fun problem(sources: List<VoicemailSource>): Pair<VoicemailProblem, VoicemailSource>? {
        sources.firstOrNull { full(it) }?.let { return VoicemailProblem.FULL to it }
        sources.firstOrNull { it.configuration == VoicemailSource.Configuration.FAILED }?.let { return VoicemailProblem.FAILED to it }
        sources.firstOrNull { it.configuration == VoicemailSource.Configuration.CONFIGURING }?.let { return VoicemailProblem.ACTIVATING to it }
        return null
    }

    /** A source set up or being set up: the account has visual voicemail, so the filter shows even without messages (SPEC §17.1). */
    fun hasVisualVoicemail(sources: List<VoicemailSource>): Boolean =
        sources.any { it.configuration == VoicemailSource.Configuration.OK || it.configuration == VoicemailSource.Configuration.CONFIGURING || it.configuration == VoicemailSource.Configuration.FAILED }

    private fun full(source: VoicemailSource): Boolean {
        val total = source.quotaTotal ?: return false
        val occupied = source.quotaOccupied ?: return false
        return total > 0 && occupied >= total
    }
}
