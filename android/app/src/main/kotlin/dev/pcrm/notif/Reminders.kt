package dev.pcrm.notif

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import dev.pcrm.LogActivity
import dev.pcrm.MainActivity
import dev.pcrm.R
import dev.pcrm.data.PendingKind
import dev.pcrm.data.Person
import dev.pcrm.data.Repo
import dev.pcrm.data.dateLine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.LocalTime

/**
 * The app's own notifications. All are quiet (no sound), each kind can be turned off in Settings,
 * and none is sent unless you allowed notifications. They show a name and your own "next time" line,
 * never message text.
 */
object Reminders {
    /** Settings keys, with whether each kind is on until you change it. */
    const val AFTER_CALL = "n_after_call"
    const val INCOMING = "n_incoming"
    // What goes in the one morning notification, each switched on and off by itself.
    /** Birthdays and dates today. */
    const val DATES = "n_dates"
    /** Who to call or text back, and plans to confirm. */
    const val DIGEST = "n_digest"
    /** The people in a tier who are most overdue. */
    const val OVERDUE = "n_overdue"
    /** The morning notification's channel; the three parts used to have a channel each. */
    private const val MORNING = "n_morning"
    const val PLANS = "n_plans"
    const val AUTO = "n_auto"
    const val MATCH = "n_match"
    val defaults = mapOf(AFTER_CALL to true, INCOMING to true, DATES to true, DIGEST to false, OVERDUE to true, PLANS to true, AUTO to true, MATCH to true)
    private const val MATCH_ASKED = "n_match_asked"
    /** The newest automatically logged entry you have confirmed (or that came before this check existed). */
    private const val AUTO_SEEN = "n_auto_seen"
    private const val PLANS_ASKED = "n_plans_asked"
    private const val PLAN_ABOUT = "dev.pcrm.about"

    private const val DAY_DONE = "n_day"
    private const val MORNING_HOUR = 8
    private const val MORNING_TAG = "morning"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("pcrm", Context.MODE_PRIVATE)

    fun isOn(ctx: Context, key: String): Boolean = prefs(ctx).getBoolean(key, defaults.getValue(key))

    fun set(ctx: Context, key: String, on: Boolean) = prefs(ctx).edit().putBoolean(key, on).apply()

    fun allowed(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Every channel the app posts to, created on each use (cheap once they exist). */
    internal fun manager(ctx: Context): NotificationManager {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        fun channel(id: String, name: String, importance: Int) = NotificationChannel(id, name, importance).apply {
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannels(
            listOf(
                channel(AFTER_CALL, "After a call", NotificationManager.IMPORTANCE_LOW),
                // High only so it can show over the call screen; it makes no sound.
                channel(INCOMING, "What to bring up, when they call", NotificationManager.IMPORTANCE_HIGH),
                channel(MORNING, "Morning summary", NotificationManager.IMPORTANCE_DEFAULT),
                channel(PLANS, "Did it happen?", NotificationManager.IMPORTANCE_DEFAULT),
                channel(AUTO, "Logged automatically", NotificationManager.IMPORTANCE_LOW),
                channel(MATCH, "Who is this?", NotificationManager.IMPORTANCE_DEFAULT),
                // The one channel with the phone's sound: you asked to be reminded at that moment.
                NotificationChannel(Nudges.CHANNEL, "Reminders you set", NotificationManager.IMPORTANCE_HIGH),
            )
        )
        // The old channels had the same ids as the switches that now pick what the one morning notification shows.
        listOf(DATES, DIGEST, OVERDUE).forEach { if (nm.getNotificationChannel(it) != null) nm.deleteNotificationChannel(it) }
        return nm
    }

    internal fun activity(ctx: Context, intent: Intent): PendingIntent =
        PendingIntent.getActivity(ctx, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    internal fun builder(ctx: Context, channel: String, title: String, text: String): Notification.Builder =
        Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_w_bell)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            // On a locked phone that hides sensitive notifications, only "PCRM" shows.
            .setVisibility(Notification.VISIBILITY_PRIVATE)

    private fun openPerson(ctx: Context, personId: Long): Intent =
        MainActivity.openIntent(ctx, personId = personId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** After a call with someone in a tier: one tap to write a note or what to bring up next time. */
    fun afterCall(ctx: Context, person: Person) {
        if (!allowed(ctx) || !isOn(ctx, AFTER_CALL)) return
        val text = if (person.nextTime.isBlank()) "Tap to add a note or something for next time."
        else "Next time was: ${person.nextTime}. Tap to update it or add a note."
        val n = builder(ctx, AFTER_CALL, "You spoke with ${person.name}", text)
            .setContentIntent(activity(ctx, LogActivity.noteIntent(ctx, person.id)))
            .setTimeoutAfter(6 * 60 * 60_000L)
            .build()
        manager(ctx).notify("call:${person.id}", 1, n)
    }

    /** While they are calling, or when you call them from the app: what you wanted to bring up. */
    fun nextTime(ctx: Context, person: Person) {
        if (!allowed(ctx) || !isOn(ctx, INCOMING) || person.nextTime.isBlank()) return
        val n = builder(ctx, INCOMING, "${person.name} · next time", person.nextTime)
            .setContentIntent(activity(ctx, openPerson(ctx, person.id)))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setTimeoutAfter(3 * 60_000L)
            .build()
        manager(ctx).notify("next", 1, n)
    }

    fun clearNextTime(ctx: Context) = manager(ctx).cancel("next", 1)

    /**
     * A WhatsApp or Instagram message or call from someone not matched to a contact yet: "Who is hana.k?", once per
     * sender. Contacts whose name looks like theirs are buttons; Choose opens the person picker; Ignore stops asking.
     */
    suspend fun matchAsk(ctx: Context, account: dev.pcrm.data.Account, called: Boolean) {
        if (!allowed(ctx) || !isOn(ctx, MATCH) || account.personId != null || account.isGroup || account.ignored) return
        val p = prefs(ctx)
        val asked = p.getStringSet(MATCH_ASKED, emptySet())!!
        if (account.id.toString() in asked) return
        p.edit().putStringSet(MATCH_ASKED, asked + account.id.toString()).apply()
        val people = Repo.get(ctx).dao.peopleNow()
        val guesses = dev.pcrm.data.nameMatches(account.displayName, people, max = 2)
        val what = if (called) "called you" else "messaged you"
        val text = "${account.channel.label} · $what" + if (guesses.isEmpty()) ". Tap to link them to a contact." else ". Is it one of these?"
        val choose = activity(ctx, LogActivity.matchIntent(ctx, account.id))
        val b = builder(ctx, MATCH, "Who is ${account.displayName}?", text)
            .setContentIntent(choose)
            .setTimeoutAfter(3 * 24 * 60 * 60_000L)
        guesses.forEach { g -> b.addAction(Notification.Action.Builder(null, g.name, MatchActions.link(ctx, account.id, g.id)).build()) }
        b.addAction(Notification.Action.Builder(null, if (guesses.isEmpty()) "Choose" else "Someone else", choose).build())
        if (guesses.size < 2) b.addAction(Notification.Action.Builder(null, "Ignore", MatchActions.ignore(ctx, account.id)).build())
        manager(ctx).notify("match:${account.id}", 1, b.build())
    }

    fun clearMatch(ctx: Context, accountId: Long) = ctx.getSystemService(NotificationManager::class.java).cancel("match:$accountId", 1)

    fun clearAfterCall(ctx: Context, personId: Long) = manager(ctx).cancel("call:$personId", 1)

    /**
     * Once a day, from eight in the morning: one notification with today's birthdays and dates, who to call or
     * text back and plans to confirm, and who is overdue, each part if it is switched on. Later in the day it is
     * kept current, never sent again.
     */
    suspend fun daily(ctx: Context) {
        if (!allowed(ctx) || (!isOn(ctx, DATES) && !isOn(ctx, DIGEST) && !isOn(ctx, OVERDUE))) return
        val today = LocalDate.now().toString()
        if (LocalTime.now().hour < MORNING_HOUR) return
        if (prefs(ctx).getString(DAY_DONE, null) == today) { refreshMorning(ctx); return }
        val nm = manager(ctx)
        // What the separate morning notifications of older versions left behind.
        nm.activeNotifications.filter { n -> n.tag?.let { it.startsWith("date:") || it.startsWith("overdue:") || it == "digest" } == true }
            .forEach { nm.cancel(it.tag, it.id) }
        postMorning(ctx, nm)
        prefs(ctx).edit().putString(DAY_DONE, today).apply()
    }

    /** Redraws the morning notification if it is still showing: people you have since contacted drop out of it. */
    suspend fun refreshMorning(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.activeNotifications.none { it.tag == MORNING_TAG }) return
        postMorning(ctx, manager(ctx))
    }

    /** Redrawing a notification still showing does not alert again ([Notification.Builder.setOnlyAlertOnce]). */
    private suspend fun postMorning(ctx: Context, nm: NotificationManager) {
        val repo = Repo.get(ctx)
        val now = System.currentTimeMillis()
        val m = dev.pcrm.data.morning(
            repo.pendingNow(now), repo.dao.tiersNow().associateBy { it.id }, now,
            dates = isOn(ctx, DATES), waiting = isOn(ctx, DIGEST), overdue = isOn(ctx, OVERDUE),
        )
        if (m == null) { nm.cancel(MORNING_TAG, 1); return }
        val home = MainActivity.openIntent(ctx, tab = MainActivity.TAB_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val b = builder(ctx, MORNING, m.title, m.lines.joinToString("\n"))
            .setStyle(Notification.InboxStyle().also { st -> m.lines.forEach { st.addLine(it) } })
            .setContentIntent(activity(ctx, home))
            .setOnlyAlertOnce(true)
        // One birthday today: call them from here, as the separate birthday notification allowed.
        m.dates.map { it.person }.distinctBy { it.id }.singleOrNull()?.let { p ->
            repo.dao.phonesNow().firstOrNull { it.personId == p.id }?.let { phone ->
                val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(phone.number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                b.addAction(Notification.Action.Builder(null, "Call ${p.name.substringBefore(' ')}", activity(ctx, dial)).build())
            }
        }
        if (m.overdue.isNotEmpty()) {
            b.addAction(Notification.Action.Builder(null, "Snooze overdue", ReminderActions.snooze(ctx, m.overdue.map { it.person.id })).build())
        }
        nm.notify(MORNING_TAG, 1, b.build())
    }

    /** So two callers at once cannot ask about the same event twice. */
    private val planLock = Mutex()

    /** One calendar event's open plans share a key, so the people at one dinner get one question. */
    fun planKey(plan: dev.pcrm.data.Plan): String = plan.eventId?.let { dev.pcrm.data.EventAsks.key(it, plan.at) } ?: "p${plan.uid}"

    /**
     * Once a plan or picked-up calendar event is over: "Did Dinner happen?" with who it was with, and any
     * name the event left unclear as a question ("Which Aditi: Gunnia or Purohit?", "Who's Abi?"). With
     * nothing to ask: Yes logs everyone, No logs no one. With one name to settle between two people, those
     * two are the buttons (each also says yes for everyone else). Who came? opens a sheet for the rest.
     * Each event is asked about once; the notification goes away when it is answered anywhere, or the event is
     * deleted or put off, and one still showing is redrawn when the event changes. Read the calendar first
     * ([Repo.followCalendar] does both).
     */
    suspend fun planCheck(ctx: Context, now: Long = System.currentTimeMillis()) = planLock.withLock { checkPlans(ctx, now) }

    private suspend fun checkPlans(ctx: Context, now: Long) {
        if (!allowed(ctx)) return
        val repo = Repo.get(ctx)
        val plans = repo.dao.plansNow().filter {
            it.state == dev.pcrm.data.PlanState.OPEN && it.endAt <= now && it.endAt > now - dev.pcrm.data.PLAN_ASK_DAYS * 24 * 60 * 60_000L
        }.groupBy { planKey(it) }
        val questions = dev.pcrm.data.EventAsks.all(ctx).filterValues { it.end <= now }
        val open = plans.keys + questions.keys
        val nm = ctx.getSystemService(NotificationManager::class.java)
        // Answered in the app or on the computer: take the question away.
        val shown = nm.activeNotifications.filter { it.tag?.startsWith("plan:") == true }.associateBy { it.tag!!.removePrefix("plan:") }
        (shown.keys - open).forEach { clearPlan(ctx, it) }
        val asked = prefs(ctx).getStringSet(PLANS_ASKED, emptySet())!!.filter { it in open }.toMutableSet()
        // Already asked: only look again to correct a question still showing (the event was renamed, say).
        val due = if (isOn(ctx, PLANS)) open.filter { it !in asked || it in shown } else emptyList()
        val people = if (due.isEmpty()) emptyMap() else repo.dao.peopleNow().associateBy { it.id }
        for (key in due) {
            val showing = shown[key]?.notification
            val group = plans[key].orEmpty()
            val q = questions[key]
            val title = group.minByOrNull { it.id }?.title ?: q!!.title
            val at = group.minByOrNull { it.id }?.at ?: q!!.at
            val names = group.mapNotNull { people[it.personId]?.name?.substringBefore(' ') }
            val ids = group.map { it.id }.toLongArray()
            val asks = q?.asks.orEmpty()
            val lines = asks.map { a ->
                val c = a.candidates.mapNotNull { people[it] }
                when (c.size) {
                    0 -> "Who's ${a.name}?"
                    1 -> "Was ${c[0].name} there?"
                    else -> "Which ${a.name}: " + c.joinToString(" or ") { it.name.substringAfter(' ', it.name) } + "?"
                }
            }
            val length = q?.durationSec?.let { d -> " · " + if (d < 60) "${d}s" else "${d / 60} min" }.orEmpty()
            val text = listOfNotNull(
                (if (names.isEmpty()) "" else "With " + names.joinToString(", ") + " · ") + dev.pcrm.ui.planWhen(at, now) + length,
                if (q?.group != null) "Who was on it?" else null,
            ).plus(lines).joinToString("\n")
            // Everything the notification says and its buttons act on. The same as is showing: leave it.
            val about = listOf(title, text, ids.toList(), asks.map { it.candidates }).toString()
            if (showing?.extras?.getString(PLAN_ABOUT) == about) continue
            val sheet = activity(ctx, LogActivity.planIntent(ctx, key, ids))
            val b = builder(ctx, PLANS, if (q?.group != null) title else "Did \u201c$title\u201d happen?", text)
                .setContentIntent(sheet)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true) // a changed question replaces the one showing without alerting again
                .addExtras(Bundle().apply { putString(PLAN_ABOUT, about) })
            val only = asks.singleOrNull()?.candidates?.mapNotNull { people[it] }
            when {
                asks.isEmpty() && q?.group == null -> {
                    b.addAction(Notification.Action.Builder(null, if (group.size == 1) "Yes" else "Yes, all", PlanActions.answer(ctx, key, ids, true)).build())
                    b.addAction(Notification.Action.Builder(null, "Who came?", sheet).build())
                    b.addAction(Notification.Action.Builder(null, "No", PlanActions.answer(ctx, key, ids, false)).build())
                }
                only != null && only.size in 1..2 -> {
                    // The question is the buttons: tap who it was.
                    only.forEach { p ->
                        val label = if (only.size == 1) "Yes, ${p.name.substringBefore(' ')} too" else p.name
                        b.addAction(Notification.Action.Builder(null, label, PlanActions.answer(ctx, key, ids, true, p.id)).build())
                    }
                    b.addAction(Notification.Action.Builder(null, "Someone else", sheet).build())
                }
                else -> {
                    b.addAction(Notification.Action.Builder(null, if (q?.group != null) "Who was on it?" else "Who came?", sheet).build())
                    b.addAction(Notification.Action.Builder(null, "No", PlanActions.answer(ctx, key, ids, false)).build())
                }
            }
            manager(ctx).notify("plan:$key", 1, b.build())
            asked += key
        }
        prefs(ctx).edit().putStringSet(PLANS_ASKED, asked).apply()
    }

    fun clearPlan(ctx: Context, key: String) = ctx.getSystemService(NotificationManager::class.java).cancel("plan:$key", 1)

    /** Entries logged by themselves since you last confirmed, oldest first. */
    suspend fun unconfirmed(ctx: Context): List<dev.pcrm.data.Interaction> {
        val dao = Repo.get(ctx).dao
        val p = prefs(ctx)
        // The first time: everything already there counts as seen, so the history is not asked about.
        if (!p.contains(AUTO_SEEN)) p.edit().putLong(AUTO_SEEN, dao.maxInteractionId()).apply()
        return dao.autoSince(p.getLong(AUTO_SEEN, 0))
    }

    fun confirmAuto(ctx: Context, upTo: Long) {
        val p = prefs(ctx)
        if (upTo > p.getLong(AUTO_SEEN, 0)) p.edit().putLong(AUTO_SEEN, upTo).apply()
        manager(ctx).cancel("auto", 1)
    }

    /**
     * After the app has logged something by itself (a call or SMS from the phone's log, a WhatsApp or Instagram
     * message from its notification, a calendar event picked up as a plan): one quiet notification listing what
     * was logged, with "Looks right" and Review, where wrong entries can be removed. It stays until confirmed and
     * grows as more is logged, without alerting again. Calendar events are confirmed by [planCheck] instead.
     */
    suspend fun autoCheck(ctx: Context) {
        if (!allowed(ctx) || !isOn(ctx, AUTO)) return
        val items = unconfirmed(ctx)
        val nm = manager(ctx)
        if (items.isEmpty()) { nm.cancel("auto", 1); return }
        val people = Repo.get(ctx).dao.peopleNow().associateBy { it.id }
        val now = System.currentTimeMillis()
        val lines = items.asReversed().map { autoLine(it, people[it.personId]?.name ?: "Someone", now) }
        val upTo = items.maxOf { it.id }
        val title = if (items.size == 1) "Logged 1 contact automatically" else "Logged ${items.size} contacts automatically"
        val n = builder(ctx, AUTO, title, lines.take(3).joinToString("\n"))
            .setStyle(Notification.InboxStyle().also { st -> lines.take(7).forEach { st.addLine(it) }; if (lines.size > 7) st.setSummaryText("+${lines.size - 7} more") })
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setContentIntent(activity(ctx, LogActivity.reviewIntent(ctx)))
            .addAction(Notification.Action.Builder(null, "Looks right", PlanActions.confirmAuto(ctx, upTo)).build())
            .addAction(Notification.Action.Builder(null, "Review", activity(ctx, LogActivity.reviewIntent(ctx))).build())
            .build()
        nm.notify("auto", 1, n)
    }

    /** "Hana · WhatsApp received · Today 18:02". */
    fun autoLine(i: dev.pcrm.data.Interaction, name: String, now: Long): String {
        val what = when (i.direction) {
            dev.pcrm.data.Direction.OUT -> if (i.channel == dev.pcrm.data.Channel.CALL) "you called" else "you wrote"
            dev.pcrm.data.Direction.IN -> if (i.channel == dev.pcrm.data.Channel.CALL) "they called" else "they wrote"
            else -> "missed call"
        }
        val app = if (i.channel == dev.pcrm.data.Channel.CALL && i.source == dev.pcrm.data.Source.NOTIFICATION) " (app)" else ""
        val length = i.durationSec?.let { d -> " · " + if (d < 60) "${d}s" else "${d / 60} min" }.orEmpty()
        return "$name · ${i.channel.label}$app $what$length · ${dev.pcrm.ui.planWhen(i.at, now)}"
    }
}
