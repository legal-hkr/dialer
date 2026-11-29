package sh.hnet.dialer.model

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockingRulesTest {
    private val silence = RuleAction.SILENCE
    private val block = RuleAction.BLOCK

    private fun caller(number: String, region: String = "PL", contact: Boolean = false) =
        IncomingCaller(number, PhoneNumbers.international(number, region), PhoneNumbers.countryOf(number, region), contact = contact)

    @After
    fun noHome() {
        PhoneNumbers.homeRegion = null
    }

    @Test
    fun `no rules let everything ring`() {
        val rules = BlockingRules()
        assertFalse(rules.active)
        assertEquals(Verdict.ALLOW, Screening.decide(rules, IncomingCaller(null)))
        assertEquals(Verdict.ALLOW, Screening.decide(rules, caller("+48221234567")))
    }

    @Test
    fun `contacts and emergency numbers always pass`() {
        val rules = BlockingRules(hidden = block, unknown = block, numbers = listOf(NumberRule.Country("PL", block)))
        assertEquals(Verdict.ALLOW, Screening.decide(rules, caller("+48221234567", contact = true)))
        assertEquals(Verdict.ALLOW, Screening.decide(rules, IncomingCaller("112", emergency = true)))
    }

    @Test
    fun `a hidden number follows only its own rule`() {
        assertEquals(Verdict(silence, RuleReason.Hidden), Screening.decide(BlockingRules(hidden = silence), IncomingCaller(null)))
        // Not in contacts says nothing about a number not given
        assertEquals(Verdict.ALLOW, Screening.decide(BlockingRules(unknown = block), IncomingCaller(null)))
    }

    @Test
    fun `not in contacts`() {
        assertEquals(Verdict(block, RuleReason.Unknown), Screening.decide(BlockingRules(unknown = block), caller("+48221234567")))
    }

    @Test
    fun `without the contacts no rule over numbers applies`() {
        val rules = BlockingRules(hidden = block, unknown = block, numbers = listOf(NumberRule.Prefix("+48", block)))
        assertEquals(Verdict.ALLOW, Screening.decide(rules, IncomingCaller("+48221234567", "+48221234567", "PL", contactsKnown = false)))
        assertEquals(Verdict(block, RuleReason.Hidden), Screening.decide(rules, IncomingCaller(null, contactsKnown = false)))
    }

    @Test
    fun `the strongest action wins`() {
        val rules = BlockingRules(unknown = silence, numbers = listOf(NumberRule.Prefix("+4822", block)))
        assertEquals(Verdict(block, RuleReason.Prefix("+4822")), Screening.decide(rules, caller("+48221234567")))
        val reverse = BlockingRules(unknown = block, numbers = listOf(NumberRule.Prefix("+4822", silence)))
        assertEquals(Verdict(block, RuleReason.Unknown), Screening.decide(reverse, caller("+48221234567")))
    }

    @Test
    fun `between equals the most exact rule is the reason`() {
        val rules = BlockingRules(
            unknown = silence,
            numbers = listOf(NumberRule.Country("PL", silence), NumberRule.Prefix("+48", silence), NumberRule.Prefix("+4822800", silence)),
        )
        assertEquals(Verdict(silence, RuleReason.Prefix("+4822800")), Screening.decide(rules, caller("+48228001234")))
        assertEquals(Verdict(silence, RuleReason.Prefix("+48")), Screening.decide(rules, caller("+48612345678")))
        val countryOnly = BlockingRules(unknown = silence, numbers = listOf(NumberRule.Country("PL", silence)))
        assertEquals(Verdict(silence, RuleReason.Country("PL")), Screening.decide(countryOnly, caller("+48612345678")))
    }

    @Test
    fun `a national number is matched in E164`() {
        val rules = BlockingRules(numbers = listOf(NumberRule.Prefix("+4822800", block)))
        assertEquals(block, Screening.decide(rules, caller("22 800 12 34")).action)
        assertEquals(RuleAction.ALLOW, Screening.decide(rules, caller("22 801 12 34")).action)
    }

    @Test
    fun `countries sharing a calling code are told apart`() {
        val rules = BlockingRules(numbers = listOf(NumberRule.Country("CA", block)))
        // Toronto (416) is Canada, New York (212) the United States
        assertEquals(block, Screening.decide(rules, caller("+14163646000")).action)
        assertEquals(RuleAction.ALLOW, Screening.decide(rules, caller("+12126390000")).action)
        assertEquals("GB", PhoneNumbers.countryOf("+442079460958", "PL"))
    }

    @Test
    fun `prefixes typed with a plus or 00`() {
        assertEquals("+4822800", RulePrefixes.parse("+48 22 800", "PL"))
        assertEquals("+4822800", RulePrefixes.parse("0048 22 800", "PL"))
        assertEquals("+44", RulePrefixes.parse("+44", "PL"))
        assertEquals("+4420", RulePrefixes.parse("011 44 20", "US"))
    }

    @Test
    fun `a prefix without a plus is national in the phone's region`() {
        assertEquals("+4822800", RulePrefixes.parse("22 800", "PL"))
        // The trunk prefix goes: Berlin's 030
        assertEquals("+4930", RulePrefixes.parse("030", "DE"))
        assertEquals("+1800", RulePrefixes.parse("1 800", "US"))
        assertEquals("+1800", RulePrefixes.parse("800", "US"))
    }

    @Test
    fun `a trunk zero after the calling code goes`() {
        assertEquals("+4420", RulePrefixes.parse("+44 (0)20", "PL"))
        assertEquals("+4930", RulePrefixes.parse("+49 030", "PL"))
        assertNull(RulePrefixes.parse("+44 0", "PL"))
        // Another trunk digit may start a real number after the code: Saint Petersburg
        assertEquals("+7812", RulePrefixes.parse("+7 812", "PL"))
        // Typed at home every trunk prefix goes
        assertEquals("+7495", RulePrefixes.parse("8 495", "RU"))
    }

    @Test
    fun `what isn't a prefix`() {
        assertNull(RulePrefixes.parse("", "PL"))
        assertNull(RulePrefixes.parse("+", "PL"))
        assertNull(RulePrefixes.parse("abc", "PL"))
        assertNull(RulePrefixes.parse("*22", "PL"))
        assertNull(RulePrefixes.parse("+48+22", "PL"))
        // No country has the calling code 0
        assertNull(RulePrefixes.parse("+0", "PL"))
        // A zero before the calling code: no +48
        assertNull(RulePrefixes.parse("+048 22", "PL"))
        assertNull(RulePrefixes.parse("+0012", "PL"))
        // Only Germany's trunk prefix
        assertNull(RulePrefixes.parse("0", "DE"))
    }

    @Test
    fun `prefixes shown grouped`() {
        assertEquals("+48 22 800", RulePrefixes.format("+4822800"))
        assertEquals("+44", RulePrefixes.format("+44"))
    }

    @Test
    fun `adding the same prefix or country replaces its action`() {
        val rules = BlockingRules(numbers = listOf(NumberRule.Prefix("+48", silence), NumberRule.Country("GB", silence)))
        val changed = rules.with(NumberRule.Country("GB", block))
        assertEquals(listOf(NumberRule.Prefix("+48", silence), NumberRule.Country("GB", block)), changed.numbers)
        assertEquals(1, changed.without(NumberRule.Prefix("+48", block)).numbers.size)
        // Undo puts it back where it stood
        assertEquals(NumberRule.Prefix("+44", block), rules.with(NumberRule.Prefix("+44", block), at = 1).numbers[1])
        assertTrue(rules.active)
    }

    @Test
    fun `stored rules read back, damaged lines left out`() {
        val numbers = listOf(NumberRule.Prefix("+4822800", block), NumberRule.Country("GB", silence))
        assertEquals(numbers, BlockingRules.decode(BlockingRules.encode(numbers)))
        assertEquals(emptyList<NumberRule>(), BlockingRules.decode(null))
        assertEquals(emptyList<NumberRule>(), BlockingRules.decode(""))
        assertEquals(numbers, BlockingRules.decode(BlockingRules.encode(numbers) + "\nX +1 BLOCK\nP 48 BLOCK\nC GB ALLOW\nC GBR BLOCK"))
        assertEquals(RuleAction.ALLOW, BlockingRules.action("NOPE"))
        assertEquals(block, BlockingRules.action("BLOCK"))
    }
}
