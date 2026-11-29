package sh.hnet.dialer.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.dialer.model.BlockingRules
import sh.hnet.dialer.model.ListSettings
import sh.hnet.dialer.model.NumberRule
import sh.hnet.dialer.model.RuleAction

class BackupTest {
    private val rules = BlockingRules(
        hidden = RuleAction.BLOCK,
        unknown = RuleAction.SILENCE,
        numbers = listOf(NumberRule.Prefix("+4822800", RuleAction.BLOCK), NumberRule.Country("DE", RuleAction.SILENCE)),
    )
    private val list = ListSettings(sortByLast = false, lastFirst = true, avatarColors = false)

    private fun file(blocked: List<String>? = listOf("+48221234567", "601 234 567")) = BackupFile(
        appVersion = "0.2.0",
        appVersionCode = 2,
        createdAt = "2026-11-29T12:00:00Z",
        settings = Backup.settingsOf(list),
        rules = Backup.rulesOf(rules),
        blocked = blocked,
    )

    @Test
    fun `a backup reads back as it was written`() {
        val check = Backup.check(Backup.encode(file()))
        val backup = (check as BackupCheck.Valid).backup
        assertEquals(file(), backup)
        assertEquals(list, Backup.listSettings(backup.settings))
        assertEquals(rules, Backup.blockingRules(backup.rules))
        assertEquals(listOf("+48221234567", "601 234 567"), Backup.blockedNumbers(backup.blocked!!))
    }

    @Test
    fun `the list that couldn't be read stays absent`() {
        val backup = (Backup.check(Backup.encode(file(blocked = null))) as BackupCheck.Valid).backup
        assertEquals(null, backup.blocked)
    }

    @Test
    fun `what a backup leaves out is the default`() {
        val backup = (Backup.check("""{"format":"sh.hnet.dialer.backup","formatVersion":1,"appVersion":"0.1.0","appVersionCode":1,"createdAt":"x"}""") as BackupCheck.Valid).backup
        assertEquals(ListSettings(), Backup.listSettings(backup.settings))
        assertEquals(BlockingRules(), Backup.blockingRules(backup.rules))
    }

    @Test
    fun `rules that can't be read are left out`() {
        val read = Backup.blockingRules(
            BackupRules(
                hidden = "nonsense",
                prefixes = listOf(BackupRule("+48", "block"), BackupRule("48", "block"), BackupRule("+048", "block"), BackupRule("+48", "silence"), BackupRule("+49", "allow")),
                countries = listOf(BackupRule("PL", "silence"), BackupRule("pl", "block"), BackupRule("POL", "block")),
            ),
        )
        assertEquals(RuleAction.ALLOW, read.hidden)
        assertEquals(listOf(NumberRule.Prefix("+48", RuleAction.BLOCK), NumberRule.Country("PL", RuleAction.SILENCE)), read.numbers)
    }

    @Test
    fun `every entry the system's list holds is restored, in order`() {
        val tab = Char(9).toString()
        assertEquals(
            listOf("+48 22 123 45 67", "1-800-FLOWERS", "spam@example.com", "*31#"),
            Backup.blockedNumbers(listOf(" +48 22 123 45 67 ", "+48 22 123 45 67", "1-800-FLOWERS", "", "spam@example.com", "*31#", "1".repeat(65), "12${tab}3")),
        )
    }

    @Test
    fun `files that aren't ours or are newer`() {
        assertTrue(Backup.check("not json") is BackupCheck.NotOurs)
        assertTrue(Backup.check("""{"format":"sh.hnet.contacts.backup","formatVersion":1}""") is BackupCheck.NotOurs)
        assertTrue(Backup.check("""{"format":"sh.hnet.dialer.backup","formatVersion":{}}""") is BackupCheck.NotOurs)
        assertTrue(Backup.check("""{"format":"sh.hnet.dialer.backup","formatVersion":1,"appVersion":3}""") is BackupCheck.NotOurs)
        assertEquals(BackupCheck.Newer(2), Backup.check("""{"format":"sh.hnet.dialer.backup","formatVersion":2}"""))
        assertTrue(Backup.check("""{"format":"sh.hnet.dialer.backup","formatVersion":0}""") is BackupCheck.NotOurs)
    }

    @Test
    fun `an error's details don't quote the file`() {
        // The details are shown and can be copied: a blocked number from the file stays out of them
        val broken = Backup.check("""{"format":"sh.hnet.dialer.backup","formatVersion":1,"blocked":["+48601999888",""")
        assertTrue(broken is BackupCheck.NotOurs)
        assertFalse((broken as BackupCheck.NotOurs).details.contains("601999888"))
        val malformed = Backup.check("""{"format":"sh.hnet.dialer.backup","formatVersion":1,"appVersion":"1","appVersionCode":1,"createdAt":"x","blocked":"+48601999888"}""")
        assertTrue(malformed is BackupCheck.NotOurs)
        assertFalse((malformed as BackupCheck.NotOurs).details.contains("601999888"))
        val literal = Backup.check("""{"format":"sh.hnet.dialer.backup","formatVersion":1,"appVersion":"1","appVersionCode":"+48601999888","createdAt":"x"}""")
        assertTrue(literal is BackupCheck.NotOurs)
        assertFalse((literal as BackupCheck.NotOurs).details.contains("601999888"))
    }

    @Test
    fun `a byte order mark from an editor is no obstacle`() {
        assertTrue(Backup.check(BOM + Backup.encode(file())) is BackupCheck.Valid)
    }

    private companion object {
        val BOM = Char(0xFEFF).toString()
    }
}
