package sh.hnet.dialer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Frequently called, T9's order and the history's unknown numbers (SPEC §5.4, §8.2, LOGIKA §9.6). */
class CallStatsTest {
    private val day = 86_400_000L
    private val now = 100 * day
    private var nextId = 1L

    private fun call(number: String, kind: CallKind = CallKind.OUTGOING, daysAgo: Long = 1, duration: Long = 60, presentation: Presentation = Presentation.ALLOWED) =
        CallEntry(nextId++, number, presentation, kind, now - daysAgo * day, duration)

    // Anna has two numbers, Ben is starred, everything else is unknown
    private val owners = mapOf("601111111" to NumberOwner(1, false), "221111111" to NumberOwner(1, false), "602222222" to NumberOwner(2, true))
    private val owner: (String) -> NumberOwner? = { owners[PhoneBook.keysOf(it).loose] }

    @Test
    fun countsConnectedCallsOfTheLast30DaysPerContactStarredLeftOut() {
        val calls = listOf(
            call("601111111"), call("+48 601 111 111", CallKind.INCOMING), call("22 111 11 11"),
            call("602222222"), call("602222222"), call("602222222"), call("602222222"),
            call("700000000"), call("700000000"),
            // Not counted: missed, not connected, too old, hidden
            call("800000000", CallKind.MISSED), call("800000000", duration = 0), call("800000000", daysAgo = 31), call("", presentation = Presentation.RESTRICTED),
        )
        val frequent = CallStats.frequent(calls, now, owner)
        assertEquals(listOf(1L, null), frequent.map { it.contactId })
        assertEquals(listOf(3, 2), frequent.map { it.count })
        // Anna's most called number is the one to call
        assertEquals("601111111", PhoneBook.keysOf(frequent.first().number).loose)
    }

    @Test
    fun tiesGoToTheNewerAndAtMostFourShow() {
        val calls = (1..6).map { call("70000000$it", daysAgo = it.toLong()) }
        val frequent = CallStats.frequent(calls, now, owner)
        assertEquals(CallStats.SHOWN, frequent.size)
        assertEquals("700000001", frequent.first().number)
    }

    @Test
    fun contactScoresForT9() {
        val calls = listOf(call("601111111"), call("221111111"), call("602222222"), call("700000000"))
        assertEquals(mapOf(1L to 2, 2L to 1), CallStats.contactScores(calls, now, owner))
    }

    @Test
    fun unknownNumbersOnceNewestFirstAndFoundByDigits() {
        val calls = listOf(call("700 000 001", daysAgo = 1), call("601111111", daysAgo = 2), call("700000001", daysAgo = 3), call("700000002", daysAgo = 4), call("", presentation = Presentation.RESTRICTED))
        val numbers = CallStats.unknownNumbers(calls) { owners.containsKey(PhoneBook.keysOf(it).loose) }
        assertEquals(listOf("700 000 001", "700000002"), numbers.map { it.number })
        val found = CallStats.findNumbers(numbers, "0001", "48")
        assertEquals(listOf("700 000 001"), found.map { it.entry.number })
        assertTrue(found.single().range != null)
    }
}
