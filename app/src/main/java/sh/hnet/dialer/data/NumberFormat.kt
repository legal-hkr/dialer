package sh.hnet.dialer.data

import android.telephony.PhoneNumberUtils
import sh.hnet.dialer.model.PhoneNumbers

/**
 * [number] as the lists and pages show it: formatted for [region] up to its first pause or wait, the rest as stored. Formatted whole,
 * libphonenumber would read ",,12" as an extension and write it in English ("+48 22 123 45 67 ext. 12"), though it is pauses the phone
 * dials; as stored when it can't be formatted.
 */
fun formatDialable(number: String, region: String): String {
    val (network, rest) = PhoneNumbers.splitPostDial(number)
    return (PhoneNumberUtils.formatNumber(network, region) ?: network) + rest
}
