package sh.hnet.dialer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreeningNotesTest {
    private val hour = 3_600_000L

    @Test
    fun `the carrier's window from the emergency call`() {
        assertEquals(1_000L + 2 * hour, EmergencyPause.until(1_000L, 7_200))
        assertEquals(1_000L + 600_000, EmergencyPause.until(1_000L, 600))
        // A week is the longest the platform takes
        assertEquals(7 * 24 * hour, EmergencyPause.until(0L, 604_800))
    }

    @Test
    fun `no window, a negative one and one past a week`() {
        assertNull(EmergencyPause.until(1_000L, 0))
        // Until the user turns blocking back on, which only the system's screen can: the default
        assertEquals(2 * hour, EmergencyPause.until(0L, -1))
        assertEquals(2 * hour, EmergencyPause.until(0L, 604_801))
        // Unreadable: the default
        assertEquals(2 * hour, EmergencyPause.until(0L, null))
    }

    @Test
    fun `the pause going on is the latest that hasn't ended`() {
        assertEquals(5_000L, EmergencyPause.current(listOf(3_000L, 5_000L), now = 4_000L))
        assertNull(EmergencyPause.current(listOf(3_000L, 4_000L), now = 4_000L))
        assertNull(EmergencyPause.current(emptyList(), now = 4_000L))
        // Further than a week ahead: a clock that was wrong, no pause
        assertNull(EmergencyPause.current(listOf(4_000L + 7 * 24 * hour + 1), now = 4_000L))
        assertEquals(4_000L + 7 * 24 * hour, EmergencyPause.current(listOf(4_000L + 7 * 24 * hour), now = 4_000L))
    }

    private fun call(id: Long, number: String, date: Long, kind: CallKind = CallKind.BLOCKED, presentation: Presentation = Presentation.ALLOWED) =
        CallEntry(id = id, number = number, presentation = presentation, kind = kind, date = date)

    private val block = ScreeningNote.Rule(RuleReason.Prefix("+4822800"))

    @Test
    fun `a record finds its call by number and time`() {
        val calls = listOf(call(2, "+48228001234", 100_000), call(1, "+48228001234", 50_000))
        val records = listOf(ScreeningRecord(ScreeningRecords.key("228001234", Presentation.ALLOWED), 100_400, block))
        val attached = ScreeningRecords.attach(calls, records)
        assertEquals(block, attached[0].screening)
        assertNull(attached[1].screening)
    }

    @Test
    fun `no note when too far in time, for another number or an outgoing call`() {
        val records = listOf(ScreeningRecord(ScreeningRecords.key("+48228001234", Presentation.ALLOWED), 100_000, block))
        assertNull(ScreeningRecords.attach(listOf(call(1, "+48228001234", 100_000 + ScreeningRecords.MATCH_MS + 1)), records)[0].screening)
        assertNull(ScreeningRecords.attach(listOf(call(1, "+48601234567", 100_000)), records)[0].screening)
        assertNull(ScreeningRecords.attach(listOf(call(1, "+48228001234", 100_000, CallKind.OUTGOING)), records)[0].screening)
    }

    @Test
    fun `a hidden number's record and the pause`() {
        val records = listOf(ScreeningRecord(ScreeningRecords.key(null, Presentation.RESTRICTED), 10_000, ScreeningNote.EmergencyPause))
        val attached = ScreeningRecords.attach(listOf(call(1, "", 9_000, CallKind.INCOMING, Presentation.RESTRICTED)), records)
        assertEquals(ScreeningNote.EmergencyPause, attached[0].screening)
    }

    @Test
    fun `one record goes to one call, the nearest`() {
        val key = ScreeningRecords.key("+48228001234", Presentation.ALLOWED)
        val calls = listOf(call(2, "+48228001234", 106_000), call(1, "+48228001234", 101_000))
        val attached = ScreeningRecords.attach(calls, listOf(ScreeningRecord(key, 100_000, block)))
        assertNull(attached[0].screening)
        assertEquals(block, attached[1].screening)
    }

    @Test
    fun `records kept are the newest of 90 days`() {
        val now = 100L * 24 * hour
        val old = ScreeningRecord("k", now - ScreeningRecords.MAX_AGE_MS - 1, block)
        val fresh = ScreeningRecord("k", now - 1, block)
        assertEquals(listOf(fresh), ScreeningRecords.trim(listOf(old, fresh), now))
        val many = (1..ScreeningRecords.MAX + 10).map { ScreeningRecord("k", now - it, block) }
        assertEquals(ScreeningRecords.MAX, ScreeningRecords.trim(many, now).size)
        assertEquals(now - 1, ScreeningRecords.trim(many, now).first().time)
    }

    @Test
    fun `stored records read back, damaged lines left out`() {
        val records = listOf(
            ScreeningRecord("228001234", 1, block),
            ScreeningRecord("presentation:RESTRICTED", 2, ScreeningNote.Rule(RuleReason.Hidden)),
            ScreeningRecord("601234567", 3, ScreeningNote.Rule(RuleReason.Unknown)),
            ScreeningRecord("307654321", 4, ScreeningNote.Rule(RuleReason.Country("DE"))),
            ScreeningRecord("307654321", 5, ScreeningNote.EmergencyPause),
        )
        assertEquals(records, ScreeningRecords.decode(ScreeningRecords.encode(records)))
        assertEquals(emptyList<ScreeningRecord>(), ScreeningRecords.decode(null))
        assertEquals(records, ScreeningRecords.decode(ScreeningRecords.encode(records) + "\nbroken\n\u001Fx\u001FE\nk\u001F1\u001FZ"))
    }
}
