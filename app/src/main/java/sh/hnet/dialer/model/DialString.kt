package sh.hnet.dialer.model

/** What the keypad does with what was typed (LOGIKA §4.4). */
sealed interface DialAction {
    /** An emergency number: called at once, with no SIM choice and nothing in between. */
    data class Emergency(val number: String) : DialAction

    /** `*#06#`: the system's About phone, which shows the IMEI (an app can't read it). */
    data object DeviceInfo : DialAction

    /** `*#07#`: the system's regulatory information (SAR). */
    data object Regulatory : DialAction

    /** `*#*#code#*#*`: handed to the system; [code] is the inner part, as `sendDialerSpecialCode` wants it. */
    data class SecretCode(val code: String) : DialAction

    /** PIN and PUK codes (`**04*…#`, `**042*…#`, `**05*…#`, `**052*…#`): the system's `handleMmi`. */
    data class PinCode(val code: String) : DialAction

    /** USSD and other MMI codes (`*100#`, `*#21#`): placed like a number; the carrier's answer is the system's dialog. */
    data class Code(val code: String) : DialAction

    /** A number to call. */
    data class Number(val number: String) : DialAction
}

/** Reads what was typed on the keypad; pure, so its rules are tested on the JVM. */
object DialString {

    private val SECRET = Regex("""\*#\*#(.+)#\*#\*""")
    private val PIN = Regex("""\*\*0(4|42|5|52)\*.*#""")

    /** What completes the moment its last character is typed, without Call: device codes and secret codes. Null for everything else. */
    fun onTyped(text: String): DialAction? = when {
        text == "*#06#" -> DialAction.DeviceInfo
        text == "*#07#" -> DialAction.Regulatory
        else -> SECRET.matchEntire(text)?.let { DialAction.SecretCode(it.groupValues[1]) }
    }

    /**
     * What Call does with [text]; null when there is nothing to call. Emergency numbers come first, so
     * nothing a code rule says can ever stand between the user and an emergency call.
     *
     * @param isEmergency The platform's answer for the number (`TelephonyManager.isEmergencyNumber`)
     */
    fun onCall(text: String, isEmergency: (String) -> Boolean): DialAction? {
        if (text.isEmpty()) return null
        if (isEmergency(text)) return DialAction.Emergency(text)
        onTyped(text)?.let { return it }
        return when {
            PIN.matches(text) -> DialAction.PinCode(text)
            text.endsWith('#') && (text.startsWith('*') || text.startsWith('#')) -> DialAction.Code(text)
            else -> DialAction.Number(text)
        }
    }
}
