package io.github.ivosetyadi.wandreply

import android.app.Notification
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import java.util.Calendar

/**
 * Membaca satu notifikasi menjadi [Incoming].
 *
 * Jalur utamanya adalah MessagingStyle, yang sudah dipakai WhatsApp dan hampir
 * semua messenger modern. Dari situ nama grup, nama pengirim, dan isi pesan
 * datang sebagai kolom terpisah — jadi tidak perlu memotong string
 * "Pengirim: pesan" yang rapuh, dan status grup dibaca dari flag resmi,
 * bukan ditebak dari ada-tidaknya titik dua.
 *
 * Dipakai lewat [NotificationCompat], bukan kelas platform: metode statis
 * `extractMessagingStyleFromNotification` hanya ada di versi AndroidX, dan
 * versi itu pula yang menangani perbedaan antar versi Android.
 *
 * Kalau MessagingStyle tidak ada, barulah jatuh ke EXTRA_TITLE/EXTRA_TEXT —
 * dan pada jalur cadangan itu nama pengirim di grup memang tidak tersedia.
 */
object Extract {

    fun from(sbn: StatusBarNotification): Incoming? {
        val notification = sbn.notification ?: return null
        val extras = notification.extras ?: return null

        val calendar = Calendar.getInstance()
        val minuteOfDay = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
        // Calendar.SUNDAY = 1; ISO memakai Senin = 1 … Minggu = 7.
        val dayOfWeek = ((calendar.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1

        val onOreo = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        val shortcutId = if (onOreo) notification.shortcutId else null
        val channelId = if (onOreo) notification.channelId else null

        val style = runCatching {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        }.getOrNull()

        if (style != null) {
            val last = style.messages.lastOrNull()
            val conversationTitle = style.conversationTitle?.toString()
            val person = last?.person
            return Incoming(
                packageName = sbn.packageName,
                chat = conversationTitle
                    ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
                sender = person?.name?.toString() ?: style.user.name?.toString(),
                text = last?.text?.toString(),
                isGroup = style.isGroupConversation || conversationTitle != null,
                senderUri = person?.uri ?: person?.key,
                shortcutId = shortcutId,
                channelId = channelId,
                minuteOfDay = minuteOfDay,
                dayOfWeek = dayOfWeek,
            )
        }

        val isGroupFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        } else false
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: return null
        return Incoming(
            packageName = sbn.packageName,
            chat = title,
            sender = if (isGroupFlag) null else title,
            text = text,
            isGroup = isGroupFlag,
            shortcutId = shortcutId,
            channelId = channelId,
            minuteOfDay = minuteOfDay,
            dayOfWeek = dayOfWeek,
        )
    }

    /** Action balas-cepat pada notifikasi, kalau ada. */
    fun replyAction(sbn: StatusBarNotification): Notification.Action? =
        sbn.notification?.actions?.firstOrNull { action ->
            action.remoteInputs?.isNotEmpty() == true
        }
}
