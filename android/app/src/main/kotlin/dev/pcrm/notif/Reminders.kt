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
import dev.pcrm.LogActivity
import dev.pcrm.MainActivity
import dev.pcrm.R
import dev.pcrm.data.PendingKind
import dev.pcrm.data.Person
import dev.pcrm.data.Repo
import dev.pcrm.data.dateLine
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
    const val DATES = "n_dates"
    const val DIGEST = "n_digest"
    const val OVERDUE = "n_overdue"
    const val PLANS = "n_plans"
    const val AUTO = "n_auto"
    const val MATCH = "n_match"
    val defaults = mapOf(AFTER_CALL to true, INCOMING to true, DATES to true, DIGEST to false, OVERDUE to true, PLANS to true, AUTO to true, MATCH to true)
    private const val MATCH_ASKED = "n_match_asked"
    /** The newest automatically logged entry you have confirmed (or that came before this check existed). */
    private const val AUTO_SEEN = "n_auto_seen"
    private const val PLANS_ASKED = "n_plans_asked"
    private const val OVERDUE_GROUP = "dev.pcrm.overdue"

    private const val DAY_DONE = "n_day"
    private const val MORNING_HOUR = 8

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
                channel(DATES, "Birthdays and dates", NotificationManager.IMPORTANCE_DEFAULT),
                channel(DIGEST, "Morning summary", NotificationManager.IMPORTANCE_LOW),
                channel(OVERDUE, "Overdue people", NotificationManager.IMPORTANCE_LOW),
                channel(PLANS, "Did it happen?", NotificationManager.IMPORTANCE_DEFAULT),
                channel(AUTO, "Logged automatically", NotificationManager.IMPORTANCE_LOW),
                channel(MATCH, "Who is this?", NotificationManager.IMPORTANCE_DEFAULT),
                // The one channel with the phone's sound: you asked to be reminded at that moment.
                NotificationChannel(Nudges.CHANNEL, "Reminders you set", NotificationManager.IMPORTANCE_HIGH),
            )
        )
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
        Intent(ctx, MainActivity::class.java).setData(Uri.parse("pcrm://open/$personId/-1"))
            .putExtra(MainActivity.EXTRA_PERSON, personId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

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
        dev.pcrm.data.FeatureLog.log(ctx, dev.pcrm.data.FeatureLog.Feature.AFTER_CALL, person.name)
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
        dev.pcrm.data.FeatureLog.log(ctx, dev.pcrm.data.FeatureLog.Feature.RINGING, "${person.name} · ${person.nextTime}")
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
        dev.pcrm.data.FeatureLog.log(ctx, dev.pcrm.data.FeatureLog.Feature.MATCH_ASK, "${account.displayName} · ${account.channel.label}" +
            if (guesses.isEmpty()) "" else " · guesses: " + guesses.joinToString { it.name })
    }

    fun clearMatch(ctx: Context, accountId: Long) = ctx.getSystemService(NotificationManager::class.java).cancel("match:$accountId", 1)

    fun clearAfterCall(ctx: Context, personId: Long) = manager(ctx).cancel("call:$personId", 1)

    /**
     * Once a day, from eight in the morning: a notification for each birthday or date today of someone
     * in a tier, and, if turned on, one line with what is pending.
     */
    suspend fun daily(ctx: Context) {
        val dates = isOn(ctx, DATES)
        val digest = isOn(ctx, DIGEST)
        val overdue = isOn(ctx, OVERDUE)
        if (!allowed(ctx) || (!dates && !digest && !overdue)) return
        val today = LocalDate.now().toString()
        if (LocalTime.now().hour < MORNING_HOUR || prefs(ctx).getString(DAY_DONE, null) == today) return
        val repo = Repo.get(ctx)
        val pending = repo.pendingNow(System.currentTimeMillis())
        val nm = manager(ctx)

        if (dates) {
            val numbers = repo.dao.phonesNow().groupBy { it.personId }
            pending.filter { it.date?.days == 0 && it.person.tierId != null }.take(6).forEach { item ->
                val p = item.person
                val b = builder(ctx, DATES, p.name, dateLine(item.date!!).replaceFirstChar { it.uppercase() })
                    .setContentIntent(activity(ctx, LogActivity.intent(ctx, p.id)))
                numbers[p.id]?.firstOrNull()?.let { phone ->
                    val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(phone.number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    b.addAction(Notification.Action.Builder(null, "Call", activity(ctx, dial)).build())
                }
                b.addAction(Notification.Action.Builder(null, "Message", activity(ctx, LogActivity.intent(ctx, p.id))).build())
                nm.notify("date:${p.id}:${item.ref}", 1, b.build())
            }
        }
        if (digest && pending.isNotEmpty()) {
            fun n(vararg kinds: PendingKind) = pending.count { it.kind in kinds }
            val parts = listOfNotNull(
                n(PendingKind.PLAN).takeIf { it > 0 }?.let { if (it == 1) "1 plan to confirm" else "$it plans to confirm" },
                n(PendingKind.CALL_BACK).takeIf { it > 0 }?.let { "$it to call back" },
                n(PendingKind.TEXT_BACK).takeIf { it > 0 }?.let { "$it to text back" },
                n(PendingKind.BIRTHDAY, PendingKind.DATE).takeIf { it > 0 }?.let { if (it == 1) "1 birthday or date" else "$it birthdays and dates" },
                n(PendingKind.REACH_OUT).takeIf { it > 0 }?.let { "$it to reach out to" },
            )
            val open = Intent(ctx, MainActivity::class.java).setData(Uri.parse("pcrm://open/0/2"))
                .putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            nm.notify("digest", 1, builder(ctx, DIGEST, "Today", parts.joinToString(", ")).setContentIntent(activity(ctx, open)).build())
        }
        if (overdue) overdue(ctx, repo, pending, nm)
        prefs(ctx).edit().putString(DAY_DONE, today).apply()
        dev.pcrm.data.FeatureLog.log(ctx, dev.pcrm.data.FeatureLog.Feature.MORNING,
            "dates ${pending.count { it.date?.days == 0 && it.person.tierId != null }} · summary ${if (digest) "on" else "off"} · overdue ${if (overdue) "on" else "off"}")
    }

    /**
     * The people in a tier who are most overdue, one notification each, grouped under one summary so they
     * fold together. Each has Open, Done (the log sheet) and Snooze (till tomorrow morning).
     */
    private suspend fun overdue(ctx: Context, repo: Repo, pending: List<dev.pcrm.data.PendingItem>, nm: NotificationManager) {
        val now = System.currentTimeMillis()
        val tiers = repo.dao.tiersNow().associateBy { it.id }
        val late = pending.filter { it.kind == PendingKind.REACH_OUT && it.person.tierId != null }
            .map { it to dev.pcrm.data.daysLate(it.person, tiers[it.person.tierId], now) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(5)
        nm.activeNotifications.filter { it.tag?.startsWith("overdue:") == true }.forEach { nm.cancel(it.tag, it.id) }
        if (late.isEmpty()) return
        late.forEach { (item, days) ->
            val p = item.person
            val tier = tiers[p.tierId]
            val text = (if (days == 1) "1 day late" else "$days days late") + (tier?.let { " · ${it.name}" } ?: "") +
                if (p.nextTime.isBlank()) "" else " · ${p.nextTime}"
            val n = builder(ctx, OVERDUE, p.name, text)
                .setGroup(OVERDUE_GROUP)
                .setContentIntent(activity(ctx, openPerson(ctx, p.id)))
                .addAction(Notification.Action.Builder(null, "Open", activity(ctx, openPerson(ctx, p.id))).build())
                .addAction(Notification.Action.Builder(null, "Done", activity(ctx, LogActivity.intent(ctx, p.id))).build())
                .addAction(Notification.Action.Builder(null, "Snooze", ReminderActions.snooze(ctx, item)).build())
                .build()
            nm.notify("overdue:${p.id}", 1, n)
        }
        val names = late.map { it.first.person.name }
        val summary = builder(ctx, OVERDUE, if (late.size == 1) "1 overdue" else "${late.size} overdue", names.joinToString(", "))
            .setStyle(Notification.InboxStyle().also { st -> names.forEach { st.addLine(it) } })
            .setGroup(OVERDUE_GROUP)
            .setGroupSummary(true)
            .setContentIntent(activity(ctx, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)))
            .build()
        nm.notify("overdue:summary", 1, summary)
    }

    /** Takes one person's overdue notification away, and the summary with it once it is the last. */
    fun clearOverdue(ctx: Context, personId: Long) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.cancel("overdue:$personId", 1)
        if (nm.activeNotifications.none { it.tag?.startsWith("overdue:") == true && it.tag != "overdue:summary" }) nm.cancel("overdue:summary", 1)
    }

    /** One calendar event's open plans share a key, so the people at one dinner get one question. */
    fun planKey(plan: dev.pcrm.data.Plan): String = plan.eventId?.let { "e$it:${plan.at}" } ?: "p${plan.uid}"

    /**
     * Once a plan or picked-up calendar event is over: "Did Dinner happen?" with who it was with, and any
     * name the event left unclear as a question ("Which Aditi: Gunnia or Purohit?", "Who's Abi?"). With
     * nothing to ask: Yes logs everyone, No logs no one. With one name to settle between two people, those
     * two are the buttons (each also says yes for everyone else). Who came? opens a sheet for the rest.
     * Each event is asked about once; the notification goes away when it is answered anywhere.
     */
    suspend fun planCheck(ctx: Context, now: Long = System.currentTimeMillis()) {
        if (!allowed(ctx)) return
        val repo = Repo.get(ctx)
        val people = repo.dao.peopleNow().associateBy { it.id }
        val plans = repo.dao.plansNow().filter {
            it.state == dev.pcrm.data.PlanState.OPEN && it.endAt <= now && it.endAt > now - dev.pcrm.data.PLAN_ASK_DAYS * 24 * 60 * 60_000L
        }.groupBy { planKey(it) }
        val questions = dev.pcrm.data.EventAsks.all(ctx).filterValues { it.end <= now }
        val open = plans.keys + questions.keys
        val nm = manager(ctx)
        // Answered in the app or on the computer: take the question away.
        nm.activeNotifications.filter { it.tag?.startsWith("plan:") == true && it.tag!!.removePrefix("plan:") !in open }.forEach { nm.cancel(it.tag, it.id) }
        val asked = prefs(ctx).getStringSet(PLANS_ASKED, emptySet())!!.filter { it in open }.toMutableSet()
        if (isOn(ctx, PLANS)) for (key in open) {
            if (key in asked) continue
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
            val sheet = activity(ctx, LogActivity.planIntent(ctx, key, ids))
            val b = builder(ctx, PLANS, if (q?.group != null) title else "Did \u201c$title\u201d happen?", text)
                .setContentIntent(sheet)
                .setAutoCancel(false)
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
            nm.notify("plan:$key", 1, b.build())
            dev.pcrm.data.FeatureLog.log(ctx, dev.pcrm.data.FeatureLog.Feature.PLAN_CHECK, title + if (names.isEmpty()) "" else " · " + names.joinToString())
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
        dev.pcrm.data.FeatureLog.log(ctx, dev.pcrm.data.FeatureLog.Feature.AUTO_CHECK, "${items.size} waiting · newest: ${lines.first()}")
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
