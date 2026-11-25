package dev.pcrm.notif

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.pcrm.data.PendingKind
import dev.pcrm.data.Repo
import dev.pcrm.data.snoozeAt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Snooze overdue, pressed on the morning notification: the people it lists come back tomorrow at nine. */
class ReminderActions : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val people = intent.getLongArrayExtra(PEOPLE)?.filter { it > 0 }.orEmpty()
        if (people.isEmpty()) return
        val until = snoozeAt(LocalDate.now().plusDays(1))
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = Repo.get(ctx)
                people.forEach { repo.snooze(it, PendingKind.REACH_OUT, "", until) }
                Reminders.refreshMorning(ctx)
            } finally {
                done.finish()
            }
        }
    }

    companion object {
        private const val PEOPLE = "people"

        fun snooze(ctx: Context, people: List<Long>): PendingIntent {
            val i = Intent(ctx, ReminderActions::class.java)
                .setData(Uri.parse("pcrm://snooze/" + people.joinToString(",")))
                .putExtra(PEOPLE, people.toLongArray())
            return PendingIntent.getBroadcast(ctx, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
