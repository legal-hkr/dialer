package sh.hnet.dialer.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Recents' rules (SPEC §6.1, §6.2, LOGIKA §9.2), row by row. */
class RecentsTest {
    // The phone's region as the app sets it: national numbers are read as Polish ones
    @Before
    fun polish() {
        PhoneBook.region = "PL"
    }

    @After
    fun noRegion() {
        PhoneBook.region = ""
    }

    private val zone: ZoneId = ZoneOffset.UTC

    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 11, day, hour, minute).toInstant(ZoneOffset.UTC).toEpochMilli()

    private var nextId = 1L

    private fun call(number: String, kind: CallKind, time: Long, presentation: Presentation = Presentation.ALLOWED, unseen: Boolean = false) =
        CallEntry(nextId++, number, presentation, kind, time, unseen = unseen)

    @Test
    fun callsOnAnotherSimAreAnotherRow() {
        // The owner, 29 Nov 2026: rows join only within one SIM
        val calls = listOf(
            call("+48601234567", CallKind.MISSED, at(27, 14)).copy(account = "sim2"),
            call("+48601234567", CallKind.MISSED, at(27, 13)).copy(account = "sim1"),
            call("+48601234567", CallKind.INCOMING, at(27, 12)).copy(account = "sim1"),
        )
        val rows = Recents.days(calls, RecentsFilter.ALL, zone).single().rows
        assertEquals(listOf(1, 2), rows.map { it.count })
    }

    @Test
    fun withOneSimCallsOfAnotherJoinAgain() {
        // A SIM taken out the same day: its name isn't shown, so its calls don't split the row
        val calls = listOf(
            call("+48601234567", CallKind.MISSED, at(27, 14)).copy(account = "sim2"),
            call("+48601234567", CallKind.MISSED, at(27, 13)).copy(account = "sim1"),
        )
        assertEquals(listOf(2), Recents.days(calls, RecentsFilter.ALL, zone, bySim = false).single().rows.map { it.count })
    }

    @Test
    fun threeConsecutiveCallsOfOneNumberOnOneDayAreOneRow() {
        val calls = listOf(
            call("+48601234567", CallKind.MISSED, at(27, 14)),
            call("601 234 567", CallKind.OUTGOING, at(27, 13)),
            call("0048601234567", CallKind.INCOMING, at(27, 12)),
        )
        val days = Recents.days(calls, RecentsFilter.ALL, zone)
        assertEquals(1, days.size)
        val row = days.single().rows.single()
        assertEquals(3, row.count)
        assertEquals(listOf(CallKind.MISSED, CallKind.OUTGOING, CallKind.INCOMING), row.kinds)
        assertEquals(calls.last().id, row.key)
    }

    @Test
    fun anotherNumberBetweenOrAnotherDaySplitsTheRow() {
        val calls = listOf(
            call("601234567", CallKind.INCOMING, at(27, 14)),
            call("222333444", CallKind.INCOMING, at(27, 13)),
            call("601234567", CallKind.INCOMING, at(27, 12)),
            call("601234567", CallKind.INCOMING, at(26, 23)),
        )
        val days = Recents.days(calls, RecentsFilter.ALL, zone)
        assertEquals(listOf(3, 1), days.map { it.rows.size })
        assertEquals(listOf(LocalDate.of(2026, 11, 27), LocalDate.of(2026, 11, 26)), days.map { it.day })
    }

    @Test
    fun joiningFollowsTheFilter() {
        val calls = listOf(
            call("601234567", CallKind.MISSED, at(27, 14)),
            call("222333444", CallKind.INCOMING, at(27, 13)),
            call("601234567", CallKind.MISSED, at(27, 12)),
        )
        val missed = Recents.days(calls, RecentsFilter.MISSED, zone).single().rows.single()
        assertEquals(2, missed.count)
        assertEquals(3, Recents.days(calls, RecentsFilter.ALL, zone).single().rows.size)
    }

    @Test
    fun privateCallsJoinWithEachOtherNeverWithANumber() {
        val calls = listOf(
            call("", CallKind.MISSED, at(27, 14), Presentation.RESTRICTED),
            call("", CallKind.MISSED, at(27, 13), Presentation.RESTRICTED),
            call("", CallKind.MISSED, at(27, 12), Presentation.UNKNOWN),
        )
        assertEquals(listOf(2, 1), Recents.days(calls, RecentsFilter.ALL, zone).single().rows.map { it.count })
    }

    @Test
    fun numbersWithoutDigitsKeepTheirOwnRows() {
        val calls = listOf(
            call("alice@sip.example", CallKind.INCOMING, at(27, 14)),
            call("bob@sip.example", CallKind.INCOMING, at(27, 13)),
        )
        assertEquals(2, Recents.days(calls, RecentsFilter.ALL, zone).single().rows.size)
    }

    @Test
    fun aNewCallJoiningTheTopRowKeepsItsKey() {
        val older = call("601234567", CallKind.MISSED, at(27, 13))
        val before = Recents.days(listOf(older), RecentsFilter.ALL, zone).single().rows.single().key
        val after = Recents.days(listOf(call("601234567", CallKind.MISSED, at(27, 14)), older), RecentsFilter.ALL, zone).single().rows.single().key
        assertEquals(before, after)
    }

    @Test
    fun filters() {
        val kinds = CallKind.entries.map { call("601234567", it, at(27, 10)) }
        fun shown(filter: RecentsFilter) = kinds.filter { Recents.matches(it, filter) }.map { it.kind }
        assertEquals(CallKind.entries, shown(RecentsFilter.ALL))
        assertEquals(listOf(CallKind.MISSED), shown(RecentsFilter.MISSED))
        assertEquals(listOf(CallKind.INCOMING, CallKind.ANSWERED_ELSEWHERE), shown(RecentsFilter.RECEIVED))
        assertEquals(listOf(CallKind.OUTGOING), shown(RecentsFilter.OUTGOING))
        assertEquals(listOf(CallKind.BLOCKED), shown(RecentsFilter.BLOCKED))
        assertEquals(listOf(CallKind.VOICEMAIL), shown(RecentsFilter.VOICEMAIL))
    }

    @Test
    fun dayNames() {
        val today = LocalDate.of(2026, 11, 27)
        assertEquals(DayName.Today, Recents.dayName(today, today))
        assertEquals(DayName.Yesterday, Recents.dayName(today.minusDays(1), today))
        assertEquals(DayName.Weekday(today.minusDays(6)), Recents.dayName(today.minusDays(6), today))
        assertEquals(DayName.Date(today.minusDays(7), withYear = false), Recents.dayName(today.minusDays(7), today))
        assertEquals(DayName.Date(LocalDate.of(2025, 12, 31), withYear = true), Recents.dayName(LocalDate.of(2025, 12, 31), today))
    }

    @Test
    fun durations() {
        assertEquals(Recents.Duration.Seconds(42), Recents.duration(42))
        assertEquals(Recents.Duration.MinutesSeconds(4, 12), Recents.duration(252))
        assertEquals(Recents.Duration.HoursMinutes(1, 2), Recents.duration(3725))
    }

    @Test
    fun unseenMissedCallsMarkTheRowAndCountForTheBadge() {
        val calls = listOf(
            call("601234567", CallKind.MISSED, at(27, 14), unseen = true),
            call("601234567", CallKind.MISSED, at(27, 13)),
            call("222333444", CallKind.MISSED, at(27, 12), unseen = true),
        )
        assertEquals(2, Recents.unseenCount(calls))
        val rows = Recents.days(calls, RecentsFilter.ALL, zone).single().rows
        assertTrue(rows[0].unseen)
        assertTrue(rows[1].unseen)
        assertFalse(Recents.days(calls.drop(1).take(1), RecentsFilter.ALL, zone).single().rows.single().unseen)
    }

    @Test
    fun theDetailsHaveEveryCallOfTheNumber() {
        val calls = listOf(
            call("+48601234567", CallKind.MISSED, at(27, 14)),
            call("222333444", CallKind.INCOMING, at(27, 13)),
            call("601234567", CallKind.OUTGOING, at(20, 9)),
        )
        assertEquals(listOf(calls[0].id, calls[2].id), Recents.callsOf(calls[0].numberKey, calls).map { it.id })
    }

    @Test
    fun daysFollowTheLocalMidnightNotUtc() {
        // 23:30 and 00:30 in Warsaw (UTC+1 in November): two days there, one day in UTC
        val warsaw = ZoneId.of("Europe/Warsaw")
        val late = LocalDateTime.of(2026, 11, 20, 23, 30).atZone(warsaw).toInstant().toEpochMilli()
        val early = LocalDateTime.of(2026, 11, 21, 0, 30).atZone(warsaw).toInstant().toEpochMilli()
        val calls = listOf(call("601234567", CallKind.OUTGOING, early), call("601234567", CallKind.OUTGOING, late))
        assertEquals(listOf(LocalDate.of(2026, 11, 21), LocalDate.of(2026, 11, 20)), Recents.days(calls, RecentsFilter.ALL, warsaw).map { it.day })
        assertEquals(1, Recents.days(calls, RecentsFilter.ALL, ZoneOffset.UTC).size)
    }

    @Test
    fun theVoicemailFilterOnlyWithVoicemail() {
        assertEquals(false, Recents.hasVoicemail(listOf(call("601234567", CallKind.MISSED, at(1, 10)))))
        assertEquals(true, Recents.hasVoicemail(listOf(call("601234567", CallKind.VOICEMAIL, at(1, 10)))))
    }

    @Test
    fun aVoicemailIsAlwaysARowOfItsOwn() {
        val calls = listOf(
            call("601234567", CallKind.MISSED, at(1, 10, 5)),
            call("601234567", CallKind.VOICEMAIL, at(1, 10, 4)),
            call("601234567", CallKind.VOICEMAIL, at(1, 10, 3)),
            call("601234567", CallKind.MISSED, at(1, 10, 2)),
        )
        val rows = Recents.days(calls, RecentsFilter.ALL, zone).single().rows
        assertEquals(listOf(1, 1, 1, 1), rows.map { it.count })
        assertEquals(listOf(false, true, true, false), rows.map { it.voicemail })
    }

    @Test
    fun anUnheardVoicemailIsNewsButNotAnUnseenMissedCall() {
        val unheard = CallEntry(99, "601234567", Presentation.ALLOWED, CallKind.VOICEMAIL, at(1, 9), unheard = true)
        val row = Recents.days(listOf(unheard), RecentsFilter.ALL, zone).single().rows.single()
        assertEquals(true, row.news)
        assertEquals(false, row.unseen)
    }

    @Test
    fun aCallBackKeepsItsExtension() {
        val call = CallEntry(1, "+48221234567", Presentation.ALLOWED, CallKind.OUTGOING, 0, postDial = ",,12")
        assertEquals("+48221234567,,12", call.dialed)
        assertEquals(CallEntry(2, "+48221234567", Presentation.ALLOWED, CallKind.OUTGOING, 0).numberKey, call.numberKey)
    }

    @Test
    fun withoutARegionANationalNumberStillJoinsItsInternationalOne() {
        // No network and a language without a country: "601 234 567" can't be read, "+48 601 234 567" can
        PhoneBook.region = ""
        val calls = listOf(call("+48601234567", CallKind.MISSED, at(27, 14)), call("601 234 567", CallKind.OUTGOING, at(27, 13)))
        assertEquals(2, Recents.days(calls, RecentsFilter.ALL, zone).single().rows.size)
        val unified = Recents.unified(calls)
        assertEquals(1, Recents.days(unified, RecentsFilter.ALL, zone).single().rows.size)
        assertEquals("+48601234567", unified[1].numberKey)
    }
}
