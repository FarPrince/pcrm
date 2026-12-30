package dev.pcrm.notif

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.pcrm.data.Repo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Yes or No on a "Did it happen?" notification (every plan of that event at once), and "Looks right" on the logged-automatically one. */
class PlanActions : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        intent.getLongExtra(AUTO_UP_TO, 0).takeIf { it > 0 }?.let { Reminders.confirmAuto(ctx, it); return }
        val ids = intent.getLongArrayExtra(PLANS) ?: return
        val key = intent.getStringExtra(KEY) ?: return
        val happened = intent.getBooleanExtra(HAPPENED, false)
        val also = intent.getLongExtra(ALSO, 0)
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = Repo.get(ctx)
                val q = dev.pcrm.data.EventAsks.all(ctx)[key]
                // Answered elsewhere, or cancelled with its event, while the notification was still showing: nothing left to answer.
                val open = ids.toList().mapNotNull { repo.dao.planNow(it) }.filter { it.state == dev.pcrm.data.PlanState.OPEN }
                if (open.isEmpty() && q == null) { Reminders.clearPlan(ctx, key); return@launch }
                val first = open.firstOrNull()
                repo.closePlans(open.map { it.id }, happened)
                // The person picked for an unclear name, at the event's time.
                if (happened && also > 0) {
                    val kind = first?.kind ?: q?.kind
                    val at = first?.at ?: q?.at ?: System.currentTimeMillis()
                    repo.logContact(also, if (kind == dev.pcrm.data.PlanKind.CALL) dev.pcrm.data.Channel.CALL else dev.pcrm.data.Channel.IN_PERSON,
                        minOf(at, System.currentTimeMillis()), dev.pcrm.data.Source.MANUAL)
                }
                dev.pcrm.data.EventAsks.answer(ctx, key)
                Reminders.clearPlan(ctx, key)
            } finally {
                done.finish()
            }
        }
    }

    companion object {
        private const val PLANS = "plans"
        private const val KEY = "key"
        private const val HAPPENED = "happened"
        private const val AUTO_UP_TO = "auto_up_to"
        private const val ALSO = "also"

        /** "Looks right" on the logged-automatically notification. */
        fun confirmAuto(ctx: Context, upTo: Long): PendingIntent {
            val i = Intent(ctx, PlanActions::class.java).setData(Uri.parse("pcrm://auto-ok/$upTo")).putExtra(AUTO_UP_TO, upTo)
            return PendingIntent.getBroadcast(ctx, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        /** [also]: someone to log as well, picked for a name the event left unclear. */
        fun answer(ctx: Context, key: String, ids: LongArray, happened: Boolean, also: Long = 0): PendingIntent {
            val i = Intent(ctx, PlanActions::class.java)
                .setData(Uri.parse("pcrm://plan/${Uri.encode(key)}/$happened/$also"))
                .putExtra(PLANS, ids).putExtra(KEY, key).putExtra(HAPPENED, happened).putExtra(ALSO, also)
            return PendingIntent.getBroadcast(ctx, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
