package sh.hnet.dialer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RttTranscriptTest {
    private fun RttTranscript.texts() = messages.map { (if (it.remote) "<" else ">") + it.text + (if (it.done) "" else "|") }

    /** Types [text] and sends it: what went out. */
    private fun RttTranscript.send(text: String) = typed(text).flush()

    @Test
    fun `the other side's text grows in place until a line ends`() {
        val t = RttTranscript().received("Cze").received("ść\nJestem")
        assertEquals(listOf("<Cześć", "<Jestem|"), t.texts())
    }

    @Test
    fun `backspace erases within the message being typed only`() {
        val t = RttTranscript().received("Ala\nmaa\b kota\b\b\b\b\b\b\b\b\b")
        assertEquals(listOf("<Ala", "<|"), t.texts())
        // Across reads, and with nothing being typed it does nothing
        assertEquals(listOf("<a", "<b|"), RttTranscript().received("a\n\b").received("bc").received("\b").texts())
        // An emoji is one character, also when its halves come in two reads
        assertEquals(listOf("<a|"), RttTranscript().received("a😀\b").texts())
        assertEquals(listOf("<a😀|"), RttTranscript().received("a\uD83D").received("\uDE00").texts())
    }

    @Test
    fun `every kind of line end, a BOM, and empty lines`() {
        val t = RttTranscript().received("\uFEFFa\r\nb\rc\u2028d\n\n\ne")
        assertEquals(listOf("<a", "<b", "<c", "<d", "<e|"), t.texts())
        // A CR LF split between two reads is still one line end; a BOM in the middle is no text
        assertEquals(listOf("<a", "<b|"), RttTranscript().received("a\r").received("\nb\uFEFF").texts())
    }

    @Test
    fun `control sequences and other control characters aren't text`() {
        val t = RttTranscript().received("a\u001B[31mred\u001B[0m\u0007\u0085\tb")
        assertEquals(listOf("<ared\tb|"), t.texts())
        // A sequence split between reads
        assertEquals(listOf("<ab|"), RttTranscript().received("a\u001B[3").received("1mb").texts())
        // A lone or broken ESC swallows no text, line end or backspace
        assertEquals(listOf("<a", "<żółw ma|"), RttTranscript().received("a\u001B\nżółw ma").texts())
        assertEquals(listOf("<ż|"), RttTranscript().received("\u001B[1żx\b").texts())
    }

    @Test
    fun `our text goes out as typed, corrections as backspaces`() {
        val (t1, out1) = RttTranscript().send("Hej")
        assertEquals("Hej", out1)
        val (t2, out2) = t1.send("Hello")
        assertEquals("\bllo", out2)
        val (t3, out3) = t2.send("")
        assertEquals("\b\b\b\b\b", out3)
        assertEquals("", t3.draft)
        // Nothing new, nothing out
        assertEquals("", t3.flush().second)
        // An emoji erased with one backspace
        assertEquals("\b", RttTranscript().send("a😀").first.send("a").second)
        // A line end pasted into the field isn't sent: Enter ends the message
        assertEquals("ab", RttTranscript().send("a\nb").second)
    }

    @Test
    fun `enter ends our message, in order of when it began`() {
        var t = RttTranscript().send("Nic nie").first
        t = t.received("Cześć")
        t = t.typed("Nic nie szkodzi")
        // What wasn't sent yet goes with the line end
        val (ended, out) = t.entered()!!
        assertEquals(" szkodzi\n", out)
        assertEquals(listOf(">Nic nie szkodzi", "<Cześć|"), ended.texts())
        assertEquals("", ended.draft)
        assertNull(ended.entered())
        // The next message of ours comes after; one cleared and typed again keeps no old place
        val next = ended.typed("x").typed("").received("\n").typed("Pa").entered()!!.first
        assertEquals(listOf(">Nic nie szkodzi", "<Cześć", ">Pa"), next.texts())
    }

    @Test
    fun `back to voice and RTT again`() {
        var t = RttTranscript().received("Hal").send("Hel").first
        t = t.closed()
        // The other side's message ended where it stood; ours goes out whole on the new stream
        assertEquals(listOf("<Hal"), t.texts())
        assertEquals("Hello", t.send("Hello").second)
        assertEquals(listOf("<Hal", "<lo|"), t.received("lo").texts())
    }

    @Test
    fun `a flood keeps the newest text`() {
        val long = "x".repeat(RttTranscript.MAX_CHARS - 6)
        val t = RttTranscript().received("first\n").received(long + "\n").received("last")
        assertEquals(listOf("<$long", "<last|"), t.texts())
        val endless = RttTranscript().received("y".repeat(RttTranscript.MAX_CHARS + 5))
        assertEquals(RttTranscript.MAX_CHARS, endless.messages.single().text.length)
    }

    @Test
    fun `one side's messages in a row make a group`() {
        fun m(remote: Boolean, order: Long) = RttMessage(remote, "x", done = true, order = order)
        val messages = listOf(m(true, 0), m(true, 1), m(true, 2), m(false, 3), m(true, 4), m(false, 5), m(false, 6))
        assertEquals(
            listOf(GroupPosition.FIRST, GroupPosition.MIDDLE, GroupPosition.LAST, GroupPosition.SINGLE, GroupPosition.SINGLE, GroupPosition.FIRST, GroupPosition.LAST),
            GroupPosition.of(messages),
        )
        assertEquals(emptyList<GroupPosition>(), GroupPosition.of(emptyList()))
    }

    @Test
    fun `one to three emoji are shown large`() {
        assertTrue(Emoji.onlyEmoji("\uD83D\uDE00"))
        assertTrue(Emoji.onlyEmoji(" \uD83D\uDE00 \uD83D\uDC4D "))
        assertFalse(Emoji.onlyEmoji("\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00"))
        assertFalse(Emoji.onlyEmoji("ok \uD83D\uDE00"))
        assertFalse(Emoji.onlyEmoji(""))
    }
}
