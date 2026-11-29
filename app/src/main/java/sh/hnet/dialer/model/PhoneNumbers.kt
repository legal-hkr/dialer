package sh.hnet.dialer.model

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberType
import com.google.i18n.phonenumbers.Phonenumber
import com.google.i18n.phonenumbers.ShortNumberInfo
import com.google.i18n.phonenumbers.geocoding.PhoneNumberOfflineGeocoder
import java.text.Collator
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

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

    /**
     * What Paste puts on the keypad from [text] (SPEC §5.2): a number written alone as it is (spaces, dashes and brackets drop on insert, codes and pauses stay);
     * from text around a number ("ul. Długa 5, tel. 22 123 45 67") the first valid number libphonenumber finds in it, read in [region]; else a code
     * in it (*100#), else a short number the region knows ("tel. 112": an emergency or short number isn't a valid one); nothing without one.
     */
    fun pasted(whole: String, region: String): String {
        if (whole.all { it.isDigit() || it in PLAIN_NUMBER || it.isWhitespace() }) return whole
        // A long text is looked at only from its start
        val text = whole.take(MAX_PASTE)
        val regions = listOfNotNull(region.uppercase(Locale.ROOT), homeRegion?.uppercase(Locale.ROOT)).distinct()
        for (where in regions) {
            val found = try {
                util.findNumbers(text, where, PhoneNumberUtil.Leniency.VALID, Long.MAX_VALUE).firstOrNull()
            } catch (_: RuntimeException) {
                null
            }
            if (found != null) return found.rawString()
        }
        CODE.find(text)?.let { return it.value }
        // A short number (an emergency number, a taxi's 19191) isn't a valid one: taken only as one the region knows, never a date or a postcode
        return DIGIT_RUN.findAll(text).filterNot { partOfDate(text, it.range) }.map { run -> run.value.filter { it.isDigit() } }.firstOrNull { digits ->
            regions.any { where ->
                try {
                    shortNumbers.isValidShortNumberForRegion(util.parse(digits, where), where)
                } catch (_: NumberParseException) {
                    false
                }
            }
        }.orEmpty()
    }

    /** Whether the digits at [range] of [text] are a part of a date, a time or a decimal: joined to more digits by `.`, `/` or `:` ("29.11.2026", "14:30"). */
    private fun partOfDate(text: String, range: IntRange): Boolean {
        fun joined(sign: Int, digit: Int) = text.getOrNull(sign)?.let { it in DATE_SIGNS } == true && text.getOrNull(digit)?.isDigit() == true
        return joined(range.first - 1, range.first - 2) || joined(range.last + 1, range.last + 2)
    }

    private const val MAX_PASTE = 2_000
    private val CODE = Regex("[*#][0-9*#]*[0-9][0-9*#]*#")
    private val DIGIT_RUN = Regex("[0-9][0-9 -]*[0-9]")
    private const val DATE_SIGNS = "./:"
    private val shortNumbers: ShortNumberInfo by lazy { ShortNumberInfo.getInstance() }

    /** Signs a number written alone may have besides digits. */
    private const val PLAIN_NUMBER = "+-().,;*#/"

    /** [number] split where what is dialed after a pause or wait begins (the first `,` or `;`): "+48 22 123 45 67,,12" is "+48 22 123 45 67" and ",,12". */
    fun splitPostDial(number: String): Pair<String, String> {
        val at = number.indexOfFirst { it == ',' || it == ';' }
        return if (at < 0) number to "" else number.substring(0, at).trimEnd() to number.substring(at)
    }

    /** The trunk prefix national numbers start with in the country of calling code [countryCode] ("0" for 44 and 49, "1" for 1; none for 48), from libphonenumber's data. */
    fun trunkPrefix(countryCode: String): String? = trunks.getOrPut(countryCode) {
        val region = countryCode.toIntOrNull()?.let(util::getRegionCodeForCountryCode)?.takeIf { it != UNKNOWN_REGION }
        region?.let { util.getNddPrefixForRegion(it, true) }.orEmpty()
    }.ifEmpty { null }

    private val trunks = ConcurrentHashMap<String, String>()

    /** A valid number: its E.164, its country code, and whether it was written without its code (the country it is read in only guessed). */
    data class Valid(val e164: String, val code: Int, val national: Boolean)

    /**
     * [number] when it is a valid number where the app reads it ([regionOf]: [region], else the phone's own region for a number valid
     * only there); null otherwise (also for a short number, which isn't one). At most two readings.
     */
    fun validNumber(number: String, region: String): Valid? {
        val first = region.uppercase(Locale.ROOT)
        fun read(where: String) = try {
            util.parseAndKeepRawInput(number, where).takeIf(util::isValidNumber)
        } catch (_: NumberParseException) {
            null
        }
        val parsed = read(first) ?: homeRegion?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 && it != first && !number.trimStart().startsWith('+') }?.let(::read) ?: return null
        val national = parsed.countryCodeSource == Phonenumber.PhoneNumber.CountryCodeSource.FROM_DEFAULT_COUNTRY
        return Valid(util.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164), parsed.countryCode, national)
    }

    /**
     * [number] in E.164 ("+48221234567"), read where the app reads it ([regionOf]); null when it can't
     * be parsed. Not checked for validity: a prefix rule matches any number that starts the same.
     */
    fun international(number: String, region: String): String? = try {
        util.format(util.parse(number, regionOf(number, region).uppercase(Locale.ROOT)), PhoneNumberUtil.PhoneNumberFormat.E164)
    } catch (_: NumberParseException) {
        null
    }

    /**
     * [number]'s country ("GB"): of a valid number its own (+1 and +44 are shared), else the only
     * country of its calling code; null when it can't be told.
     */
    fun countryOf(number: String, region: String): String? {
        val parsed = try {
            util.parse(number, regionOf(number, region).uppercase(Locale.ROOT))
        } catch (_: NumberParseException) {
            return null
        }
        util.getRegionCodeForNumber(parsed)?.takeIf { it != UNKNOWN_REGION && it != NON_GEOGRAPHIC }?.let { return it }
        return util.getRegionCodesForCountryCode(parsed.countryCode).singleOrNull()?.takeIf { it != NON_GEOGRAPHIC }
    }

    /** A country of a list: its region code ("PL"), calling code (48), name in the app's language and flag (Contacts' `PhoneFormat.Country`, kept in step). */
    data class Country(val region: String, val code: Int, val name: String, val flag: String)

    /** Every country with a calling code, by name in [locale]'s order; worked out once per language (245 names and a sort). */
    fun countries(locale: Locale): List<Country> = synchronized(listed) {
        listed.getOrPut(locale) {
            val collator = Collator.getInstance(locale)
            util.supportedRegions.map { country(it, locale) }.sortedWith(compareBy(collator) { it.name })
        }
    }

    private val listed = HashMap<Locale, List<Country>>()

    fun country(region: String, locale: Locale): Country =
        Country(region, util.getCountryCodeForRegion(region), Locale.Builder().setRegion(region).build().getDisplayCountry(locale).ifEmpty { region }, flag(region))

    /** The flag as the system draws it: the two regional indicator symbols of the region code. */
    fun flag(region: String): String = region.uppercase(Locale.ROOT).map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")

    /** libphonenumber's region of calling codes no country has (+800, +882). */
    private const val NON_GEOGRAPHIC = "001"

    /** libphonenumber's "unknown region": every number is foreign to it, so the geocoder names the number's country. */
    private const val UNKNOWN_REGION = "ZZ"

    /** Number types that belong to a place: landlines (and numbers that may be either). */
    private val PLACED_TYPES = setOf(PhoneNumberType.FIXED_LINE, PhoneNumberType.FIXED_LINE_OR_MOBILE)
}
