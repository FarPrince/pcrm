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

/** A contact's name, or Ignore, pressed on a "Who is this?" notification. */
class MatchActions : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val account = intent.getLongExtra(ACCOUNT, 0).takeIf { it > 0 } ?: return
        val person = intent.getLongExtra(PERSON, 0)
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = Repo.get(ctx)
                if (person > 0) repo.linkAccount(account, person) else repo.setAccountFlags(account, isGroup = false, ignored = true)
                Reminders.clearMatch(ctx, account)
            } finally {
                done.finish()
            }
        }
    }

    companion object {
        private const val ACCOUNT = "account"
        private const val PERSON = "person"

        fun link(ctx: Context, accountId: Long, personId: Long): PendingIntent = intent(ctx, accountId, personId)

        fun ignore(ctx: Context, accountId: Long): PendingIntent = intent(ctx, accountId, 0)

        private fun intent(ctx: Context, accountId: Long, personId: Long): PendingIntent {
            val i = Intent(ctx, MatchActions::class.java)
                .setData(Uri.parse("pcrm://match/$accountId/$personId"))
                .putExtra(ACCOUNT, accountId).putExtra(PERSON, personId)
            return PendingIntent.getBroadcast(ctx, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
