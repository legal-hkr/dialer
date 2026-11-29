package sh.hnet.dialer.model

/**
 * One message of an RTT conversation (LOGIKA §20.3): the other side's ([remote]) or ours; [done] once
 * its line ended (a remote message still being typed grows in place). [order] is when it began.
 */
data class RttMessage(val remote: Boolean, val text: String, val done: Boolean, val order: Long)

/** A bubble's place in its group of one side's messages in a row: the group's corners are drawn from it (as Messages, its SPEC §4.1). */
enum class GroupPosition {
    SINGLE, FIRST, MIDDLE, LAST;

    val startsGroup: Boolean get() = this == SINGLE || this == FIRST
    val endsGroup: Boolean get() = this == SINGLE || this == LAST

    companion object {
        /** The positions of [messages] in order: one side's messages in a row make a group (a call is one sitting, no time between them counts). */
        fun of(messages: List<RttMessage>): List<GroupPosition> = messages.indices.map { index ->
            val joinsPrevious = index > 0 && messages[index - 1].remote == messages[index].remote
            val joinedByNext = index < messages.lastIndex && messages[index + 1].remote == messages[index].remote
            when {
                joinsPrevious && joinedByNext -> MIDDLE
                joinsPrevious -> LAST
                joinedByNext -> FIRST
                else -> SINGLE
            }
        }
    }
}

/**
 * An RTT conversation as the screen shows it (LOGIKA §20.3), kept in memory for the call only (D15):
 * the messages by when they began, and [draft] – our message being typed, sent as typed ([flush]).
 * Pure, tested on the JVM; the stream carries T.140 text: Backspace erases, a line end ends a message.
 */
data class RttTranscript(
    val messages: List<RttMessage> = emptyList(),
    val draft: String = "",
    /** What of [draft] the other side has: the next [flush] sends the difference. */
    private val sent: String = "",
    private val draftOrder: Long? = null,
    private val next: Long = 0,
    /** Where in an escape sequence of the other side's the stream is (0 none, 1 after ESC, 2 and on inside ESC [ …): its characters aren't text. */
    private val escape: Int = 0,
) {
    /** Text from the other side as it came, any length: appended to their message being typed, Backspace and line ends applied. */
    fun received(chunk: String): RttTranscript {
        val list = messages.toMutableList()
        var order = next
        var inEscape = escape
        // The message being typed: the latest remote one not yet ended; its text built up in one place for the whole chunk
        var open = list.indexOfLast { it.remote && !it.done }
        val text = StringBuilder(if (open >= 0) list[open].text else "")
        fun store(done: Boolean) {
            if (open < 0) return
            list[open] = list[open].copy(text = text.toString(), done = done)
            if (done) {
                open = -1
                text.setLength(0)
            }
        }
        for (c in chunk) {
            // A control sequence (SGR colors and the like): ESC [ parameters final; anything else ends it, and a broken one swallows no text
            when {
                inEscape == 1 && c == '[' -> {
                    inEscape = 2
                    continue
                }
                inEscape == 1 -> {
                    inEscape = 0
                    // A two-character sequence (ESC and a letter)
                    if (c in '@'..'_') continue
                }
                inEscape >= 2 && c in ' '..'?' && inEscape < MAX_ESCAPE -> {
                    inEscape++
                    continue
                }
                inEscape >= 2 -> {
                    inEscape = 0
                    if (c in '@'..'~') continue
                }
            }
            when {
                c == ESCAPE -> inEscape = 1
                c == BOM -> Unit
                c == BACKSPACE -> if (open >= 0 && text.isNotEmpty()) {
                    // One character back within the message being typed; ended messages stay as they are
                    val pair = text.length >= 2 && Character.isLowSurrogate(text.last()) && Character.isHighSurrogate(text[text.length - 2])
                    text.setLength(text.length - if (pair) 2 else 1)
                }
                c == '\r' || c == '\n' || c == LINE_SEPARATOR -> store(done = true)
                // Other control characters (a bell, C1 codes) aren't text; a tab is
                c != '\t' && (c < ' ' || c in '\u007F'..'\u009F') -> Unit
                else -> {
                    if (open < 0) {
                        list += RttMessage(remote = true, text = "", done = false, order = order++)
                        open = list.lastIndex
                    }
                    text.append(c)
                }
            }
        }
        store(done = false)
        // An ended remote message that was left empty isn't a message
        val kept = list.filterNot { it.remote && it.done && it.text.isEmpty() }
        return copy(messages = limited(kept), next = order, escape = inEscape)
    }

    /** Our message as the field now holds it (a line end in it doesn't count: Enter ends the message). Nothing goes out until [flush]. */
    fun typed(text: String): RttTranscript {
        val clean = text.filterNot { it == '\n' || it == '\r' || it == LINE_SEPARATOR }
        if (clean == draft) return this
        val order = if (clean.isEmpty()) null else draftOrder ?: next
        val advanced = if (draftOrder == null && order != null) next + 1 else next
        return copy(draft = clean, draftOrder = order, next = advanced)
    }

    /**
     * What goes out for our message now: Backspace for each character of what the other side has past
     * what it shares with [draft], then the new rest; the conversation then counts it as sent.
     */
    fun flush(): Pair<RttTranscript, String> {
        if (sent == draft) return this to ""
        // commonPrefixWith never ends inside a surrogate pair
        val common = sent.commonPrefixWith(draft)
        val erased = sent.substring(common.length).let { it.codePointCount(0, it.length) }
        return copy(sent = draft) to BACKSPACE.toString().repeat(erased) + draft.substring(common.length)
    }

    /** Enter: our message ends – it becomes a message of the conversation, what wasn't sent and a line end go out; null with nothing typed. */
    fun entered(): Pair<RttTranscript, String>? {
        if (draft.isEmpty()) return null
        val (flushed, out) = flush()
        val message = RttMessage(remote = false, text = draft, done = true, order = draftOrder ?: next)
        val list = (flushed.messages + message).sortedBy { it.order }
        return flushed.copy(messages = limited(list), draft = "", sent = "", draftOrder = null, next = maxOf(next, message.order + 1)) to out + "\n"
    }

    /**
     * RTT stopped (back to voice): the other side's message being typed ends where it stood, and our
     * message counts as not sent – it goes out whole when RTT comes back in this call.
     */
    fun closed(): RttTranscript {
        val list = messages.map { if (it.remote && !it.done) it.copy(done = true) else it }.filterNot { it.remote && it.text.isEmpty() }
        return copy(messages = list, sent = "", escape = 0)
    }

    /** At most [MAX_CHARS] characters: the oldest ended messages go first (a flood can't fill the memory). */
    private fun limited(list: List<RttMessage>): List<RttMessage> {
        var total = list.sumOf { it.text.length }
        if (total <= MAX_CHARS) return list
        val kept = list.toMutableList()
        while (total > MAX_CHARS && kept.isNotEmpty()) {
            val oldest = kept.indexOfFirst { it.done }
            if (oldest < 0) {
                // One endless message being typed: its start goes (never half a surrogate pair)
                val text = kept[0].text
                var from = text.length - MAX_CHARS
                if (from > 0 && Character.isLowSurrogate(text[from])) from++
                kept[0] = kept[0].copy(text = text.substring(from))
                break
            }
            total -= kept[oldest].text.length
            kept.removeAt(oldest)
        }
        return kept
    }

    companion object {
        /** T.140's Backspace. */
        const val BACKSPACE = '\u0008'

        /** T.140's line separator (some phones end a line with it). */
        const val LINE_SEPARATOR = '\u2028'

        /** The byte order mark T.140 may start the stream with. */
        const val BOM = '\uFEFF'

        /** Starts a control sequence (T.140 allows SGR for colors). */
        const val ESCAPE = '\u001B'

        const val MAX_CHARS = 20_000

        /** The longest control sequence taken as one (with ESC and "["); a longer one is broken, its rest text again. */
        private const val MAX_ESCAPE = 18
    }
}
