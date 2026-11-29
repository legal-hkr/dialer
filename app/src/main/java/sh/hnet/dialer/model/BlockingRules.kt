package sh.hnet.dialer.model

import com.google.i18n.phonenumbers.PhoneNumberUtil
import java.util.Locale

/** What a rule does with a call (SPEC §18.1): the three connected buttons, strongest last. */
enum class RuleAction { ALLOW, SILENCE, BLOCK }

/** A rule over numbers on the Prefixes and countries page (SPEC §18.3); only Silence or Block. */
sealed interface NumberRule {
    val action: RuleAction

    /** Whether [other] is the same prefix or country (adding it again replaces the action). */
    fun sameTarget(other: NumberRule): Boolean

    /** A prefix as "+" and digits ("+4822800"), the way it is matched against a number in E.164. */
    data class Prefix(val prefix: String, override val action: RuleAction) : NumberRule {
        override fun sameTarget(other: NumberRule) = other is Prefix && other.prefix == prefix
    }

    /** A country by its region code ("GB"). */
    data class Country(val region: String, override val action: RuleAction) : NumberRule {
        override fun sameTarget(other: NumberRule) = other is Country && other.region == region
    }
}

/**
 * Dialer's own blocking rules (LOGIKA §19.2): private numbers, numbers not in contacts, and the
 * prefixes and countries in the order they were added. All Allow and no prefix is "no rules".
 */
data class BlockingRules(
    val hidden: RuleAction = RuleAction.ALLOW,
    val unknown: RuleAction = RuleAction.ALLOW,
    val numbers: List<NumberRule> = emptyList(),
) {
    /** Whether any rule can stop or silence a call. */
    val active: Boolean get() = hidden != RuleAction.ALLOW || unknown != RuleAction.ALLOW || numbers.isNotEmpty()

    /** [rule] added, or put in place of the same prefix or country ([at]: where an Undo puts it back). */
    fun with(rule: NumberRule, at: Int? = null): BlockingRules {
        val index = numbers.indexOfFirst { it.sameTarget(rule) }
        val list = numbers.toMutableList()
        when {
            index >= 0 -> list[index] = rule
            at != null -> list.add(at.coerceIn(0, list.size), rule)
            else -> list += rule
        }
        return copy(numbers = list)
    }

    fun without(rule: NumberRule): BlockingRules = copy(numbers = numbers.filterNot { it.sameTarget(rule) })

    companion object {
        /** Between the stored rules; within one, its kind, target and action are split by [FIELD]. */
        private const val LINE = '\n'
        private const val FIELD = ' '

        /** The number rules as one stored text: "P +4822800 BLOCK", "C GB SILENCE", a line each. */
        fun encode(rules: List<NumberRule>): String = rules.joinToString(LINE.toString()) {
            when (it) {
                is NumberRule.Prefix -> "P$FIELD${it.prefix}$FIELD${it.action.name}"
                is NumberRule.Country -> "C$FIELD${it.region}$FIELD${it.action.name}"
            }
        }

        /** The stored text back; a line that can't be read (a damaged store, a later version's kind) is left out. */
        fun decode(text: String?): List<NumberRule> = text.orEmpty().split(LINE).mapNotNull { line ->
            val parts = line.split(FIELD)
            if (parts.size != 3) return@mapNotNull null
            val action = RuleAction.entries.firstOrNull { it.name == parts[2] }?.takeIf { it != RuleAction.ALLOW } ?: return@mapNotNull null
            when (parts[0]) {
                "P" -> parts[1].takeIf { it.length > 1 && it[0] == '+' && it.drop(1).all(Char::isDigit) }?.let { NumberRule.Prefix(it, action) }
                "C" -> parts[1].takeIf { it.length == 2 && it.all(Char::isLetter) }?.let { NumberRule.Country(it.uppercase(Locale.ROOT), action) }
                else -> null
            }
        }

        fun action(name: String?): RuleAction = RuleAction.entries.firstOrNull { it.name == name } ?: RuleAction.ALLOW
    }
}

/** Why a rule stopped or silenced a call (SPEC §6.6's `label_blocked_rule_*`). */
sealed interface RuleReason {
    data object Hidden : RuleReason
    data object Unknown : RuleReason
    data class Prefix(val prefix: String) : RuleReason
    data class Country(val region: String) : RuleReason
}

/** What the rules decided for one call; [reason] with Silence and Block. */
data class Verdict(val action: RuleAction, val reason: RuleReason? = null) {
    companion object {
        val ALLOW = Verdict(RuleAction.ALLOW)
    }
}

/**
 * An incoming call as the rules see it.
 *
 * @param number The number as Telecom gives it; null when hidden, unknown or a payphone
 * @param international The number in E.164 ("+48221234567"), for prefixes; null when it can't be read
 * @param country The number's country ("PL"); null when it can't be told
 * @param contact Whether the number is in the contacts
 * @param contactsKnown Whether the contacts could be read: without them no rule over numbers applies, so a contact is never stopped
 * @param emergency Whether the number is an emergency number (emergency services calling back)
 */
data class IncomingCaller(
    val number: String?,
    val international: String? = null,
    val country: String? = null,
    val contact: Boolean = false,
    val contactsKnown: Boolean = true,
    val emergency: Boolean = false,
)

/** The rules applied to a call (LOGIKA §19.2, D11); pure, tested on the JVM. */
object Screening {
    fun decide(rules: BlockingRules, caller: IncomingCaller): Verdict {
        if (caller.emergency || caller.contact) return Verdict.ALLOW
        if (caller.number == null) return if (rules.hidden == RuleAction.ALLOW) Verdict.ALLOW else Verdict(rules.hidden, RuleReason.Hidden)
        // Without the contacts no number can be told apart from a contact's
        if (!caller.contactsKnown) return Verdict.ALLOW
        // Every rule that matches, with how exact it is: a longer prefix, then a country, then "not in contacts"
        val matches = buildList {
            for (rule in rules.numbers) {
                when (rule) {
                    is NumberRule.Prefix -> if (caller.international?.startsWith(rule.prefix) == true) add(Triple(rule.action, 2 + rule.prefix.length, RuleReason.Prefix(rule.prefix)))
                    is NumberRule.Country -> if (caller.country.equals(rule.region, ignoreCase = true)) add(Triple(rule.action, 1, RuleReason.Country(rule.region)))
                }
            }
            add(Triple(rules.unknown, 0, RuleReason.Unknown))
        }
        // The strongest action wins; between equals the most exact rule is the reason
        val best = matches.filter { it.first != RuleAction.ALLOW }.maxWithOrNull(compareBy({ it.first.ordinal }, { it.second })) ?: return Verdict.ALLOW
        return Verdict(best.first, best.third)
    }
}

/** Prefixes as the user types them (LOGIKA §19.2, D13): read into "+" and digits, and shown grouped. */
object RulePrefixes {
    private val util: PhoneNumberUtil by lazy { PhoneNumberUtil.getInstance() }

    /**
     * [text] as a prefix to match: with "+" (or the international prefix, "00", "011" in North America) international;
     * without it national in [home], the phone's region ("22 800" in Poland is "+48 22 800"), its trunk
     * prefix dropped ("030" in Germany is "+49 30"). Null when it is no prefix: letters, no digits, a
     * calling code no country has, or only a trunk prefix.
     */
    fun parse(text: String, home: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.any { !it.isDigit() && it !in SEPARATORS }) return null
        if (trimmed.drop(1).contains('+')) return null
        val digits = trimmed.filter(Char::isDigit)
        if (digits.isEmpty()) return null
        val region = home.uppercase(Locale.ROOT)
        val code = util.getCountryCodeForRegion(region)
        // The international prefix: 011 in North America, 00 nearly everywhere else (the library keeps each region's to itself)
        val idd = if (code == 1) "011" else "00"
        val international = when {
            trimmed.startsWith("+") -> digits
            digits.startsWith(idd) && digits.length > idd.length -> digits.drop(idd.length)
            else -> {
                if (code <= 0) return null
                val national = withoutTrunk(digits, region) ?: return null
                "$code$national"
            }
        }
        // The prefix starts with a calling code some country has; after it no trunk prefix ("+44 (0)20", "+49 030" are +44 20, +49 30)
        val calling = callingCode(international) ?: return null
        val rest = international.drop(calling.toString().length)
        val country = util.getRegionCodeForCountryCode(calling)
        val national = if (rest.isEmpty()) rest else withoutTrunk(rest, country, afterCode = true) ?: return null
        return "+$calling$national"
    }

    /**
     * [digits] of a national number in [region] without its trunk prefix, null when nothing is left after
     * it. Typed at home every trunk prefix goes (Germany's 0, Russia's 8, North America's 1); [afterCode]
     * – after a calling code – only a 0 ("+44 (0)20"), since another digit may start a real number there
     * (+7 812 is Saint Petersburg).
     */
    private fun withoutTrunk(digits: String, region: String, afterCode: Boolean = false): String? {
        val trunk = util.getNddPrefixForRegion(region, true)?.takeIf { it.isNotEmpty() } ?: return digits
        if (!digits.startsWith(trunk) || (afterCode && trunk != "0")) return digits
        return digits.drop(trunk.length).ifEmpty { null }
    }

    /** The calling code [digits] start with (calling codes are prefix-free: one of 1 to 3 digits fits); null when none does, or after a 0 ("+048" is no +48). */
    private fun callingCode(digits: String): Int? = if (digits.startsWith('0')) null else (1..minOf(3, digits.length)).map { digits.take(it).toInt() }.firstOrNull { util.getRegionCodeForCountryCode(it) != UNKNOWN }

    /** "+4822800" grouped as its country writes numbers: "+48 22 800". */
    fun format(prefix: String): String {
        // The formatter of the prefix's own country (an unknown region would be logged as a mistake every time)
        val region = callingCode(prefix.removePrefix("+"))?.let { util.getRegionCodeForCountryCode(it) }?.takeIf { it != NON_GEOGRAPHIC } ?: "US"
        val formatter = util.getAsYouTypeFormatter(region)
        var out = prefix
        prefix.forEach { out = formatter.inputDigit(it) }
        // The formatter leaves room after a bare calling code ("+44 ")
        return out.trim()
    }

    /** What may stand between the digits of a typed prefix. */
    private const val SEPARATORS = " -().+/"

    /** libphonenumber's "unknown region". */
    private const val UNKNOWN = "ZZ"

    /** libphonenumber's region of calling codes no country has (+800). */
    private const val NON_GEOGRAPHIC = "001"
}
