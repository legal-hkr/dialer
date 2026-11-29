package sh.hnet.dialer.model

import java.util.Locale

/**
 * The pause of Dialer's rules after an emergency call (LOGIKA §19.4, D10): for the carrier's
 * window, as the system pauses its own blocked list, so emergency services can call back.
 */
object EmergencyPause {
    /** The carrier's window when it gives none Dialer can use: 2 hours, the platform's default and Orange's. */
    const val DEFAULT_SECONDS = 7_200

    /** The longest window the platform takes from a carrier (one week); a longer one means its default. */
    const val MAX_SECONDS = 604_800

    const val MAX_MS = MAX_SECONDS * 1_000L

    /**
     * When the pause after an emergency call at [at] ends, by the carrier's [seconds]
     * (`KEY_DURATION_BLOCKING_DISABLED_AFTER_EMERGENCY_INT`): 0 is no pause (null); a negative value –
     * until the user turns blocking back on, which only the system's own screen can – and anything past
     * a week take the default.
     */
    fun until(at: Long, seconds: Int?): Long? {
        val window = when {
            seconds == null -> DEFAULT_SECONDS
            seconds == 0 -> return null
            seconds < 0 || seconds > MAX_SECONDS -> DEFAULT_SECONDS
            else -> seconds
        }
        return at + window * 1_000L
    }

    /**
     * The end of the pause going on at [now] of the pauses [ends] (the latest one), or null with none. An
     * end further than the longest window (a clock that was wrong, or set back) is no pause.
     */
    fun current(ends: Collection<Long>, now: Long): Long? = ends.filter { it > now && it - now <= MAX_MS }.maxOrNull()
}

/** What Dialer's rules did with a call, kept for its row of the history (LOGIKA §19.6). */
sealed interface ScreeningNote {
    /** Blocked or silenced by [reason]. */
    data class Rule(val reason: RuleReason) : ScreeningNote

    /** Let through by the pause after an emergency call, though a rule would have stopped it. */
    data object EmergencyPause : ScreeningNote
}

/** One decision of the rules: the caller's key (as [CallEntry.numberKey]), when the call came, and what was done. */
data class ScreeningRecord(val key: String, val time: Long, val note: ScreeningNote)

/** The rules' records and the history (LOGIKA §19.6); pure, tested on the JVM. */
object ScreeningRecords {
    /** How far a call's time in the history may be from its record's: both are Telecom's moment the call came, the margin only for clocks. */
    const val MATCH_MS = 10_000L

    /** At most this many records, the oldest go first. */
    const val MAX = 500

    /** Nor older ones than this. */
    const val MAX_AGE_MS = 90L * 24 * 60 * 60 * 1_000

    /** The key a call's number gets, the history's own ([CallEntry.numberKey]). */
    fun key(number: String?, presentation: Presentation): String = CallEntry.keyOf(number.orEmpty(), presentation)

    /**
     * [calls] with their notes: a call that came in takes a record of its caller within [MATCH_MS], the
     * nearest pairs first; each call and each record are matched once.
     */
    fun attach(calls: List<CallEntry>, records: List<ScreeningRecord>): List<CallEntry> {
        if (records.isEmpty()) return calls
        val byKey = records.groupBy { it.key }
        // Every call and record of one caller within the margin, nearest pairs first; each call and each record taken once
        val pairs = calls.withIndex().filter { it.value.kind in NOTED }.flatMap { (index, call) ->
            // A record kept before keys were E.164 (by the last nine digits) still finds its call
            val own = PhoneBook.keysOf(call.number)
            val records = byKey[call.numberKey].orEmpty() + if (own.loose != call.numberKey) byKey[own.loose].orEmpty() else emptyList()
            records.mapNotNull { record ->
                val apart = kotlin.math.abs(record.time - call.date)
                if (apart <= MATCH_MS) Triple(index, record, apart) else null
            }
        }.sortedBy { it.third }
        val notes = HashMap<Int, ScreeningNote>()
        val used = HashSet<ScreeningRecord>()
        for ((index, record, _) in pairs) {
            if (index in notes || record in used) continue
            notes[index] = record.note
            used += record
        }
        if (notes.isEmpty()) return calls
        return calls.mapIndexed { index, call -> notes[index]?.let { call.copy(screening = it) } ?: call }
    }

    /** The records kept: the newest [MAX] of the last [MAX_AGE_MS] at [now]. */
    fun trim(records: List<ScreeningRecord>, now: Long): List<ScreeningRecord> =
        records.filter { now - it.time <= MAX_AGE_MS }.sortedByDescending { it.time }.take(MAX)

    /** The kinds a rule may have touched: what came in. */
    private val NOTED = setOf(CallKind.INCOMING, CallKind.MISSED, CallKind.REJECTED, CallKind.BLOCKED, CallKind.ANSWERED_ELSEWHERE, CallKind.VOICEMAIL)

    /** Between the fields of a stored record (no key, number or prefix has it). */
    private const val FIELD = '\u001F'

    /** The records as one stored text, a line each: key, time, what. */
    fun encode(records: List<ScreeningRecord>): String = records.joinToString("\n") {
        val note = when (val n = it.note) {
            ScreeningNote.EmergencyPause -> "E"
            is ScreeningNote.Rule -> when (val r = n.reason) {
                RuleReason.Hidden -> "H"
                RuleReason.Unknown -> "U"
                is RuleReason.Prefix -> "P${r.prefix}"
                is RuleReason.Country -> "C${r.region}"
            }
        }
        listOf(it.key, it.time.toString(), note).joinToString(FIELD.toString())
    }

    /** The stored text back; a line that can't be read is left out. */
    fun decode(text: String?): List<ScreeningRecord> = text.orEmpty().split('\n').mapNotNull { line ->
        val parts = line.split(FIELD)
        if (parts.size != 3 || parts[0].isEmpty()) return@mapNotNull null
        val time = parts[1].toLongOrNull() ?: return@mapNotNull null
        val code = parts[2]
        val note = when {
            code == "E" -> ScreeningNote.EmergencyPause
            code == "H" -> ScreeningNote.Rule(RuleReason.Hidden)
            code == "U" -> ScreeningNote.Rule(RuleReason.Unknown)
            code.startsWith("P") && code.length > 2 -> ScreeningNote.Rule(RuleReason.Prefix(code.drop(1)))
            code.startsWith("C") && code.length == 3 -> ScreeningNote.Rule(RuleReason.Country(code.drop(1).uppercase(Locale.ROOT)))
            else -> return@mapNotNull null
        }
        ScreeningRecord(parts[0], time, note)
    }
}
