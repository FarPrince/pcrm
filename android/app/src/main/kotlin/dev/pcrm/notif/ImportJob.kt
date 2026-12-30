package dev.pcrm.notif

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.CalendarContract
import android.provider.CallLog
import android.provider.Telephony
import dev.pcrm.data.ImportResult
import dev.pcrm.data.Repo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Reads new calls and SMS while the app is closed, so widgets and Pending stay right, and sends the
 * app's reminders. Android starts it when the call log or SMS store changes, and about once a day.
 */
class ImportJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            runCatching { work(this@ImportJob) }
            // A job started by a change stops watching once it has run, so set the watch up again.
            if (params.jobId == WATCH) runCatching { watch(this@ImportJob) }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val WATCH = 1
        private const val DAILY = 2
        private const val SOON = 3
        private const val DAY_MS = 24 * 60 * 60_000L

        /** Import, then the reminders that depend on what was imported. */
        suspend fun work(ctx: Context) {
            val repo = Repo.get(ctx)
            // A failed import (the contacts store busy, say) must not stop the reminders below.
            val result = runCatching { repo.importAll() }.getOrDefault(ImportResult(0, 0, 0))
            repo.endedCalls(System.currentTimeMillis()).forEach { Reminders.afterCall(ctx, it.person) }
            repo.followCalendar() // after the import, so a planned call just made is not asked about
            Reminders.daily(ctx)
            runCatching { Reminders.autoCheck(ctx) }
            runCatching { Nudges.schedule(ctx) } // in case an alarm was lost, e.g. after the app was force-stopped
            // Stored changes redraw the widgets and sync a moment later; stay alive for that.
            if (result.calls + result.sms > 0) delay(5000)
        }

        private fun builder(ctx: Context, id: Int) = JobInfo.Builder(id, ComponentName(ctx, ImportJob::class.java))

        private fun watch(ctx: Context) {
            val flag = JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS
            val job = builder(ctx, WATCH)
                .addTriggerContentUri(JobInfo.TriggerContentUri(CallLog.Calls.CONTENT_URI, flag))
                .addTriggerContentUri(JobInfo.TriggerContentUri(Telephony.Sms.CONTENT_URI, flag))
                .setTriggerContentUpdateDelay(2000)
                .setTriggerContentMaxDelay(10_000)
            // Only once calendar access is given, so that asking for it cannot stop the watch on calls and SMS.
            if (Repo.get(ctx).calendar.allowed()) job.addTriggerContentUri(JobInfo.TriggerContentUri(CalendarContract.CONTENT_URI, flag))
            ctx.getSystemService(JobScheduler::class.java).schedule(job.build())
        }

        /** Safe to call often; jobs already waiting are left alone. Jobs do not survive a restart of the phone, so the app sets them again whenever it starts. */
        fun schedule(ctx: Context, force: Boolean = false) {
            val js = ctx.getSystemService(JobScheduler::class.java)
            val pending = js.getPendingJob(WATCH)
            // Calendar access can also be given or taken away in Android's own settings; re-register when the watch disagrees.
            val watchesCalendar = pending?.triggerContentUris?.any { it.uri == CalendarContract.CONTENT_URI } == true
            if (force || pending == null || watchesCalendar != Repo.get(ctx).calendar.allowed()) runCatching { watch(ctx) }
            if (js.getPendingJob(DAILY)?.intervalMillis != DAY_MS) runCatching { js.schedule(builder(ctx, DAILY).setPeriodic(DAY_MS).build()) }
        }

        /** A few seconds from now, e.g. when a call has just ended and the phone is still writing its log. */
        fun soon(ctx: Context) {
            runCatching {
                ctx.getSystemService(JobScheduler::class.java)
                    .schedule(builder(ctx, SOON).setMinimumLatency(3000).setOverrideDeadline(15_000).build())
            }
        }
    }
}
