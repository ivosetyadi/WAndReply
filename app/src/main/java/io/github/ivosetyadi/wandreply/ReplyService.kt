package io.github.ivosetyadi.wandreply

import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import kotlin.random.Random

class ReplyService : NotificationListenerService() {

    private val handler = Handler(Looper.getMainLooper())

    /**
     * Notifications already dealt with. The key includes the message body, so a
     * genuinely new message in the same chat is still processed while the same
     * notification being re-posted does not trigger a second reply.
     *
     * Comparable apps hold this key for under a second, which is far too short to
     * absorb a re-post. Here it is held for [DEDUP_WINDOW_MS].
     */
    private val handled = LinkedHashMap<String, Long>()

    /** ruleId + chat -> when it last replied, for cooldown. */
    private val lastReply = HashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val incoming = Extract.from(sbn) ?: return
        if (incoming.text.isNullOrBlank()) return

        // Without a reply action there is nothing this app could ever do with the
        // notification, and messengers post plenty of those: WhatsApp's own
        // "Checking for new messages" service notice arrives as an ordinary one.
        if (Extract.replyAction(sbn) == null) return

        // The body is part of the key, so a new message in the same chat is still
        // processed while a re-post of the same one is not seen twice.
        val fingerprint = sbn.key + "|" + incoming.text.hashCode()
        val now = System.currentTimeMillis()
        prune(now)
        if (handled.containsKey(fingerprint)) return
        handled[fingerprint] = now

        val describe = buildString {
            append("[${incoming.packageName}] chat=${incoming.chat} sender=${incoming.sender}")
            append(" group=${incoming.isGroup} text=${incoming.text.take(80)}")
            // The id is what rules should match on: a group JID or a contact LID,
            // both of which survive a rename. Printed so it can be read off and
            // pasted into a rule.
            incoming.shortcutId?.let { append(" shortcut=$it") }
            incoming.senderUri?.let { append(" uri=$it") }
        }

        if (incoming.fromSelf) {
            // Logged rather than dropped silently: seeing our own message come back
            // is the clearest confirmation that a reply actually went out.
            LogStore.add("self    $describe")
            return
        }

        // Observation is deliberately independent of the master switch, so a phone
        // can watch for days before any rule is armed. Switch off means never
        // reply; it does not mean look away.
        if (!Settings.isEnabled(this)) {
            LogStore.add("off     $describe")
            return
        }

        val rule = RuleStore.load(this).firstMatch(incoming)
        if (rule == null) {
            // The silent path. Not a failure; the normal outcome.
            LogStore.add("skip    $describe")
            return
        }
        if (rule.action == Action.IGNORE) {
            LogStore.add("ignore '${rule.id}'  $describe")
            return
        }

        val cooldownKey = rule.id + "|" + (incoming.shortcutId ?: incoming.chat ?: "")
        val since = now - (lastReply[cooldownKey] ?: 0L)
        if (rule.cooldownSeconds > 0 && since < rule.cooldownSeconds * 1000L) {
            LogStore.add("cooldown '${rule.id}' (${since / 1000}s < ${rule.cooldownSeconds}s)  $describe")
            return
        }
        lastReply[cooldownKey] = now

        val delayMs = delayFor(rule)
        if (delayMs == 0L) {
            send(sbn, rule, describe)
        } else {
            LogStore.add("match '${rule.id}', waiting ${delayMs / 1000}s  $describe")
            handler.postDelayed({ send(sbn, rule, describe) }, delayMs)
        }
    }

    private fun delayFor(rule: Rule): Long {
        val min = rule.delayMinSeconds.coerceAtLeast(0)
        val max = rule.delayMaxSeconds.coerceAtLeast(min)
        if (max == 0) return 0L
        return (if (max == min) min else Random.nextInt(min, max + 1)) * 1000L
    }

    private fun send(sbn: StatusBarNotification, rule: Rule, describe: String) {
        val action = Extract.replyAction(sbn)
        if (action == null) {
            LogStore.add("FAILED '${rule.id}': notification has no reply action  $describe")
            return
        }
        val inputs = action.remoteInputs ?: return
        val bundle = Bundle()
        for (input in inputs) bundle.putCharSequence(input.resultKey, rule.reply)

        val intent = Intent().addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        RemoteInput.addResultsToIntent(inputs, intent, bundle)

        val sent = runCatching { action.actionIntent.send(this, 0, intent) }
        if (sent.isSuccess) {
            LogStore.add("REPLY '${rule.id}' -> \"${rule.reply}\"  $describe")
        } else {
            // Most likely cause: the notification is gone because the chat was
            // opened on the phone, so its PendingIntent is no longer valid.
            LogStore.add("FAILED '${rule.id}': ${sent.exceptionOrNull()?.javaClass?.simpleName}  $describe")
            Log.w(TAG, "reply failed", sent.exceptionOrNull())
        }
    }

    private fun prune(now: Long) {
        val iterator = handled.entries.iterator()
        while (iterator.hasNext()) {
            if (now - iterator.next().value > DEDUP_WINDOW_MS) iterator.remove() else break
        }
        while (handled.size > DEDUP_MAX) {
            val oldest = handled.keys.firstOrNull() ?: break
            handled.remove(oldest)
        }
    }

    override fun onListenerConnected() {
        // The capture file lives in the app's private storage, so the store needs a
        // context before the first line is written.
        LogStore.attach(this)
        LogStore.add("— listener connected —")
    }

    override fun onListenerDisconnected() {
        LogStore.add("— listener disconnected —")
    }

    companion object {
        private const val TAG = "WAndReply"
        private const val DEDUP_WINDOW_MS = 5 * 60 * 1000L
        private const val DEDUP_MAX = 500
    }
}

/** Master switches, kept apart from the rules so they can be flipped quickly. */
object Settings {
    private const val PREFS = "wandreply"
    private const val ENABLED = "enabled"
    private const val CAPTURING = "capturing"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Whether replies may be sent at all. Observation happens either way. */
    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(ENABLED, false)

    fun setEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(ENABLED, value).apply()
    }

    /** Whether the log is also written to a file. Off by default: it holds message text. */
    fun isCapturing(context: Context): Boolean = prefs(context).getBoolean(CAPTURING, false)

    fun setCapturing(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(CAPTURING, value).apply()
    }
}
