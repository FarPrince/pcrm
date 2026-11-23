package dev.pcrm.notif

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.pcrm.data.PendingItem
import dev.pcrm.data.PendingKind
import dev.pcrm.data.Repo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Snooze, pressed on an overdue notification: the reminder comes back tomorrow at nine. */
class ReminderActions : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val personId = intent.getLongExtra(PERSON, 0).takeIf { it > 0 } ?: return
        val kind = PendingKind.entries.firstOrNull { it.name == intent.getStringExtra(KIND) } ?: return
        val ref = intent.getStringExtra(REF).orEmpty()
        val until = LocalDate.now().plusDays(1).atTime(LocalTime.of(9, 0)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Repo.get(ctx).snooze(personId, kind, ref, until)
                Reminders.clearOverdue(ctx, personId)
            } finally {
                done.finish()
            }
        }
    }

    companion object {
        private const val PERSON = "person"
        private const val KIND = "kind"
        private const val REF = "ref"

        fun snooze(ctx: Context, item: PendingItem): PendingIntent {
            val i = Intent(ctx, ReminderActions::class.java)
                .setData(Uri.parse("pcrm://snooze/${item.person.id}/${item.kind}/${Uri.encode(item.ref)}"))
                .putExtra(PERSON, item.person.id).putExtra(KIND, item.kind.name).putExtra(REF, item.ref)
            return PendingIntent.getBroadcast(ctx, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
