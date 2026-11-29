package sh.hnet.dialer.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.hnet.dialer.model.BlockingRules
import sh.hnet.dialer.model.ListSettings
import sh.hnet.dialer.model.NumberRule
import sh.hnet.dialer.model.RuleAction

/**
 * Dialer's backup file (LOGIKA §21, SPEC §21.5 as the owner narrowed it, D19), shaped as Contacts' and
 * the rest of the family's: the settings, the blocking rules and the system's blocked numbers. Nothing
 * taken from contacts and nothing of the call history. Pure Kotlin, unit-tested.
 */
@Serializable
data class BackupFile(
    val format: String = FORMAT,
    val formatVersion: Int = FORMAT_VERSION,
    val appVersion: String,
    val appVersionCode: Long,
    /** ISO 8601, UTC. */
    val createdAt: String,
    val settings: BackupSettings = BackupSettings(),
    val rules: BackupRules = BackupRules(),
    /** The system's blocked numbers as they were entered; null when the list couldn't be read (a restore then leaves it). */
    val blocked: List<String>? = null,
) {
    companion object {
        const val FORMAT = "sh.hnet.dialer.backup"
        const val FORMAT_VERSION = 1
    }
}

/** Every setting may be absent (a backup from before it existed): a restore then leaves the default. */
@Serializable
data class BackupSettings(
    /** "first" or "last". */
    val sortBy: String? = null,
    /** "first_last" or "last_first". */
    val nameOrder: String? = null,
    /** "many" or "theme". */
    val avatarColors: String? = null,
)

/** Dialer's blocking rules (LOGIKA §19.2): actions as "allow", "silence" or "block". */
@Serializable
data class BackupRules(
    val hidden: String? = null,
    val unknown: String? = null,
    /** Prefixes in E.164 with their "+" ("+4822800"). */
    val prefixes: List<BackupRule> = emptyList(),
    /** Countries by region code ("DE"). */
    val countries: List<BackupRule> = emptyList(),
)

@Serializable
data class BackupRule(val value: String, val action: String)

/** What a picked file turned out to be, before anything changes. */
sealed interface BackupCheck {
    data class Valid(val backup: BackupFile) : BackupCheck

    /** Not JSON, or JSON of something else. */
    data class NotOurs(val details: String) : BackupCheck

    /** Made by a later version with a format this one doesn't know. */
    data class Newer(val formatVersion: Int) : BackupCheck
}

object Backup {
    /** Lenient on what it reads (unknown fields from later versions within the format), plain on what it writes. */
    val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        prettyPrintIndent = "  "
        encodeDefaults = true
        explicitNulls = false
    }

    fun encode(backup: BackupFile): String = json.encodeToString(BackupFile.serializer(), backup)

    /** Checks [text] in order: JSON at all, our format, a version we read, then the content. */
    fun check(text: String): BackupCheck {
        val root = try {
            // A byte order mark from an editor the file was saved again in isn't JSON's
            json.parseToJsonElement(text.removePrefix("\uFEFF")).jsonObject
        } catch (e: SerializationException) {
            return BackupCheck.NotOurs(withoutInput(e.message) ?: "Not JSON")
        } catch (e: IllegalArgumentException) {
            return BackupCheck.NotOurs(withoutInput(e.message) ?: "Not a JSON object")
        }
        if (root.string("format") != BackupFile.FORMAT) return BackupCheck.NotOurs("format: ${root.string("format") ?: "absent"}")
        // Not a number (an object, a list) is as good as absent; jsonPrimitive would throw on it
        val version = (root["formatVersion"] as? JsonPrimitive)?.intOrNull ?: return BackupCheck.NotOurs("formatVersion absent")
        if (version < 1) return BackupCheck.NotOurs("formatVersion $version")
        if (version > BackupFile.FORMAT_VERSION) return BackupCheck.Newer(version)
        return try {
            BackupCheck.Valid(json.decodeFromJsonElement(BackupFile.serializer(), root))
        } catch (e: SerializationException) {
            BackupCheck.NotOurs(withoutInput(e.message) ?: "Malformed backup")
        } catch (e: IllegalArgumentException) {
            BackupCheck.NotOurs(withoutInput(e.message) ?: "Malformed backup")
        }
    }

    /** The backup's part of [list] and [rules]. */
    fun settingsOf(list: ListSettings) = BackupSettings(
        sortBy = if (list.sortByLast) SORT_LAST else SORT_FIRST,
        nameOrder = if (list.lastFirst) ORDER_LAST_FIRST else ORDER_FIRST_LAST,
        avatarColors = if (list.avatarColors) COLORS_MANY else COLORS_THEME,
    )

    fun rulesOf(rules: BlockingRules) = BackupRules(
        hidden = action(rules.hidden),
        unknown = action(rules.unknown),
        prefixes = rules.numbers.filterIsInstance<NumberRule.Prefix>().map { BackupRule(it.prefix, action(it.action)) },
        countries = rules.numbers.filterIsInstance<NumberRule.Country>().map { BackupRule(it.region, action(it.action)) },
    )

    /** The settings a backup brings; what it leaves out is the default. */
    fun listSettings(s: BackupSettings): ListSettings {
        val defaults = ListSettings()
        return ListSettings(
            sortByLast = s.sortBy?.let { it == SORT_LAST } ?: defaults.sortByLast,
            lastFirst = s.nameOrder?.let { it == ORDER_LAST_FIRST } ?: defaults.lastFirst,
            avatarColors = s.avatarColors?.let { it != COLORS_THEME } ?: defaults.avatarColors,
        )
    }

    /**
     * The rules a backup brings: an action it doesn't know is Allow; a prefix or country that can't be
     * read, or with Allow (a number rule only silences or blocks), is left out, as is a repeat of one.
     */
    fun blockingRules(r: BackupRules): BlockingRules {
        val numbers = ArrayList<NumberRule>()
        fun add(rule: NumberRule) {
            if (rule.action != RuleAction.ALLOW && numbers.none { it.sameTarget(rule) }) numbers += rule
        }
        r.prefixes.forEach { if (PREFIX.matches(it.value)) add(NumberRule.Prefix(it.value, action(it.action))) }
        r.countries.forEach { if (REGION.matches(it.value)) add(NumberRule.Country(it.value, action(it.action))) }
        return BlockingRules(hidden = action(r.hidden), unknown = action(r.unknown), numbers = numbers)
    }

    /**
     * The blocked numbers a backup brings, in its order: every entry the system's list may hold (numbers,
     * letters of a vanity number, an e-mail address), up to [MAX_NUMBER] characters, no control characters.
     */
    fun blockedNumbers(list: List<String>): List<String> =
        list.map { it.trim() }.filter { entry -> entry.length in 1..MAX_NUMBER && entry.none { it.isISOControl() } }.distinct()

    private fun action(action: RuleAction): String = action.name.lowercase()

    private fun action(text: String?): RuleAction = when (text) {
        "silence" -> RuleAction.SILENCE
        "block" -> RuleAction.BLOCK
        else -> RuleAction.ALLOW
    }

    /** A parser's message without what it quotes of the file (its "JSON input: …", a quoted literal with digits): the details are shown and copied, and the file holds numbers; key names and the parser's hints stay. */
    private fun withoutInput(message: String?): String? = message?.substringBefore("JSON input:")?.replace(QUOTED, "'…'")?.trim()?.ifEmpty { null }

    private val QUOTED = Regex("'[^']*[0-9][^']*'")

    private fun JsonObject.string(key: String): String? = try {
        this[key]?.jsonPrimitive?.contentOrNull
    } catch (_: IllegalArgumentException) {
        null
    }

    private const val SORT_FIRST = "first"
    private const val SORT_LAST = "last"
    private const val ORDER_FIRST_LAST = "first_last"
    private const val ORDER_LAST_FIRST = "last_first"
    private const val COLORS_MANY = "many"
    private const val COLORS_THEME = "theme"
    private const val MAX_NUMBER = 64

    /** A prefix as the rules keep it: E.164's "+", a calling code that doesn't start with 0, at most 15 digits. */
    private val PREFIX = Regex("\\+[1-9][0-9]{0,14}")
    private val REGION = Regex("[A-Z]{2}")
}
