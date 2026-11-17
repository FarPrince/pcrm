package dev.pcrm.notif

import android.app.Notification
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.pcrm.data.Channel
import dev.pcrm.data.Repo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Turns incoming WhatsApp and Instagram message notifications into "who, when, channel".
 * The notification text is never read.
 *
 * PROVISIONAL: which fields carry the sender, and how Instagram marks direct messages, are
 * educated guesses until the device spike (spike/) has been run on the phone.
 */
class NotifListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val channel = when (sbn.packageName) {
            "com.whatsapp", "com.whatsapp.w4b" -> Channel.WHATSAPP
            "com.instagram.android" -> Channel.INSTAGRAM
            else -> return
        }
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || sbn.isOngoing) return
        val x = n.extras

        val messaging = x.getString(Notification.EXTRA_TEMPLATE)?.endsWith("MessagingStyle") == true
        val isMessage = messaging || n.category == Notification.CATEGORY_MESSAGE ||
            (channel == Channel.INSTAGRAM && n.channelId?.contains("direct", ignoreCase = true) == true)
        if (!isMessage) return

        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val conversation = x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim()
        val isGroup = x.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false) || !conversation.isNullOrEmpty()
        val name = if (isGroup && !conversation.isNullOrEmpty()) conversation else title
        if (name.isEmpty()) return

        // Prefer the newest message's own timestamp, so a re-posted notification is not counted twice.
        val at = x.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
            ?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }
            ?.maxOfOrNull { it.timestamp }
            ?.takeIf { it > 0 }
            ?: sbn.postTime

        val repo = Repo.get(this)
        scope.launch { runCatching { repo.onIncoming(channel, name, isGroup, at) } }
    }
}
