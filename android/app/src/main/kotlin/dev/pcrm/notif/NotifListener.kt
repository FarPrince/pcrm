package dev.pcrm.notif

import android.app.Notification
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.pcrm.data.CallNote
import dev.pcrm.data.Channel
import dev.pcrm.data.Direction
import dev.pcrm.data.callNote
import dev.pcrm.data.isGroupCall
import dev.pcrm.data.Repo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Turns incoming WhatsApp and Instagram message notifications into "who, when, channel", and their call
 * notifications into calls (a group call asks who was on it): ringing then a call under way is a call you answered, a call under way that did not
 * ring first is one you made, "Missed voice call" is missed. A call lasts as long as its under-way notification
 * shows. A message's own text is never read; a call notification's short status line ("Ongoing voice call") is.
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
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val x = n.extras

        val messaging = x.getString(Notification.EXTRA_TEMPLATE)?.endsWith("MessagingStyle") == true
        if (onCall(sbn, channel, messaging)) return
        if (sbn.isOngoing) return
        // Only chats. Instagram's posts, stories, likes, comments and lives, and WhatsApp's status and channel
        // updates, are not conversations: chats are drawn as conversations, and Instagram's come on its "direct" channels.
        val isMessage = when (channel) {
            Channel.INSTAGRAM -> messaging || n.channelId?.contains("direct", ignoreCase = true) == true
            else -> messaging || n.category == Notification.CATEGORY_MESSAGE
        }
        if (!isMessage) {
            // Once per kind of notification, so a run of likes does not fill the log.
            if (skipped.add("${sbn.packageName}/${n.channelId}/${n.category}")) dev.pcrm.data.FeatureLog.log(
                this, dev.pcrm.data.FeatureLog.Feature.SKIPPED, "${channel.label} · channel ${n.channelId} · category ${n.category}",
            )
            return
        }

        // Message detection turned off in Settings: calls above still count, chats don't.
        if (!dev.pcrm.data.Settings.get(this).detectMessages.value) return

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
        scope.launch {
            val ctx = this@NotifListener
            val unknown = runCatching { repo.onIncoming(channel, name, isGroup, at) }.getOrNull()
            dev.pcrm.data.FeatureLog.log(
                ctx, if (channel == Channel.INSTAGRAM) dev.pcrm.data.FeatureLog.Feature.IG_MESSAGE else dev.pcrm.data.FeatureLog.Feature.WA_MESSAGE,
                "$name" + (if (isGroup) " (group)" else "") + (if (unknown != null) " · not matched yet" else "") + " · channel ${n.channelId}",
            )
            unknown?.let { runCatching { Reminders.matchAsk(ctx, it, called = false) } }
            runCatching { Reminders.autoCheck(ctx) }
        }
    }

    /** Kinds of notification already noted in the feature log as skipped. */
    private val skipped = HashSet<String>()

    private val calls get() = getSharedPreferences("pcrm_calls", MODE_PRIVATE)

    /** Handles a call notification; false if this is not one. */
    private fun onCall(sbn: StatusBarNotification, app: Channel, messaging: Boolean): Boolean {
        val n = sbn.notification
        val x = n.extras
        val template = x.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        val isCall = n.category == Notification.CATEGORY_CALL || template.endsWith("CallStyle") ||
            n.channelId?.contains("call", ignoreCase = true) == true
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = if (messaging && !isCall) "" else x.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val note = callNote(
            isCall, messaging, title, text, x.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false),
            n.actions?.map { it.title?.toString().orEmpty() }.orEmpty(),
        ) ?: return false
        val caller = x.getParcelable(Notification.EXTRA_CALL_PERSON, android.app.Person::class.java)?.name?.toString()?.trim()
        val name = caller?.takeIf { it.isNotEmpty() } ?: title
        if (name.isEmpty() || name.equals("WhatsApp", true) || name.equals("Instagram", true)) return true
        val now = System.currentTimeMillis()
        val p = calls
        // Forget calls whose end was never seen (the listener was stopped mid-call).
        p.all.filter { (k, v) -> k.startsWith("live:") && (v as? String)?.split('|')?.getOrNull(1)?.toLongOrNull()?.let { now - it > 6 * 60 * 60_000L } == true }
            .forEach { (k, _) -> p.edit().remove(k).apply() }
        when (note) {
            CallNote.RINGING -> p.edit().putLong("ring:${app.name}:$name", now).apply()
            CallNote.CALLING -> {}
            CallNote.CONNECTED -> if (!p.contains("live:${sbn.key}")) {
                val rang = now - p.getLong("ring:${app.name}:$name", 0) < 2 * 60_000L
                // The timer's base is when the call connected, if the app sets it.
                val start = n.`when`.takeIf { it in (now - 6 * 60 * 60_000L)..now } ?: now
                val dir = if (isGroupCall(title, text)) "GROUP" else if (rang) "IN" else "OUT"
                p.edit().putString("live:${sbn.key}", "${app.name}|$start|$dir|$name").apply()
            }
            // A missed group call: nobody to log.
            CallNote.MISSED -> if (!isGroupCall(title, text)) {
                val at = n.`when`.takeIf { it in 1..now } ?: sbn.postTime
                val repo = Repo.get(this)
                scope.launch {
                    val ctx = this@NotifListener
                    val unknown = runCatching { repo.onAppCall(app, name, Direction.MISSED, at, null) }.getOrNull()
                    dev.pcrm.data.FeatureLog.log(ctx, dev.pcrm.data.FeatureLog.Feature.APP_CALL_MISSED, "$name · ${app.label}")
                    unknown?.let { runCatching { Reminders.matchAsk(ctx, it, called = true) } }
                    runCatching { Reminders.autoCheck(ctx) }
                }
            }
        }
        return true
    }

    /** A call's under-way notification going away is the call ending. */
    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val p = calls
        val live = p.getString("live:${sbn.key}", null) ?: return
        p.edit().remove("live:${sbn.key}").apply()
        val parts = live.split('|', limit = 4)
        if (parts.size < 4) return
        val app = Channel.entries.firstOrNull { it.name == parts[0] } ?: return
        val start = parts[1].toLongOrNull() ?: return
        val seconds = ((System.currentTimeMillis() - start) / 1000).coerceAtLeast(0)
        if (parts[2] == "GROUP") {
            // Only the group's name is known: ask who was on it, in the "Did it happen?" notification.
            val end = System.currentTimeMillis()
            dev.pcrm.data.EventAsks.put(this, dev.pcrm.data.EventAsks.Entry(
                "g:${app.name}:$start", "${parts[3]} · ${app.label} group call", start, end, dev.pcrm.data.PlanKind.CALL,
                emptyList(), group = parts[3], durationSec = seconds,
            ))
            dev.pcrm.data.FeatureLog.log(this, dev.pcrm.data.FeatureLog.Feature.GROUP_CALL, "${parts[3]} · ${app.label} · ${seconds}s")
            scope.launch { runCatching { Reminders.planCheck(this@NotifListener) } }
            return
        }
        val direction = if (parts[2] == "IN") Direction.IN else Direction.OUT
        val repo = Repo.get(this)
        scope.launch {
            val ctx = this@NotifListener
            val unknown = runCatching { repo.onAppCall(app, parts[3], direction, start, seconds) }.getOrNull()
            dev.pcrm.data.FeatureLog.log(
                ctx, if (direction == Direction.IN) dev.pcrm.data.FeatureLog.Feature.APP_CALL_IN else dev.pcrm.data.FeatureLog.Feature.APP_CALL_OUT,
                "${parts[3]} · ${app.label} · ${seconds}s",
            )
            unknown?.let { runCatching { Reminders.matchAsk(ctx, it, called = true) } }
            runCatching { Reminders.autoCheck(ctx) }
        }
    }
}
