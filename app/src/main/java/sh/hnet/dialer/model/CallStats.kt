package sh.hnet.dialer.model

/**
 * A row of Frequently called (SPEC §8.2): a contact (its numbers together) or an unknown number.
 *
 * @param number The number to call: the contact's most called one
 * @param contactId The contact, or null for a number no contact has
 * @param count Connected calls in the last 30 days
 * @param last When the latest of them was
 */
data class Frequent(val number: String, val numberKey: String, val contactId: Long?, val count: Int, val last: Long)

/**
 * A number of the history no contact has (search and T9 list it after the contacts, SPEC §5.4, §9).
 *
 * @param display The number as shown (formatted for the phone's country), which the typed digits are found in
 * @param place Its place or country, offline
 */
data class HistoryNumber(val number: String, val numberKey: String, val presentation: Presentation, val lastCall: Long, val display: String = number, val place: String? = null, val dialed: String = number)

/** A history number T9 or the search matched: the matched digits in [number] (for the highlight). */
data class HistoryMatch(val entry: HistoryNumber, val range: IntRange?)

/** Who a number of the history belongs to, as the contacts say: the contact and whether it is starred. */
data class NumberOwner(val contactId: Long, val starred: Boolean)

/** What the history says about how often numbers are called (LOGIKA §9.6), for Favorites, T9 and the search. */
object CallStats {
    /** Frequently called looks back this far. */
    const val DAYS = 30L
    private const val DAY_MS = 86_400_000L

    /** Frequently called shows at most this many rows. */
    const val SHOWN = 4

    /** Connected calls either way in the last [DAYS] days: what "how often called" counts. */
    private fun counts(call: CallEntry, now: Long): Boolean =
        (call.kind == CallKind.OUTGOING || call.kind == CallKind.INCOMING) && call.duration > 0 && call.date >= now - DAYS * DAY_MS && call.numberKey.isNotEmpty() && call.presentation == Presentation.ALLOWED

    /**
     * Frequently called (SPEC §8.2): the last 30 days, outgoing and received calls that connected,
     * scored by their count, ties by the newer; a contact's numbers together (its most called number
     * is the one to call); starred contacts left out (they are Favorites already); at most [SHOWN].
     *
     * @param owner The contact a number belongs to, or null
     */
    fun frequent(calls: List<CallEntry>, now: Long, owner: (String) -> NumberOwner?): List<Frequent> {
        // Per number first, then per contact
        val perNumber = LinkedHashMap<String, Tally>()
        for (call in calls) {
            if (!counts(call, now)) continue
            val tally = perNumber.getOrPut(call.numberKey) { Tally(call.numberKey) }
            tally.count++
            if (call.date > tally.last) {
                tally.last = call.date
                tally.number = call.number
            }
        }
        val groups = LinkedHashMap<String, Group>()
        for (tally in perNumber.values) {
            val who = owner(tally.number)
            if (who?.starred == true) continue
            val group = groups.getOrPut(who?.let { "contact:${it.contactId}" } ?: tally.key) { Group(who?.contactId) }
            group.count += tally.count
            group.last = maxOf(group.last, tally.last)
            // The contact's most called number, the newer on a tie
            val best = group.best
            if (best == null || tally.count > best.count || (tally.count == best.count && tally.last > best.last)) group.best = tally
        }
        return groups.values
            .sortedWith(compareByDescending<Group> { it.count }.thenByDescending { it.last })
            .take(SHOWN)
            .mapNotNull { group -> group.best?.let { Frequent(it.number, it.key, group.contactId, group.count, group.last) } }
    }

    private class Tally(val key: String, var count: Int = 0, var last: Long = 0, var number: String = "")

    private class Group(val contactId: Long?, var count: Int = 0, var last: Long = 0, var best: Tally? = null)

    /**
     * How often each contact was called in the last 30 days, for T9's order (SPEC §5.4): starred
     * first, then by this, then the list's order.
     */
    fun contactScores(calls: List<CallEntry>, now: Long, owner: (String) -> NumberOwner?): Map<Long, Int> {
        val scores = HashMap<Long, Int>()
        val owners = HashMap<String, NumberOwner?>()
        for (call in calls) {
            if (!counts(call, now)) continue
            val who = owners.getOrPut(call.numberKey) { owner(call.number) } ?: continue
            scores[who.contactId] = (scores[who.contactId] ?: 0) + 1
        }
        return scores
    }

    /** The history's numbers no contact has, each once, newest first (SPEC §5.4, §9). Hidden and unknown callers have no number to find. */
    fun unknownNumbers(calls: List<CallEntry>, isContact: (String) -> Boolean): List<HistoryNumber> {
        val seen = HashSet<String>()
        val numbers = ArrayList<HistoryNumber>()
        for (call in calls) {
            if (call.presentation != Presentation.ALLOWED || call.number.isBlank()) continue
            if (!seen.add(call.numberKey) || isContact(call.number)) continue
            numbers += HistoryNumber(call.number, call.numberKey, call.presentation, call.date, dialed = call.dialed)
        }
        return numbers
    }

    /** The history numbers holding the typed digits (T9 and the search: digits anywhere, with or without the country code). */
    fun findNumbers(numbers: List<HistoryNumber>, query: String, countryCode: String?): List<HistoryMatch> =
        numbers.mapNotNull { entry -> Search.findNumber(entry.display, query, countryCode)?.let { HistoryMatch(entry, it) } }
}
