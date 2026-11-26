package sh.hnet.dialer.model

import java.util.Locale

/**
 * The keypad's number as typed (SPEC §5.2): the characters without formatting and the cursor among
 * them, so formatting never moves the cursor. [cursorPlaced] is true once the user has tapped the
 * number: until then the cursor stays at the end and isn't drawn.
 */
data class NumberInput(val text: String = "", val cursor: Int = 0, val cursorPlaced: Boolean = false) {

    fun insert(chars: String): NumberInput {
        val kept = dialable(chars, atStart = cursor == 0 && !text.startsWith('+'))
        if (kept.isEmpty()) return this
        return copy(text = text.substring(0, cursor) + kept + text.substring(cursor), cursor = cursor + kept.length)
    }

    /** Long press on 0: `+` where a number can start with it, else the 0 the key was pressed for. */
    fun plus(): NumberInput = if (cursor == 0 && !text.startsWith('+')) insert("+") else insert("0")

    /** Delete: the character before the cursor. */
    fun backspace(): NumberInput {
        if (cursor == 0) return this
        val next = copy(text = text.removeRange(cursor - 1, cursor), cursor = cursor - 1)
        return if (next.text.isEmpty()) NumberInput() else next
    }

    /** Long press on Delete: everything. */
    fun clear(): NumberInput = NumberInput()

    /** A tap on the number puts the cursor at [index] among the characters; never before a leading `+`, which must stay first. */
    fun placeCursor(index: Int): NumberInput = copy(cursor = index.coerceIn(if (text.startsWith('+')) 1 else 0, text.length), cursorPlaced = text.isNotEmpty())

    companion object {
        /** What the keypad and paste keep (SPEC §5.2): digits, `*`, `#`, `,` (pause), `;` (wait), and `+` only at the very start. Letters are dropped, no vanity numbers. */
        fun dialable(chars: String, atStart: Boolean): String = buildString {
            chars.forEach { c ->
                when {
                    c in '0'..'9' || c == '*' || c == '#' || c == ',' || c == ';' -> append(c)
                    c == '+' && atStart && isEmpty() -> append(c)
                }
            }
        }

        /** A number given from outside (Edit number): its dialable characters, the cursor at the end. */
        fun of(number: String): NumberInput {
            val text = dialable(number.trim(), atStart = true)
            return NumberInput(text, text.length)
        }

        /**
         * The number of a `tel:` link (its decoded scheme-specific part): RFC 3966 parameters (`;name=value`)
         * are cut off, except `postd`, whose post-dial digits follow; the letters other apps use for a pause
         * (`p`) and a wait (`w`) become `,` and `;`. A bare `;` stays a wait.
         */
        fun ofTelUri(part: String): NumberInput {
            val segments = part.split(';')
            val postDial = segments.drop(1).firstOrNull { it.startsWith("postd=", ignoreCase = true) }?.substringAfter('=').orEmpty()
            // Post-dial digits come after a pause, unless they start with their own pause or wait
            val separator = if (postDial.isEmpty() || postDial.first() in "pPwW,;") "" else ","
            val number = (listOf(segments.first()) + segments.drop(1).filter { '=' !in it }).joinToString(";") + separator + postDial
            return of(pausesAndWaits(number))
        }

        /** p and w are a pause and a wait only after a digit or another pause: in a vanity number (1-800-FLOWERS) they are letters. */
        private fun pausesAndWaits(number: String): String {
            val mapped = StringBuilder()
            number.forEach { c ->
                val afterDigit = mapped.lastOrNull()?.let { it.isDigit() || it == ',' || it == ';' } == true
                mapped.append(if (afterDigit && c in "pP") ',' else if (afterDigit && c in "wW") ';' else c)
            }
            return mapped.toString()
        }

        /** Words that mark an extension in a stored number ("18 ext. 123", Polish "18 wew. 12"): a pause before its digits. */
        private val EXTENSION_WORDS = setOf("x", "ext", "extension", "wew")

        /**
         * A number stored in a contact, to call or to put on the keypad: unlike pasted text (SPEC §5.2),
         * its letters mean something, decided per run of letters. A lone `p` or `w` after a digit is a
         * pause or a wait (as in `tel:`); an extension word after a digit and before digits ("x", "ext.",
         * "wew.") a pause; any other run of letters the keys they are on (1-800-FLOWERS is 1-800-3569377,
         * as Telecom itself converts them).
         */
        fun ofStored(number: String): NumberInput {
            val text = StringBuilder()
            var i = 0
            while (i < number.length) {
                val c = number[i]
                if (!c.isLetter()) {
                    text.append(c)
                    i++
                    continue
                }
                var end = i
                while (end < number.length && number[end].isLetter()) end++
                val run = number.substring(i, end)
                // A dot closing the word ("ext.", "wew.") goes with it
                val afterRun = if (end < number.length && number[end] == '.') end + 1 else end
                val before = number.substring(0, i).trimEnd().lastOrNull()
                val afterDigit = before != null && (before.isDigit() || before == ',' || before == ';')
                val digitNext = number.substring(afterRun).trimStart().firstOrNull()?.isDigit() == true
                val word = run.lowercase(Locale.ROOT)
                when {
                    afterDigit && word == "p" -> text.append(',')
                    afterDigit && word == "w" -> text.append(';')
                    afterDigit && digitNext && word in EXTENSION_WORDS -> {
                        text.append(',')
                        end = afterRun
                    }
                    else -> run.forEach { letter -> text.append(T9.key(letter) ?: letter) }
                }
                i = end
            }
            return of(text.toString())
        }
    }
}
