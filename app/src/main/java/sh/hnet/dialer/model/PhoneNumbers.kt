package sh.hnet.dialer.model

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberType
import com.google.i18n.phonenumbers.geocoding.PhoneNumberOfflineGeocoder
import java.util.Locale

/** Formatting and describing numbers offline with libphonenumber (SPEC §5.2, §5.5); no Android, so tested on the JVM. */
object PhoneNumbers {

    private val util: PhoneNumberUtil by lazy { PhoneNumberUtil.getInstance() }
    private val geocoder: PhoneNumberOfflineGeocoder by lazy { PhoneNumberOfflineGeocoder.getInstance() }

    /**
     * The number as it is being typed, grouped the way [region] writes it (a number with `+` by its own
     * country); anything with `*`, `#`, `,` or `;` (codes, pauses) stays as typed.
     */
    fun formatTyped(text: String, region: String): String {
        if (text.isEmpty() || text.any { it !in '0'..'9' && it != '+' }) return text
        val formatter = util.getAsYouTypeFormatter(region.uppercase(Locale.ROOT))
        var out = text
        text.forEach { out = formatter.inputDigit(it) }
        return out
    }

    /**
     * Where the cursor stands in [formatted] when it stands after [index] characters of the typed text:
     * formatting only adds spaces, dashes and brackets, so the typed characters are counted.
     */
    fun formattedIndex(formatted: String, index: Int): Int {
        if (index <= 0) return leadingSeparators(formatted)
        var seen = 0
        formatted.forEachIndexed { i, c ->
            if (isTyped(c)) {
                seen++
                if (seen == index) return i + 1
            }
        }
        return formatted.length
    }

    /** The typed-text index for a place in [formatted]: the typed characters before it. */
    fun typedIndex(formatted: String, offset: Int): Int = formatted.take(offset.coerceIn(0, formatted.length)).count { isTyped(it) }

    private fun isTyped(c: Char) = c in '0'..'9' || c == '+' || c == '*' || c == '#' || c == ',' || c == ';'

    private fun leadingSeparators(formatted: String) = formatted.takeWhile { !isTyped(it) }.length

    /**
     * The phone's own region setting (System › Languages, the first language's region: "PL"), set by the
     * app at start and when the system's settings change. Contacts pins it after the network's country.
     */
    @Volatile
    var homeRegion: String? = null

    /**
     * The country [number] is read in: [region] (the network's) when the number is valid there or carries
     * its own code; a number without a code valid only in [homeRegion] (a Polish number typed abroad, or
     * on a network of another country) is read there; [region] otherwise.
     */
    fun regionOf(number: String, region: String): String {
        val home = homeRegion?.takeIf { it.length == 2 && !it.equals(region, ignoreCase = true) } ?: return region
        if (number.trimStart().startsWith("+") || isValidIn(number, region)) return region
        return if (isValidIn(number, home)) home.uppercase(Locale.ROOT) else region
    }

    private fun isValidIn(number: String, region: String): Boolean = try {
        util.isValidNumber(util.parse(number, region.uppercase(Locale.ROOT)))
    } catch (_: NumberParseException) {
        false
    }

    /**
     * Where an unknown number is from (SPEC §5.5): a domestic landline its place ("Kraków"), a domestic
     * mobile nothing, a foreign number its country in [locale]'s language ("Niemcy"). Null when the
     * number isn't valid or nothing is known.
     *
     * @param country The phone's country (the network's, else the SIM's, as Android gives it: "pl"), whose numbers count as domestic
     */
    // The geocoder fills its prefix maps on first use without a lock: one caller at a time (the keypad on the main thread, Recents in the background)
    @Synchronized
    fun place(number: String, country: String, locale: Locale): String? {
        val region = regionOf(number, country).uppercase(Locale.ROOT)
        val parsed = try {
            util.parse(number, region)
        } catch (_: NumberParseException) {
            return null
        }
        if (!util.isValidNumber(parsed)) return null
        val domestic = util.getRegionCodeForNumber(parsed).equals(region, ignoreCase = true)
        if (domestic && util.getNumberType(parsed) !in PLACED_TYPES) return null
        val text = geocoder.getDescriptionForNumber(parsed, locale, region).takeIf { it.isNotBlank() } ?: return null
        // A domestic landline without a known area comes back as the country (what any other region would be told): nothing to say then
        if (domestic && text == geocoder.getDescriptionForNumber(parsed, locale, UNKNOWN_REGION)) return null
        return text
    }

    /** The country of a valid [number] in the user's language ("Poland"), dialed from [country]; null when it can't be told. */
    @Synchronized
    fun countryName(number: String, country: String, locale: Locale): String? {
        val parsed = try {
            util.parse(number, regionOf(number, country).uppercase(Locale.ROOT))
        } catch (_: NumberParseException) {
            return null
        }
        if (!util.isValidNumber(parsed)) return null
        return geocoder.getDescriptionForNumber(parsed, locale, UNKNOWN_REGION).takeIf { it.isNotBlank() }
    }

    /** libphonenumber's "unknown region": every number is foreign to it, so the geocoder names the number's country. */
    private const val UNKNOWN_REGION = "ZZ"

    /** Number types that belong to a place: landlines (and numbers that may be either). */
    private val PLACED_TYPES = setOf(PhoneNumberType.FIXED_LINE, PhoneNumberType.FIXED_LINE_OR_MOBILE)
}
