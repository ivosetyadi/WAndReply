package io.github.ivosetyadi.wandreply

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How a piece of text is compared. Case is ignored unless [Matcher.ignoreCase] is false. */
@Serializable
enum class MatchMode {
    @SerialName("contains") CONTAINS,
    @SerialName("equals") EQUALS,
    @SerialName("starts") STARTS,
    @SerialName("ends") ENDS,
    @SerialName("regex") REGEX,
}

@Serializable
data class Matcher(
    val mode: MatchMode = MatchMode.CONTAINS,
    val value: String,
    val ignoreCase: Boolean = true,
) {
    /** Compiled once. A malformed pattern must never bring the service down. */
    private val compiled: Regex? by lazy {
        if (mode != MatchMode.REGEX) null
        else runCatching {
            Regex(value, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
        }.getOrNull()
    }

    fun matches(input: String?): Boolean {
        if (input == null) return false
        return when (mode) {
            MatchMode.CONTAINS -> input.contains(value, ignoreCase)
            MatchMode.EQUALS -> input.equals(value, ignoreCase)
            MatchMode.STARTS -> input.startsWith(value, ignoreCase)
            MatchMode.ENDS -> input.endsWith(value, ignoreCase)
            // A pattern that failed to compile never matches. Staying silent beats
            // replying into the wrong chat.
            MatchMode.REGEX -> compiled?.containsMatchIn(input) ?: false
        }
    }
}

/** What could be read out of a single notification. */
data class Incoming(
    val packageName: String,
    /** Chat name as shown in the messenger's list: a group name, or a contact name/number. */
    val chat: String?,
    /** Sender name within a group. In a 1:1 chat this is usually the same as [chat]. */
    val sender: String?,
    val text: String?,
    val isGroup: Boolean,
    /**
     * True when the last message in the notification was written by the phone's
     * own user — including a reply this app has just sent.
     *
     * WhatsApp posts a notification for outgoing messages too, so without this
     * flag a slightly loose rule would match its own reply and answer itself,
     * over and over. Observed on a realme C75 (Android 16): after replying,
     * a notification arrives with chat="You" and the reply as its text.
     */
    val fromSelf: Boolean = false,
    /**
     * The sender's contact URI, when the messenger fills one in. It may look like
     * `tel:+62...`, which is the only route to a real phone number rather than a
     * display name. Whether WhatsApp populates it is unconfirmed, so it is printed
     * to the in-app log where it can be checked on a real device.
     */
    val senderUri: String? = null,
    /**
     * Conversation shortcut id, and on WhatsApp the strongest identifier available.
     * Measured on a realme C75 (Android 16, WhatsApp Dec 2026):
     *  - group chats give the group's JID, e.g. `6281234567890-1600000000@g.us`
     *  - 1:1 chats give the contact's LID, e.g. `100000000000000@lid`
     * Both are stable when the group or contact is renamed, which display names
     * are not. Prefer matching on this over [chat] whenever the id is known.
     */
    val shortcutId: String? = null,
    val channelId: String? = null,
    /** Minutes since midnight on the device, for scheduled rules. */
    val minuteOfDay: Int = 0,
    /** 1 = Monday … 7 = Sunday (ISO). */
    val dayOfWeek: Int = 1,
)

/** What happens when a rule matches. */
@Serializable
enum class Action {
    /** Send [Rule.reply]. */
    @SerialName("reply") REPLY,

    /**
     * Send nothing and stop looking. Place one above other rules to carve out an
     * exception for a chat or a sender; far easier to read than building
     * "everything except" patterns into each rule.
     */
    @SerialName("ignore") IGNORE,
}

/** The window during which a rule applies. */
@Serializable
data class Schedule(
    /** "HH:mm", inclusive. Crossing midnight is allowed, e.g. 22:00–06:00. */
    val from: String = "00:00",
    val to: String = "23:59",
    /** 1 = Monday … 7 = Sunday. Empty means every day. */
    val days: List<Int> = emptyList(),
) {
    private fun parse(value: String): Int? {
        val parts = value.split(":")
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    fun covers(minuteOfDay: Int, dayOfWeek: Int): Boolean {
        if (days.isNotEmpty() && dayOfWeek !in days) return false
        val start = parse(from) ?: return false
        val end = parse(to) ?: return false
        return if (start <= end) minuteOfDay in start..end
        else minuteOfDay >= start || minuteOfDay <= end
    }

    fun problems(): List<String> = buildList {
        if (parse(from) == null) add("invalid 'from' time: $from")
        if (parse(to) == null) add("invalid 'to' time: $to")
        if (days.any { it !in 1..7 }) add("days must be between 1 and 7")
    }
}

/**
 * One rule. Every matching field is optional, and null means "do not care". A rule
 * with no matching field at all is rejected by [validate]: it would reply to
 * everything, which is exactly the flaw that makes comparable apps unusable.
 */
@Serializable
data class Rule(
    val id: String,
    val enabled: Boolean = true,
    val app: String = "com.whatsapp",
    val chat: Matcher? = null,
    /** Matched against [Incoming.shortcutId]: a group JID or a contact LID. Survives renames. */
    val shortcut: Matcher? = null,
    val sender: Matcher? = null,
    /** Matched against [Incoming.senderUri]: the only route to a real number, when available. */
    val senderUri: Matcher? = null,
    val text: Matcher? = null,
    /** null = groups and 1:1, true = groups only, false = 1:1 only. */
    val onlyGroups: Boolean? = null,
    val schedule: Schedule? = null,
    val action: Action = Action.REPLY,
    val reply: String = "",
    val delayMinSeconds: Int = 0,
    val delayMaxSeconds: Int = 0,
    /** How long before this rule may reply to the same chat again. */
    val cooldownSeconds: Int = 0,
) {
    fun matches(incoming: Incoming): Boolean {
        if (!enabled) return false
        // Never act on our own outgoing messages. This is not configurable: it is
        // the one condition that turns the app into a loop against itself.
        if (incoming.fromSelf) return false
        if (!app.equals(incoming.packageName, ignoreCase = true)) return false
        if (onlyGroups != null && onlyGroups != incoming.isGroup) return false
        if (chat != null && !chat.matches(incoming.chat)) return false
        if (shortcut != null && !shortcut.matches(incoming.shortcutId)) return false
        if (sender != null && !sender.matches(incoming.sender)) return false
        if (senderUri != null && !senderUri.matches(incoming.senderUri)) return false
        if (text != null && !text.matches(incoming.text)) return false
        if (schedule != null && !schedule.covers(incoming.minuteOfDay, incoming.dayOfWeek)) return false
        return true
    }

    /** Problems found; an empty list means the rule is safe to use. */
    fun validate(): List<String> {
        val problems = mutableListOf<String>()
        if (id.isBlank()) problems += "id is empty"
        if (action == Action.REPLY && reply.isBlank()) {
            problems += "rule '$id' has action=reply but an empty reply"
        }
        if (app.isBlank()) problems += "app is empty"
        if (action == Action.REPLY &&
            chat == null && shortcut == null && sender == null && senderUri == null &&
            text == null && onlyGroups == null
        ) {
            problems += "rule '$id' has no condition at all — it would reply to EVERY message"
        }
        problems += schedule?.problems().orEmpty()
        if (delayMinSeconds < 0 || delayMaxSeconds < 0) problems += "delays cannot be negative"
        if (delayMaxSeconds < delayMinSeconds) problems += "delayMaxSeconds is below delayMinSeconds"
        if (cooldownSeconds < 0) problems += "cooldown cannot be negative"
        for ((label, matcher) in listOf(
            "chat" to chat, "shortcut" to shortcut, "sender" to sender,
            "senderUri" to senderUri, "text" to text
        )) {
            if (matcher != null && matcher.mode == MatchMode.REGEX &&
                runCatching { Regex(matcher.value) }.isFailure
            ) problems += "invalid regex pattern on '$label'"
        }
        return problems
    }
}

/**
 * A set of rules. The first match wins; when nothing matches the result is null,
 * and **null means stay silent**. There is no fallback reply.
 */
@Serializable
data class RuleSet(val rules: List<Rule> = emptyList()) {
    fun firstMatch(incoming: Incoming): Rule? = rules.firstOrNull { it.matches(incoming) }

    fun validate(): List<String> {
        val problems = rules.flatMap { it.validate() }.toMutableList()
        val duplicates = rules.groupBy { it.id }.filterValues { it.size > 1 }.keys
        if (duplicates.isNotEmpty()) problems += "duplicate ids: ${duplicates.joinToString()}"
        return problems
    }

    companion object {
        val json = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun parse(raw: String): Result<RuleSet> = runCatching { json.decodeFromString<RuleSet>(raw) }

        fun example() = RuleSet(
            listOf(
                Rule(
                    id = "never-this-group",
                    app = "com.whatsapp",
                    chat = Matcher(MatchMode.CONTAINS, "Group To Keep Quiet"),
                    action = Action.IGNORE,
                ),
                Rule(
                    id = "morning-greeting",
                    app = "com.whatsapp",
                    // A group JID is exact and survives the group being renamed.
                    shortcut = Matcher(MatchMode.EQUALS, "6281234567890-1600000000@g.us"),
                    sender = Matcher(MatchMode.EQUALS, "Exact Sender Name"),
                    text = Matcher(MatchMode.CONTAINS, "semangat pagi"),
                    onlyGroups = true,
                    reply = "Selamat pagi 🙏🏻",
                    delayMinSeconds = 60,
                    delayMaxSeconds = 900,
                    cooldownSeconds = 3600,
                )
            )
        )
    }
}
