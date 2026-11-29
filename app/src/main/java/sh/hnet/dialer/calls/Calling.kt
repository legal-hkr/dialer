package sh.hnet.dialer.calls

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog
import android.provider.Settings
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import java.util.Locale
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.model.DialAction

/** How a request to call ended, for the keypad to answer. */
enum class CallOutcome {
    /** Telecom has it: the system's (later our own) call screen takes over. */
    PLACED,

    /** Sent as a code; the carrier's answer is the system's dialog. */
    CODE_SENT,

    /** Opened elsewhere: the system's page, or the system dialer when this app may not do it itself. */
    HANDED_OVER,

    /** The phone permissions are missing: ask, then try again. */
    NEEDS_PERMISSION,

    /** Nothing could take it (no system dialer, no settings page). */
    FAILED,
}

/**
 * Placing calls and handing codes to the system (LOGIKA §4.4, §6.7). Without the dialer role Telecom
 * sends an emergency number to the system dialer's keypad on its own; without the phone permission
 * this app hands it there itself, so an emergency number never waits for a permission dialog.
 */
class Calling(private val context: Context) {

    private val telecom = context.getSystemService(TelecomManager::class.java)
    private val telephony = context.getSystemService(TelephonyManager::class.java)

    fun canCall(): Boolean = granted(Manifest.permission.CALL_PHONE)

    /** The voicemail number needs to be read, and called. */
    fun canCallVoicemail(): Boolean = canCall() && granted(Manifest.permission.READ_PHONE_STATE)

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** The platform's answer, which wins over any list: an emergency number is never mistaken for a code. */
    fun isEmergency(number: String): Boolean = try {
        telephony.isEmergencyNumber(number)
    } catch (_: RuntimeException) {
        // No calling on this device (UnsupportedOperationException) or Telephony not up (IllegalStateException)
        false
    }

    /**
     * The phone's country for formatting and places: the network's, else the SIM's, else the language's,
     * else libphonenumber's "unknown region". A device without a radio throws on asking (target 35+).
     */
    fun country(): String {
        val telephonyCountry = try {
            listOf(telephony.networkCountryIso, telephony.simCountryIso).firstOrNull { !it.isNullOrBlank() }
        } catch (_: UnsupportedOperationException) {
            null
        }
        return telephonyCountry ?: Locale.getDefault().country.ifEmpty { Regions.UNKNOWN_REGION }
    }

    // MissingPermission: each call that needs CALL_PHONE comes after canCall()
    @SuppressLint("MissingPermission")
    fun perform(action: DialAction): CallOutcome = when (action) {
        // Nothing may hold an emergency call: whatever keeps this app from placing it, the system's phone app gets it
        is DialAction.Emergency -> run {
            // Dialer's rules pause for the carrier's window from now (LOGIKA §19.4), whoever places the call; nothing in it may hold the call
            try {
                (context.applicationContext as DialerApplication).screeningJournal.emergencyPlaced()
            } catch (_: Throwable) {
            }
            (if (canCall()) place(action.number) else CallOutcome.NEEDS_PERMISSION)
        }.let {
            if (it == CallOutcome.PLACED) {
                // Watched in case it runs with no screen at all (LOGIKA D7)
                (context.applicationContext as DialerApplication).noScreen.placed(action.number)
                it
            } else {
                anyDialer(action.number)
            }
        }
        DialAction.DeviceInfo -> open(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
        DialAction.Regulatory -> open(Intent(Settings.ACTION_SHOW_REGULATORY_INFO))
        is DialAction.SecretCode -> try {
            telephony.sendDialerSpecialCode(action.code)
            CallOutcome.CODE_SENT
        } catch (_: RuntimeException) {
            // Only the default dialer may send it (SecurityException), and only on a phone (UnsupportedOperationException): the system dialer gets the whole code
            toSystemDialer("*#*#${action.code}#*#*")
        }
        is DialAction.PinCode -> when {
            !canCall() -> CallOutcome.NEEDS_PERMISSION
            else -> try {
                if (telecom.handleMmi(action.code)) CallOutcome.CODE_SENT else place(action.code, CallOutcome.CODE_SENT)
            } catch (_: SecurityException) {
                // handleMmi is the default dialer's: placed as a code, Telephony recognizes it as one
                place(action.code, CallOutcome.CODE_SENT)
            }
        }
        is DialAction.Code -> if (canCall()) place(action.code, CallOutcome.CODE_SENT) else CallOutcome.NEEDS_PERMISSION
        is DialAction.Number -> if (canCall()) place(action.number) else CallOutcome.NEEDS_PERMISSION
    }

    /** The number dialed last, for Call on an empty keypad; null without access to the call history (the role brings it, stage 3). */
    @SuppressLint("MissingPermission")
    fun lastDialed(): String? = if (granted(Manifest.permission.READ_CALL_LOG)) CallLog.Calls.getLastOutgoingCall(context).takeIf { it.isNotEmpty() } else null

    /** After the phone permission was refused: the system dialer with the number, as far as an app without it can get. */
    fun handOver(number: String): CallOutcome = toSystemDialer(number)

    /**
     * The voicemail number of the default SIM; with two SIMs and no default (Telecom asks which, then
     * calls that SIM's), of any SIM. Null when none is set.
     */
    @SuppressLint("MissingPermission")
    fun voicemailNumber(): String? = if (!granted(Manifest.permission.READ_PHONE_STATE)) null else try {
        telephony.voiceMailNumber?.takeIf { it.isNotBlank() }
            ?: telecom.callCapablePhoneAccounts.takeIf { telecom.userSelectedOutgoingPhoneAccount == null }
                ?.firstNotNullOfOrNull { handle -> telephony.createForPhoneAccountHandle(handle)?.voiceMailNumber?.takeIf { it.isNotBlank() } }
    } catch (_: RuntimeException) {
        // No telephony, a permission taken away meanwhile
        null
    }

    // MissingPermission: the caller checks canCallVoicemail() first
    @SuppressLint("MissingPermission")
    fun callVoicemail(): CallOutcome = placeUri(Uri.fromParts(PhoneAccount.SCHEME_VOICEMAIL, "", null), CallOutcome.PLACED)

    /** The system's voicemail settings, where the number is set. */
    fun openVoicemailSettings(account: PhoneAccountHandle? = null): CallOutcome = open(voicemailSettings(account))

    companion object {
        /** A SIP address, not a number (as the platform's own test): it has `@`, written or encoded. */
        fun isSipAddress(number: String): Boolean = '@' in number || "%40" in number

        /**
         * Telephony's voicemail settings, for [account]'s SIM when given (Telephony's own extra, not
         * Telecom's), without its Notifications row: that is Telephony's channel, unused while this app
         * shows the voicemail notification.
         */
        fun voicemailSettings(account: PhoneAccountHandle?): Intent = Intent(TelephonyManager.ACTION_CONFIGURE_VOICEMAIL)
            .putExtra(TelephonyManager.EXTRA_HIDE_PUBLIC_SETTINGS, true)
            .apply { account?.let { putExtra(TelephonyManager.EXTRA_PHONE_ACCOUNT_HANDLE, it) } }
    }

    /** Where airplane mode is turned off: the Internet panel (with the switch), else the airplane mode page. */
    fun openAirplaneSettings(): CallOutcome = open(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)).takeIf { it != CallOutcome.FAILED } ?: open(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS))

    /** Call again after a failure (SPEC §10.3): [number] with the SIM the failed call used, when known. */
    @SuppressLint("MissingPermission")
    fun placeWith(number: String, account: PhoneAccountHandle?): CallOutcome = try {
        val extras = Bundle()
        if (account != null) extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, account)
        telecom.placeCall(callUri(number), extras)
        CallOutcome.PLACED
    } catch (_: SecurityException) {
        CallOutcome.NEEDS_PERMISSION
    } catch (_: UnsupportedOperationException) {
        CallOutcome.FAILED
    }

    /**
     * A number or a code with the SIM the user chose ([account]; null: Telecom's own), for two SIMs or
     * more (SPEC §10.1): a code goes to the chosen SIM's network too (a balance query, PIN codes).
     */
    @SuppressLint("MissingPermission")
    fun performWith(action: DialAction, account: PhoneAccountHandle?): CallOutcome = when {
        !canCall() -> CallOutcome.NEEDS_PERMISSION
        action is DialAction.Number -> placeWith(action.number, account)
        action is DialAction.Code -> placeWith(action.code, account).sentAsCode()
        action is DialAction.PinCode -> try {
            if (account != null && telecom.handleMmi(action.code, account)) CallOutcome.CODE_SENT else placeWith(action.code, account).sentAsCode()
        } catch (_: SecurityException) {
            placeWith(action.code, account).sentAsCode()
        }
        else -> perform(action)
    }

    private fun CallOutcome.sentAsCode() = if (this == CallOutcome.PLACED) CallOutcome.CODE_SENT else this

    @SuppressLint("MissingPermission")
    private fun place(number: String, outcome: CallOutcome = CallOutcome.PLACED): CallOutcome = placeUri(callUri(number), outcome)

    /** A number as Telecom takes it: a SIP address as `sip:`, the rest as `tel:`. */
    private fun callUri(number: String): Uri = Uri.fromParts(if (isSipAddress(number)) PhoneAccount.SCHEME_SIP else PhoneAccount.SCHEME_TEL, number, null)

    @SuppressLint("MissingPermission")
    private fun placeUri(uri: Uri, outcome: CallOutcome): CallOutcome = try {
        telecom.placeCall(uri, Bundle())
        outcome
    } catch (_: SecurityException) {
        // Not granted, or its app-op turned off (adb, a device policy): the screen decides, never by asking again in a loop
        CallOutcome.NEEDS_PERMISSION
    } catch (_: UnsupportedOperationException) {
        // No calling on this device
        CallOutcome.FAILED
    }

    /**
     * An emergency number this app can't place: the system dialer, else another phone app's keypad –
     * never this app's own, which would only show the number again (the system dialer disabled, LOGIKA D6).
     */
    private fun anyDialer(number: String): CallOutcome {
        toSystemDialer(number).takeIf { it != CallOutcome.FAILED }?.let { return it }
        val dial = Intent(Intent.ACTION_DIAL, callUri(number))
        // Each other phone app in turn, until one opens (one may refuse: a protected activity)
        return context.packageManager.queryIntentActivities(dial, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
            .filter { it.activityInfo.packageName != context.packageName }
            .firstNotNullOfOrNull { other -> open(Intent(dial).setClassName(other.activityInfo.packageName, other.activityInfo.name)).takeIf { it != CallOutcome.FAILED } }
            ?: CallOutcome.FAILED
    }

    /** The preloaded phone app's keypad with [number]: where Telecom itself sends what this app may not call. */
    private fun toSystemDialer(number: String): CallOutcome {
        val system = telecom.systemDialerPackage?.takeIf { it != context.packageName } ?: return CallOutcome.FAILED
        return open(Intent(Intent.ACTION_DIAL, callUri(number)).setPackage(system))
    }

    /** The system's phone app's page in the system's settings, where it is enabled again (LOGIKA D6). */
    fun openSystemDialerSettings(): CallOutcome {
        val system = telecom.systemDialerPackage ?: return CallOutcome.FAILED
        return open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", system, null)))
    }

    private fun open(intent: Intent): CallOutcome = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        CallOutcome.HANDED_OVER
    } catch (_: ActivityNotFoundException) {
        CallOutcome.FAILED
    } catch (_: SecurityException) {
        // An activity that needs a permission this app hasn't
        CallOutcome.FAILED
    }

    private object Regions {
        /** libphonenumber's name for no region: formats nothing and treats every number as foreign. */
        const val UNKNOWN_REGION = "ZZ"
    }
}
