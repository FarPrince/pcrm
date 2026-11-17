package dev.pcrm.spike

import android.app.Notification
import android.app.Person
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject

/**
 * Records the structure of WhatsApp and Instagram notifications so we can see which
 * fields identify the sender. Names, ids and timestamps are kept; message text is not.
 */
class NotifLogger : NotificationListenerService() {

    override fun onListenerConnected() {
        SpikeLog.init(this)
        SpikeLog.add(JSONObject().put("event", "listener_connected"), "Listener connected")
        runCatching { activeNotifications?.forEach { record(it, "active") } }
    }

    override fun onListenerDisconnected() {
        SpikeLog.init(this)
        SpikeLog.add(JSONObject().put("event", "listener_disconnected"), "Listener disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        SpikeLog.init(this)
        runCatching { record(sbn, "posted") }.onFailure {
            SpikeLog.add(
                JSONObject().put("event", "error").put("pkg", sbn.packageName).put("error", it.toString()),
                "ERROR reading ${short(sbn.packageName)}: $it"
            )
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap?, reason: Int) {
        if (sbn.packageName !in TARGETS) return
        SpikeLog.init(this)
        val o = JSONObject()
            .put("event", "removed")
            .put("pkg", sbn.packageName)
            .put("key", sbn.key)
            .put("reason", reason)
            .put("reasonName", reasonName(reason))
            .p("title", sbn.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        SpikeLog.add(o, "${short(sbn.packageName)} removed (${reasonName(reason)}) · ${o.opt("title")}")
    }

    private fun record(sbn: StatusBarNotification, event: String) {
        if (sbn.packageName !in TARGETS) return
        val n = sbn.notification
        val x = n.extras
        val o = JSONObject()
        o.put("event", event)
        o.put("pkg", sbn.packageName)
        o.put("id", sbn.id)
        o.p("tag", sbn.tag)
        o.put("key", sbn.key)
        o.p("groupKey", sbn.groupKey)
        o.put("postTime", sbn.postTime)
        o.put("when", n.`when`)
        o.p("channelId", n.channelId)
        o.p("category", n.category)
        o.p("shortcutId", n.shortcutId)
        o.p("locusId", n.locusId?.id)
        o.p("group", n.group)
        o.p("sortKey", n.sortKey)
        o.put("flags", n.flags)
        o.put("isGroupSummary", n.flags and Notification.FLAG_GROUP_SUMMARY != 0)
        o.put("isOngoing", sbn.isOngoing)
        o.p("template", x.getString(Notification.EXTRA_TEMPLATE))

        // Name-like fields, kept as text.
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val conv = x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        o.p("title", title)
        o.p("titleBig", x.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString())
        o.p("conversationTitle", conv)
        o.p("subText", x.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString())
        o.p("summaryText", x.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString())
        o.p("selfDisplayName", x.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME)?.toString())
        if (x.containsKey(Notification.EXTRA_IS_GROUP_CONVERSATION)) {
            o.put("isGroupConversation", x.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION))
        }

        // Message text: shape only.
        o.p("text", shape(x.getCharSequence(Notification.EXTRA_TEXT), title))
        o.p("bigText", shape(x.getCharSequence(Notification.EXTRA_BIG_TEXT), title))
        x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.let { lines ->
            o.put("textLines", JSONArray().apply { lines.forEach { put(shape(it, title)) } })
        }

        // Every extras key with its type, so nothing is missed.
        val keys = JSONObject()
        for (k in x.keySet().sorted()) {
            @Suppress("DEPRECATION")
            val v = x.get(k)
            keys.put(
                k, when (v) {
                    null -> "null"
                    is CharSequence -> "${v.javaClass.simpleName}(len=${v.length})"
                    is Array<*> -> "${v.javaClass.simpleName}(size=${v.size})"
                    is Boolean, is Int, is Long -> "${v.javaClass.simpleName}($v)"
                    else -> v.javaClass.name
                }
            )
        }
        o.put("extrasKeys", keys)

        // MessagingStyle messages.
        var msgCount = 0
        x.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)?.let { arr ->
            val msgs = Notification.MessagingStyle.Message.getMessagesFromBundleArray(arr)
            msgCount = msgs.size
            o.put("messages", JSONArray().apply {
                msgs.forEach { m ->
                    put(
                        JSONObject()
                            .put("time", m.timestamp)
                            .put("textLen", m.text?.length ?: -1)
                            .p("dataMimeType", m.dataMimeType)
                            .p("sender", person(m.senderPerson))
                    )
                }
            })
            // Raw bundle keys of the first message, in case WhatsApp adds its own.
            (arr.firstOrNull() as? Bundle)?.let { b -> o.put("messageBundleKeys", JSONArray(b.keySet().sorted())) }
        }
        o.p("messagingUser", person(x.getParcelable(Notification.EXTRA_MESSAGING_PERSON, Person::class.java)))
        x.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST, Person::class.java)?.let { people ->
            o.put("people", JSONArray().apply { people.forEach { put(person(it)) } })
        }

        // Actions: tells us whether a reply or mark-as-read action is offered.
        n.actions?.let { actions ->
            o.put("actions", JSONArray().apply {
                actions.forEach { a ->
                    put(
                        JSONObject()
                            .p("title", a.title?.toString())
                            .put("semanticAction", a.semanticAction)
                            .put("remoteInputs", a.remoteInputs?.size ?: 0)
                    )
                }
            })
        }

        // What Android itself thinks about this notification.
        val r = Ranking()
        if (runCatching { currentRanking.getRanking(sbn.key, r) }.getOrDefault(false)) {
            val rk = JSONObject()
            rk.put("isConversation", r.isConversation)
            rk.p("channelName", r.channel?.name?.toString())
            rk.p("channelConversationId", r.channel?.conversationId)
            rk.p("channelParentId", r.channel?.parentChannelId)
            r.conversationShortcutInfo?.let { si ->
                rk.put(
                    "shortcut", JSONObject()
                        .p("id", si.id)
                        .p("shortLabel", si.shortLabel?.toString())
                        .p("longLabel", si.longLabel?.toString())
                        .p("categories", si.categories?.joinToString(","))
                        .p("locusId", si.locusId?.id)
                )
            }
            o.put("ranking", rk)
        }

        val summary = buildString {
            append(short(sbn.packageName)).append(' ').append(event)
            append(" · title=").append(title)
            if (conv != null) append(" · conv=").append(conv)
            append(" · msgs=").append(msgCount)
            if (n.shortcutId != null) append(" · shortcut=").append(n.shortcutId)
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) append(" · SUMMARY")
        }
        SpikeLog.add(o, summary)
    }

    private fun person(p: Person?): JSONObject? = p?.let {
        JSONObject()
            .p("name", it.name?.toString())
            .p("key", it.key)
            .p("uri", it.uri)
            .put("isBot", it.isBot)
            .put("isImportant", it.isImportant)
    }

    /**
     * Describes a text field without storing it: its length, whether it starts with the
     * title, and a short "Name: " style prefix if there is one (Instagram tends to put the
     * sender there).
     */
    private fun shape(cs: CharSequence?, title: String?): JSONObject? {
        if (cs == null) return null
        val s = cs.toString()
        val o = JSONObject().put("len", s.length)
        if (!title.isNullOrEmpty()) o.put("startsWithTitle", s.startsWith(title))
        val i = s.indexOf(": ")
        if (i in 1..30) o.put("prefixBeforeColon", s.substring(0, i))
        return o
    }

    private fun short(pkg: String) = when (pkg) {
        "com.whatsapp" -> "WA"
        "com.whatsapp.w4b" -> "WA-Biz"
        "com.instagram.android" -> "IG"
        else -> pkg
    }

    private fun reasonName(reason: Int) = when (reason) {
        REASON_CLICK -> "tapped"
        REASON_CANCEL -> "swiped away"
        REASON_CANCEL_ALL -> "clear all"
        REASON_APP_CANCEL -> "app cancelled"
        REASON_APP_CANCEL_ALL -> "app cancelled all"
        REASON_GROUP_SUMMARY_CANCELED -> "group summary cancelled"
        REASON_TIMEOUT -> "timeout"
        else -> "reason $reason"
    }

    companion object {
        val TARGETS = setOf("com.whatsapp", "com.whatsapp.w4b", "com.instagram.android")
    }
}
