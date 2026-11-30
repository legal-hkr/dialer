package sh.hnet.dialer.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What happened to a call, as the history tells it (`CallLog.Calls.TYPE`, LOGIKA §9.2). */
enum class CallKind { INCOMING, OUTGOING, MISSED, REJECTED, BLOCKED, ANSWERED_ELSEWHERE, VOICEMAIL }

/** Why a call was missed: the public `MISSED_REASON` bits the app tells (SPEC §6.6); others are left out. */
enum class MissedReason { DO_NOT_DISTURB, RINGER_LOW, RANG_BRIEFLY, SILENCED_BY_RULE }

/** Why a call was blocked (`BLOCK_REASON`): the system's list, or its rules for private and unknown numbers; Dialer's own rules say theirs in [CallEntry.screening]. */
enum class BlockReason { LIST, RULE_PRIVATE, RULE_NOT_IN_CONTACTS }

/**
 * One call of the history (LOGIKA §9.1), without Android types.
 *
 * @param number The number as the history keeps it; empty when hidden or unknown
 * @param date Wall clock time the call started
 * @param duration Seconds it lasted (0 when not connected)
 * @param account The calling account's key (the SIM: component and id, as [sh.hnet.dialer.phone.SimAccounts.keyOf]); null when the history doesn't say
 * @param unseen A missed call the user hasn't seen yet (`NEW` = 1)
 */
data class CallEntry(
    val id: Long,
    val number: String,
    val presentation: Presentation,
    val kind: CallKind,
    val date: Long,
    val duration: Long = 0,
    val account: String? = null,
    val wifi: Boolean = false,
    val hd: Boolean = false,
    val volte: Boolean = false,
    val rtt: Boolean = false,
    val unseen: Boolean = false,
    val missedReasons: List<MissedReason> = emptyList(),
    val blockReason: BlockReason? = null,
    /** A voicemail's message in the system's voicemail storage (its address, to play, mark heard and delete). */
    val voicemailUri: String? = null,
    /** A voicemail's text, when the carrier gave one. */
    val transcription: String? = null,
    /** A voicemail not heard yet (SPEC §17.3: weight 500 and a dot). */
    val unheard: Boolean = false,
    /** What Dialer's rules did with it (LOGIKA §19.6), from their own records; null when they didn't or nothing was kept. */
    val screening: ScreeningNote? = null,
    /** What went after a pause or wait in the number called (`POST_DIAL_DIGITS`: ",12" for an extension); the history keeps it apart from [number]. */
    val postDial: String = "",
    /**
     * The key calls of one number share: the number's key as the contacts are matched ([PhoneBook.keysOf]: its E.164, or its last nine
     * digits when it can't be read – the history then gives it the E.164 its digits have in the other calls, [Recents.unified]), the
     * number itself when it has no digits (a SIP address), or the kind of a number not given. Worked out once per entry: the lists ask for it many times.
     */
    val numberKey: String = keyOf(number, presentation),
) {
    /** The number as it was called, with its extension: what Call back, Copy and Edit number take (as AOSP's dialer). */
    val dialed: String get() = number + postDial

    companion object {
        /** [numberKey] of a number given as [presentation] says (also for the rules' records, which must find the same rows). */
        fun keyOf(number: String, presentation: Presentation): String =
            if (presentation == Presentation.ALLOWED && number.isNotBlank()) PhoneBook.numberKey(number).ifEmpty { number } else "presentation:${presentation.name}"
    }
}

/** The filters over the list (SPEC §6.1); one at a time. */
enum class RecentsFilter { ALL, MISSED, RECEIVED, OUTGOING, BLOCKED, VOICEMAIL }

/**
 * One row of Recents (SPEC §6.2): consecutive calls of one number on one day, newest first.
 *
 * @param key The oldest call's id: stable while the row exists (a new call joins at the newest end)
 */
data class RecentRow(val key: Long, val calls: List<CallEntry>) {
    val first: CallEntry get() = calls.first()
    val count: Int get() = calls.size

    /** Up to three kinds, newest first, for the direction icons. */
    val kinds: List<CallKind> get() = calls.take(3).map { it.kind }

    val unseen: Boolean get() = calls.any { it.unseen }

    /** A voicemail row (always one message: SPEC §17.3, its own player). */
    val voicemail: Boolean get() = first.kind == CallKind.VOICEMAIL

    /** A new missed call or a voicemail not heard yet: weight and a dot. */
    val news: Boolean get() = unseen || calls.any { it.unheard }
}

/** A day of rows (SPEC §6.1) and its rows. */
data class RecentDay(val day: LocalDate, val rows: List<RecentRow>)

/** How a day is named over its group (SPEC §6.1). */
sealed interface DayName {
    data object Today : DayName
    data object Yesterday : DayName

    /** Within the last week: the weekday. */
    data class Weekday(val day: LocalDate) : DayName

    /** Older: the date, with the year when it isn't this year. */
    data class Date(val day: LocalDate, val withYear: Boolean) : DayName
}

object Recents {
    /** Seconds in a minute and an hour, for [Duration]. */
    private const val MINUTE = 60L
    private const val HOUR = 3600L

    fun matches(call: CallEntry, filter: RecentsFilter): Boolean = when (filter) {
        RecentsFilter.ALL -> true
        RecentsFilter.MISSED -> call.kind == CallKind.MISSED
        RecentsFilter.RECEIVED -> call.kind == CallKind.INCOMING || call.kind == CallKind.ANSWERED_ELSEWHERE
        RecentsFilter.OUTGOING -> call.kind == CallKind.OUTGOING
        RecentsFilter.BLOCKED -> call.kind == CallKind.BLOCKED
        RecentsFilter.VOICEMAIL -> call.kind == CallKind.VOICEMAIL
    }

    /**
     * The list (SPEC §6.1, §6.2, LOGIKA §9.2): [calls] newest first through [filter], joined – the
     * same number on the same day and the same SIM with no other number between – and grouped by day
     * in [zone]. Joining follows the filter: two missed calls with an answered one between join under Missed.
     * [bySim]: only while the phone has two SIMs or more, whose names the rows show; with one, calls of a SIM gone the same day join too.
     */
    fun days(calls: List<CallEntry>, filter: RecentsFilter, zone: ZoneId, bySim: Boolean = true): List<RecentDay> {
        val days = ArrayList<RecentDay>()
        var rows = ArrayList<RecentRow>()
        var day: LocalDate? = null
        var joined = ArrayList<CallEntry>()
        fun closeRow() {
            if (joined.isNotEmpty()) rows += RecentRow(joined.last().id, joined)
            joined = ArrayList()
        }
        fun closeDay() {
            closeRow()
            day?.let { if (rows.isNotEmpty()) days += RecentDay(it, rows) }
            rows = ArrayList()
        }
        for (call in calls) {
            if (!matches(call, filter)) continue
            val callDay = dayOf(call.date, zone)
            if (callDay != day) {
                closeDay()
                day = callDay
            } else if (joined.isNotEmpty() && (joined.first().numberKey != call.numberKey || joined.first().postDial != call.postDial || (bySim && joined.first().account != call.account) || joined.first().kind == CallKind.VOICEMAIL || call.kind == CallKind.VOICEMAIL)) {
                // A voicemail is a row of its own (its player), never joined with calls or another voicemail; calls on another SIM are another row (the owner, 29 Nov 2026)
                closeRow()
            }
            joined += call
        }
        closeDay()
        return days
    }

    fun dayOf(time: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()

    /** The day's name over its group, seen [today]: Today, Yesterday, the weekday within a week, else the date. */
    fun dayName(day: LocalDate, today: LocalDate): DayName = when {
        day == today -> DayName.Today
        day == today.minusDays(1) -> DayName.Yesterday
        day.isAfter(today.minusDays(7)) && !day.isAfter(today) -> DayName.Weekday(day)
        else -> DayName.Date(day, withYear = day.year != today.year)
    }

    /** A call's length as the details say it (SPEC §25.1): seconds, minutes and seconds, or hours and minutes. */
    sealed interface Duration {
        data class Seconds(val s: Long) : Duration
        data class MinutesSeconds(val min: Long, val s: Long) : Duration
        data class HoursMinutes(val h: Long, val min: Long) : Duration
    }

    fun duration(seconds: Long): Duration = when {
        seconds < MINUTE -> Duration.Seconds(seconds.coerceAtLeast(0))
        seconds < HOUR -> Duration.MinutesSeconds(seconds / MINUTE, seconds % MINUTE)
        else -> Duration.HoursMinutes(seconds / HOUR, (seconds % HOUR) / MINUTE)
    }

    /** The new missed calls among [calls]: the badge on the Recents tab (SPEC §6.3). */
    fun unseenCount(calls: List<CallEntry>): Int = calls.count { it.unseen }

    /** Whether the voicemail filter shows: only when the history has voicemail (SPEC §6.1). */
    fun hasVoicemail(calls: List<CallEntry>): Boolean = calls.any { it.kind == CallKind.VOICEMAIL }

    /** Every call of [row]'s number in [calls] (the details page, SPEC §6.6), newest first. */
    fun callsOf(key: String, calls: List<CallEntry>): List<CallEntry> = calls.filter { it.numberKey == key }

    /**
     * [calls] with one key per number: a call whose number can't be read as valid (no region known, a number of
     * another country written without its code) takes the E.164 of the other calls with its last digits, when
     * they have only one; so it joins their rows and finds their contact, as it did by the last digits alone.
     */
    fun unified(calls: List<CallEntry>): List<CallEntry> {
        val exactByLoose = HashMap<String, MutableSet<String>>()
        for (call in calls) {
            if (call.presentation != Presentation.ALLOWED) continue
            val keys = PhoneBook.keysOf(call.number)
            if (keys.exact) exactByLoose.getOrPut(keys.loose) { HashSet() } += keys.key
        }
        if (exactByLoose.isEmpty()) return calls
        return calls.map { call ->
            if (call.presentation != Presentation.ALLOWED || call.numberKey.startsWith('+')) return@map call
            val keys = PhoneBook.keysOf(call.number)
            exactByLoose[keys.loose]?.singleOrNull()?.let { call.copy(numberKey = it) } ?: call
        }
    }
}
