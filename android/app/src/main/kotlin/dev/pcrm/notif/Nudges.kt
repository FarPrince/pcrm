package dev.pcrm.notif

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.pcrm.LogActivity
import dev.pcrm.data.Channel
import dev.pcrm.data.Nudge
import dev.pcrm.data.NudgeKind
import dev.pcrm.data.Repo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * "Remind me to call or message someone": one alarm per reminder, and at that time a notification with
 * your note, Call or Message, and Snooze. Unlike the app's other notifications this one makes the
 * phone's usual notification sound, since you asked for it at that time; Android's settings can change that.
 */
object Nudges {
    const val CHANNEL = "n_nudge"
    private const val SNOOZE_MS = 60 * 60_000L
    /** So two callers at once cannot send the same reminder twice. */
    private val lock = Mutex()

    /** Sets an alarm for every reminder not yet sent, and sends at once any whose time passed while the phone was off. */
    suspend fun schedule(ctx: Context) = lock.withLock {
        val repo = Repo.get(ctx)
        val now = System.currentTimeMillis()
        val am = ctx.getSystemService(AlarmManager::class.java)
        for (n in repo.dao.nudgesPendingNow()) {
            if (n.at <= now) send(ctx, n) else {
                // Exact when Android allows it (USE_EXACT_ALARM is given to apps like this one); otherwise within a few minutes.
                if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, n.at, fire(ctx, n.id))
                else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, n.at, fire(ctx, n.id))
            }
        }
    }

    fun cancel(ctx: Context, id: Long) {
        ctx.getSystemService(AlarmManager::class.java).cancel(fire(ctx, id))
        dismiss(ctx, id)
    }

    /** Takes a sent reminder's notification away. */
    fun dismiss(ctx: Context, id: Long) = ctx.getSystemService(NotificationManager::class.java).cancel(TAG, id.toInt())

    private const val TAG = "nudge"

    private fun broadcast(ctx: Context, action: String, id: Long): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, 0,
            Intent(ctx, NudgeReceiver::class.java).setAction(action).setData(Uri.parse("pcrm://nudge/$id")).putExtra(ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun fire(ctx: Context, id: Long) = broadcast(ctx, FIRE, id)

    /** What to do with a reminder whose time has come. */
    internal enum class Fate { SHOW, DROP, WAIT }

    /** Without the person there is nothing to show, so it is finished; without permission it waits, rather than being used up unseen. */
    internal fun fate(personExists: Boolean, allowed: Boolean): Fate = when {
        !personExists -> Fate.DROP
        !allowed -> Fate.WAIT
        else -> Fate.SHOW
    }

    /** Shows the notification, then marks the reminder sent; if notifications are off it stays pending and is sent once they are on. */
    private suspend fun send(ctx: Context, n: Nudge) {
        val repo = Repo.get(ctx)
        val person = repo.dao.personNow(n.personId)
        when (fate(person != null, Reminders.allowed(ctx))) {
            Fate.DROP -> { repo.dao.upsert(n.copy(done = true)); return }
            Fate.WAIT -> return
            Fate.SHOW -> {}
        }
        person!!
        val nm = Reminders.manager(ctx)
        // Call dials straight away and logs it; Message opens the sheet with each way to reach them.
        val go = if (n.kind == NudgeKind.CALL) Channel.CALL else null
        val open = Reminders.activity(ctx, LogActivity.intent(ctx, person.id, go).setData(Uri.parse("pcrm://nudge-open/${n.id}")))
        val notif = Reminders.builder(ctx, CHANNEL, "${n.kind.label} ${person.name}", n.note.ifBlank { "You asked to be reminded now." })
            .setCategory(Notification.CATEGORY_REMINDER)
            .setWhen(n.at)
            .setShowWhen(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, n.kind.label, open).build())
            .addAction(Notification.Action.Builder(null, "In 1 hour", broadcast(ctx, SNOOZE, n.id)).build())
            .build()
        nm.notify(TAG, n.id.toInt(), notif)
        repo.dao.upsert(n.copy(done = true))
    }

    internal const val FIRE = "dev.pcrm.nudge.FIRE"
    internal const val SNOOZE = "dev.pcrm.nudge.SNOOZE"
    internal const val ID = "id"

    internal suspend fun snooze(ctx: Context, id: Long) {
        val repo = Repo.get(ctx)
        val n = repo.dao.nudgeNow(id) ?: return
        dismiss(ctx, id)
        repo.dao.upsert(n.copy(at = System.currentTimeMillis() + SNOOZE_MS, done = false))
        schedule(ctx)
    }

    internal suspend fun fired(ctx: Context, id: Long) = lock.withLock {
        val n = Repo.get(ctx).dao.nudgeNow(id) ?: return@withLock // removed since, here or on another device
        if (!n.done) send(ctx, n)
    }
}

/** The alarm going off, Snooze on the notification, and the phone starting up (alarms do not survive a restart). */
class NudgeReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val id = intent.getLongExtra(Nudges.ID, 0)
                when (intent.action) {
                    Nudges.FIRE -> Nudges.fired(ctx, id)
                    Nudges.SNOOZE -> Nudges.snooze(ctx, id)
                    else -> {
                        Nudges.schedule(ctx)
                        ImportJob.schedule(ctx)
                    }
                }
            } catch (_: Exception) {
            } finally {
                done.finish()
            }
        }
    }
}
