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
    val defaults = mapOf(AFTER_CALL to true, INCOMING to true, DATES to true, DIGEST to false, OVERDUE to true)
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
}
