package io.github.ivosetyadi.wandreply

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun incoming(
    app: String = "com.whatsapp",
    chat: String? = "Morning Group",
    sender: String? = "Budi",
    text: String? = "semangat pagi everyone",
    isGroup: Boolean = true,
    fromSelf: Boolean = false,
    senderUri: String? = null,
    shortcutId: String? = null,
    minuteOfDay: Int = 9 * 60,
    dayOfWeek: Int = 1,
) = Incoming(
    app, chat, sender, text, isGroup, fromSelf, senderUri, shortcutId, null,
    minuteOfDay, dayOfWeek
)

private val morningGreeting = Rule(
    id = "morning-greeting",
    chat = Matcher(MatchMode.EQUALS, "Morning Group"),
    sender = Matcher(MatchMode.EQUALS, "Budi"),
    text = Matcher(MatchMode.CONTAINS, "semangat pagi"),
    onlyGroups = true,
    reply = "Selamat pagi",
)

class MatcherTest {
    @Test fun `contains ignores case by default`() {
        assertTrue(Matcher(MatchMode.CONTAINS, "semangat pagi").matches("SEMANGAT PAGI team"))
    }

    @Test fun `contains can be made case sensitive`() {
        assertFalse(Matcher(MatchMode.CONTAINS, "Pagi", ignoreCase = false).matches("pagi"))
    }

    @Test fun `equals does not match a substring`() {
        assertFalse(Matcher(MatchMode.EQUALS, "Budi").matches("Budi Santoso"))
    }

    @Test fun `starts and ends`() {
        assertTrue(Matcher(MatchMode.STARTS, "sela").matches("selamat"))
        assertTrue(Matcher(MatchMode.ENDS, "mat").matches("selamat"))
    }

    @Test fun `regex works`() {
        assertTrue(Matcher(MatchMode.REGEX, "^\\+62\\d+$").matches("+6281234567890"))
    }

    @Test fun `a broken regex never matches and never throws`() {
        assertFalse(Matcher(MatchMode.REGEX, "[").matches("anything"))
    }

    @Test fun `null input never matches`() {
        assertFalse(Matcher(MatchMode.CONTAINS, "a").matches(null))
    }
}

class RuleMatchTest {
    @Test fun `every condition satisfied`() {
        assertTrue(morningGreeting.matches(incoming()))
    }

    @Test fun `a different sender does not trigger it`() {
        assertFalse(morningGreeting.matches(incoming(sender = "Siti")))
    }

    @Test fun `a different group does not trigger it`() {
        assertFalse(morningGreeting.matches(incoming(chat = "Another Group")))
    }

    @Test fun `without the keyword it does not trigger`() {
        assertFalse(morningGreeting.matches(incoming(text = "hello all")))
    }

    @Test fun `a one to one chat is rejected when onlyGroups is true`() {
        assertFalse(morningGreeting.matches(incoming(isGroup = false)))
    }

    @Test fun `another app does not trigger it`() {
        assertFalse(morningGreeting.matches(incoming(app = "org.telegram.messenger")))
    }

    @Test fun `our own outgoing message never matches`() {
        // WhatsApp notifies on outgoing messages too. Without this guard a rule
        // loose enough to match its own reply would answer itself forever.
        val anything = Rule(id = "loop-bait", text = Matcher(MatchMode.CONTAINS, "a"), reply = "a")
        assertTrue(anything.matches(incoming(text = "a message")))
        assertFalse(anything.matches(incoming(text = "a message", fromSelf = true)))
    }

    @Test fun `a disabled rule never matches`() {
        assertFalse(morningGreeting.copy(enabled = false).matches(incoming()))
    }

    @Test fun `matching on the number carried in senderUri`() {
        val rule = Rule(
            id = "by-number",
            senderUri = Matcher(MatchMode.CONTAINS, "6281234567890"),
            reply = "ok",
        )
        assertTrue(rule.matches(incoming(senderUri = "tel:+6281234567890")))
        assertFalse(rule.matches(incoming(senderUri = "tel:+628000000000")))
        // When the messenger supplies no uri, a number-based rule must stay silent.
        assertFalse(rule.matches(incoming(senderUri = null)))
    }
}

class ShortcutTest {
    // Values observed on a real device: a group chat reports the group's JID and a
    // 1:1 chat reports the contact's LID. Both survive a rename, unlike a name.
    private val groupJid = "6281234567890-1600000000@g.us"

    @Test fun `matching a group by its jid`() {
        val rule = Rule(
            id = "by-jid",
            shortcut = Matcher(MatchMode.EQUALS, groupJid),
            text = Matcher(MatchMode.CONTAINS, "semangat pagi"),
            reply = "Selamat pagi",
        )
        assertTrue(rule.matches(incoming(shortcutId = groupJid)))
        // Same text, different group: must stay silent.
        assertFalse(rule.matches(incoming(shortcutId = "6289999999999-1600000001@g.us")))
        // The jid is unknown for this notification, so a jid rule cannot fire.
        assertFalse(rule.matches(incoming(shortcutId = null)))
    }

    @Test fun `a jid rule is immune to the group being renamed`() {
        val rule = Rule(id = "by-jid", shortcut = Matcher(MatchMode.EQUALS, groupJid), reply = "ok")
        assertTrue(rule.matches(incoming(chat = "Old Name", shortcutId = groupJid)))
        assertTrue(rule.matches(incoming(chat = "Brand New Name", shortcutId = groupJid)))
    }

    @Test fun `a shortcut on its own counts as a condition`() {
        val rule = Rule(id = "by-jid", shortcut = Matcher(MatchMode.EQUALS, groupJid), reply = "ok")
        assertEquals(emptyList<String>(), rule.validate())
    }
}

class ScheduleTest {
    private val rule = morningGreeting.copy(schedule = Schedule(from = "06:00", to = "10:00"))

    @Test fun `inside the window`() {
        assertTrue(rule.matches(incoming(minuteOfDay = 7 * 60)))
    }

    @Test fun `outside the window`() {
        assertFalse(rule.matches(incoming(minuteOfDay = 14 * 60)))
    }

    @Test fun `a window crossing midnight`() {
        val overnight = Schedule(from = "22:00", to = "06:00")
        assertTrue(overnight.covers(23 * 60, 1))
        assertTrue(overnight.covers(2 * 60, 1))
        assertFalse(overnight.covers(12 * 60, 1))
    }

    @Test fun `weekday restriction`() {
        val weekdays = Schedule(days = listOf(1, 2, 3, 4, 5))
        assertTrue(weekdays.covers(600, 3))
        assertFalse(weekdays.covers(600, 7))
    }
}

class RuleSetTest {
    @Test fun `no matching rule means silence`() {
        assertNull(RuleSet(listOf(morningGreeting)).firstMatch(incoming(text = "hello")))
    }

    @Test fun `the first matching rule wins`() {
        val earlier = morningGreeting.copy(id = "earlier", reply = "A")
        val later = morningGreeting.copy(id = "later", reply = "B")
        assertEquals("earlier", RuleSet(listOf(earlier, later)).firstMatch(incoming())?.id)
    }

    @Test fun `an ignore rule above shuts off the rules below it`() {
        val exclusion = Rule(
            id = "exclusion",
            chat = Matcher(MatchMode.EQUALS, "Morning Group"),
            action = Action.IGNORE,
        )
        val result = RuleSet(listOf(exclusion, morningGreeting)).firstMatch(incoming())
        assertEquals(Action.IGNORE, result?.action)
    }

    @Test fun `a rule with no condition is rejected by validation`() {
        val problems = Rule(id = "dangerous", reply = "hello").validate()
        assertTrue(problems.any { it.contains("EVERY message") })
    }

    @Test fun `an ignore rule may omit the reply text`() {
        val problems = Rule(
            id = "quiet",
            chat = Matcher(MatchMode.EQUALS, "X"),
            action = Action.IGNORE,
        ).validate()
        assertTrue(problems.isEmpty())
    }

    @Test fun `duplicate ids are detected`() {
        val problems = RuleSet(listOf(morningGreeting, morningGreeting)).validate()
        assertTrue(problems.any { it.contains("duplicate ids") })
    }

    @Test fun `an inverted delay range is detected`() {
        val problems = morningGreeting.copy(delayMinSeconds = 100, delayMaxSeconds = 10).validate()
        assertTrue(problems.any { it.contains("delayMaxSeconds") })
    }

    @Test fun `the bundled example validates and survives a json round trip`() {
        val example = RuleSet.example()
        assertEquals(emptyList<String>(), example.validate())
        val raw = RuleSet.json.encodeToString(RuleSet.serializer(), example)
        assertEquals(example, RuleSet.parse(raw).getOrThrow())
    }

    @Test fun `malformed json yields a failure rather than a throw`() {
        assertTrue(RuleSet.parse("{not json}").isFailure)
    }
}
