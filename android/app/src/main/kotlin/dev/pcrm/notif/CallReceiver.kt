package dev.pcrm.notif

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import dev.pcrm.data.Repo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Told by Android when the phone rings and when a call ends (needs the "Phone" permission).
 * Ringing: shows your "next time" line for that person. Ended: reads the call log shortly after.
 */
class CallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        when (intent.getStringExtra(TelephonyManager.EXTRA_STATE)) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                // Sent twice; only the copy for apps that may read the call log carries the number.
                @Suppress("DEPRECATION")
                val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER) ?: return
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    runCatching { Repo.get(ctx).personByNumber(number)?.let { Reminders.nextTime(ctx, it) } }
                    pending.finish()
                }
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                Reminders.clearNextTime(ctx)
                ImportJob.soon(ctx)
            }
        }
    }
}
