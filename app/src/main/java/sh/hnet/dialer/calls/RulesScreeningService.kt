package sh.hnet.dialer.calls

import android.net.Uri
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.PhoneAccount
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.model.BlockingRules
import sh.hnet.dialer.model.IncomingCaller
import sh.hnet.dialer.model.PhoneNumbers
import sh.hnet.dialer.model.RuleAction
import sh.hnet.dialer.model.Screening
import sh.hnet.dialer.model.Verdict
import sh.hnet.dialer.phone.Access

/**
 * Dialer's own blocking rules (LOGIKA §19, SPEC §18.4). Telecom asks it about every incoming call
 * the system's list let through – contacts and hidden numbers too – while Dialer is the default phone
 * app and no other app holds the caller ID and spam role (D9). Silence: the call rings without sound
 * and, unanswered, is logged as silenced; Block: rejected as the system's list rejects (no missed-call
 * notification), and Telecom logs it as blocked by this service.
 *
 * It answers inside [onScreenCall], never later: the platform's service keeps one answer channel,
 * replaced by every call it is asked about, so an answer sent after a second call (two SIMs, call
 * waiting) arrived would go to that call's filter. The rules come from memory, the contacts lookup
 * takes milliseconds.
 */
class RulesScreeningService : CallScreeningService() {
    private val app get() = application as DialerApplication

    override fun onCreate() {
        super.onCreate()
        // Bound with the process cold: the rules start being read at once
        app.blockingRules
    }

    override fun onScreenCall(callDetails: Call.Details) {
        // An outgoing call (as the caller ID role's holder): the platform answers it itself
        if (callDetails.callDirection == Call.Details.DIRECTION_OUTGOING) return
        if (callDetails.callDirection != Call.Details.DIRECTION_INCOMING) {
            respond(callDetails, Verdict.ALLOW)
            return
        }
        val verdict = try {
            judge(callDetails)
        } catch (_: Exception) {
            Verdict.ALLOW
        }
        respond(callDetails, verdict)
    }

    private fun judge(details: Call.Details): Verdict {
        // Kept as the caller ID role's holder after another app became the default phone app: the rules are the default phone app's
        // (Settings › Blocking shows only the role's card then, so nothing could turn them off)
        if (!Access.isDefaultDialer(this)) return Verdict.ALLOW
        val rules = app.blockingRules.value ?: coldRules() ?: return Verdict.ALLOW
        if (!rules.active) return Verdict.ALLOW
        val handle = details.handle
        val number = handle?.schemeSpecificPart?.takeIf { details.handlePresentation == TelecomManager.PRESENTATION_ALLOWED && it.isNotBlank() }
            ?: return Screening.decide(rules, IncomingCaller(null))
        // Only phone numbers: a SIP address can't be looked up in the contacts as one
        if (handle.scheme != PhoneAccount.SCHEME_TEL) return Verdict.ALLOW
        val region = app.contactSource.region()
        val contactsKnown = Access.contactsGranted(this)
        val caller = IncomingCaller(
            number = number,
            international = PhoneNumbers.international(number, region),
            country = PhoneNumbers.countryOf(number, region),
            contact = contactsKnown && inContacts(number),
            contactsKnown = contactsKnown,
            emergency = isEmergency(number),
        )
        return Screening.decide(rules, caller)
    }

    /** The rules on a cold start, before the store's first read: waited for briefly (Telecom gives the whole filtering 5 s). */
    private fun coldRules(): BlockingRules? = runBlocking { withTimeoutOrNull(COLD_READ_MS) { app.blockingRules.filterNotNull().first() } }

    /** Whether [number] is in the contacts, the work profile's too (the lookup Telecom's own caller info uses). */
    private fun inContacts(number: String): Boolean = try {
        contentResolver.query(Uri.withAppendedPath(ContactsContract.PhoneLookup.ENTERPRISE_CONTENT_FILTER_URI, Uri.encode(number)), arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)?.use { it.moveToFirst() } == true
    } catch (_: RuntimeException) {
        // Unreadable now: counted as a contact, so a rule over numbers never stops someone the user knows
        true
    }

    private fun isEmergency(number: String): Boolean = try {
        getSystemService(TelephonyManager::class.java)?.isEmergencyNumber(number) == true
    } catch (_: RuntimeException) {
        false
    }

    private fun respond(details: Call.Details, verdict: Verdict) {
        val response = CallResponse.Builder().apply {
            when (verdict.action) {
                RuleAction.ALLOW -> {}
                RuleAction.SILENCE -> setSilenceCall(true)
                // As the system's list: rejected, logged as blocked, no missed-call notification
                RuleAction.BLOCK -> setDisallowCall(true).setRejectCall(true).setSkipNotification(true)
            }
        }.build()
        try {
            respondToCall(details, response)
        } catch (_: RuntimeException) {
            // Telecom gone meanwhile: the call already rings
        }
    }

    private companion object {
        /** At most this long for the rules on a cold start; then the call rings. */
        const val COLD_READ_MS = 1_500L
    }
}
