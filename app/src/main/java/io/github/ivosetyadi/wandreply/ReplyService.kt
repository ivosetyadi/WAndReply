package io.github.ivosetyadi.wandreply

import android.app.Notification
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
     * Notifikasi yang sudah ditangani. Kuncinya memuat isi pesan, jadi pesan
     * BARU di chat yang sama tetap diproses, sementara notifikasi yang sama
     * di-posting ulang oleh WhatsApp tidak memicu balasan kedua.
     *
     * Benojir menahan kuncinya hanya 750 ms — terlalu pendek untuk menahan
     * posting ulang. Di sini ditahan [DEDUP_WINDOW_MS].
     */
    private val handled = LinkedHashMap<String, Long>()

    /** ruleId + chat -> kapan terakhir dibalas, untuk cooldown. */
    private val lastReply = HashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!Settings.isEnabled(this)) return

        val incoming = Extract.from(sbn) ?: return
        if (incoming.text.isNullOrBlank()) return

        val ruleSet = RuleStore.load(this)
        if (ruleSet.rules.none { it.app.equals(sbn.packageName, ignoreCase = true) }) return

        val fingerprint = sbn.key + "|" + incoming.text.hashCode()
        val now = System.currentTimeMillis()
        prune(now)
        if (handled.containsKey(fingerprint)) return

        val describe = buildString {
            append("[${incoming.packageName}] chat=${incoming.chat} sender=${incoming.sender}")
            append(" grup=${incoming.isGroup} teks=${incoming.text.take(60)}")
            // Dicetak supaya bisa dibuktikan di perangkat apakah WhatsApp memberi
            // nomor asli lewat Person.uri, dan apakah shortcutId stabil per chat.
            incoming.senderUri?.let { append(" uri=$it") }
            incoming.shortcutId?.let { append(" shortcut=$it") }
        }

        val rule = ruleSet.firstMatch(incoming)
        if (rule == null) {
            // Jalur diam. Ini bukan kegagalan — ini perilaku normal.
            LogStore.add("lewat   $describe")
            return
        }
        if (rule.action == Action.IGNORE) {
            LogStore.add("abaikan '${rule.id}'  $describe")
            return
        }

        val cooldownKey = rule.id + "|" + (incoming.chat ?: "")
        val since = now - (lastReply[cooldownKey] ?: 0L)
        if (rule.cooldownSeconds > 0 && since < rule.cooldownSeconds * 1000L) {
            LogStore.add("cooldown '${rule.id}' (${since / 1000}s < ${rule.cooldownSeconds}s)  $describe")
            return
        }

        handled[fingerprint] = now
        lastReply[cooldownKey] = now

        val delayMs = delayFor(rule)
        if (delayMs == 0L) {
            send(sbn, rule, describe)
        } else {
            LogStore.add("cocok '${rule.id}', tunda ${delayMs / 1000}s  $describe")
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
            LogStore.add("GAGAL '${rule.id}': notifikasi tidak punya tombol balas  $describe")
            return
        }
        val inputs = action.remoteInputs ?: return
        val bundle = Bundle()
        for (input in inputs) bundle.putCharSequence(input.resultKey, rule.reply)

        val intent = Intent().addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        RemoteInput.addResultsToIntent(inputs, intent, bundle)

        val sent = runCatching { action.actionIntent.send(this, 0, intent) }
        if (sent.isSuccess) {
            LogStore.add("BALAS '${rule.id}' -> \"${rule.reply}\"  $describe")
        } else {
            // Penyebab paling lazim: notifikasinya sudah hilang karena chat
            // dibuka di HP, sehingga PendingIntent-nya tidak berlaku lagi.
            LogStore.add("GAGAL '${rule.id}': ${sent.exceptionOrNull()?.javaClass?.simpleName}  $describe")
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
        LogStore.add("— layanan tersambung —")
    }

    override fun onListenerDisconnected() {
        LogStore.add("— layanan terputus —")
    }

    companion object {
        private const val TAG = "WAndReply"
        private const val DEDUP_WINDOW_MS = 5 * 60 * 1000L
        private const val DEDUP_MAX = 500
    }
}

/** Sakelar induk, terpisah dari aturan supaya bisa dimatikan cepat. */
object Settings {
    private const val PREFS = "wandreply"
    private const val KEY = "enabled"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply()
    }
}
