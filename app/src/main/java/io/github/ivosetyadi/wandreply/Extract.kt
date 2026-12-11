package io.github.ivosetyadi.wandreply

import android.app.Notification
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import java.util.Calendar

/**
 * Turns one notification into an [Incoming].
 *
 * The primary path is MessagingStyle, which WhatsApp and most modern messengers
 * already use. It hands over the group name, the sender and the message body as
 * separate fields, so there is no need to split a fragile "Sender: message"
 * string, and group status comes from an official flag rather than guessing at
 * the presence of a colon.
 *
 * Accessed through [NotificationCompat] rather than the platform class: the
 * static `extractMessagingStyleFromNotification` only exists in the AndroidX
 * version, which also smooths over differences between Android releases.
 *
 * When MessagingStyle is absent it falls back to EXTRA_TITLE/EXTRA_TEXT — and on
 * that fallback path the sender's name inside a group is simply not available.
 */
object Extract {

    fun from(sbn: StatusBarNotification): Incoming? {
        val notification = sbn.notification ?: return null
        val extras = notification.extras ?: return null

        // WhatsApp posts a roll-up alongside the per-chat notifications, e.g.
        // title "WhatsApp", text "3 messages from 2 chats". It names no chat and
        // carries no reply action, so it is noise for every purpose here.
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null

        val calendar = Calendar.getInstance()
        val minuteOfDay = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
        // Calendar.SUNDAY = 1; ISO counts Monday = 1 … Sunday = 7.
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
                // MessagingStyle marks the user's own messages by leaving the
                // person unset; the sender then falls back to style.user ("You").
                fromSelf = last != null && person == null,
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

    /** The notification's direct-reply action, if it has one. */
    fun replyAction(sbn: StatusBarNotification): Notification.Action? =
        sbn.notification?.actions?.firstOrNull { action ->
            action.remoteInputs?.isNotEmpty() == true
        }
}
