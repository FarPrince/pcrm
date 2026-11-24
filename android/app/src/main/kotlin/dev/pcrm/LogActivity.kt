package dev.pcrm

import dev.pcrm.data.igUsernames
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import dev.pcrm.data.Channel
import dev.pcrm.ui.LogSheet
import dev.pcrm.ui.PcrmTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Opened by the widgets, over the home screen. Normally shows the quick log sheet for one person
 * (or a person picker). With [EXTRA_GO] it opens that person's chat straight away instead.
 */
class LogActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private var target by mutableStateOf<LogTarget?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val personId = intent.getLongExtra(MainActivity.EXTRA_PERSON, 0).takeIf { it > 0 }
        val go = intent.getStringExtra(EXTRA_GO)?.let { name -> Channel.entries.firstOrNull { it.name == name } }
        val note = intent.getBooleanExtra(EXTRA_NOTE, false) && personId != null
        val planIds = intent.getLongArrayExtra(EXTRA_PLANS)
        val planKey = intent.getStringExtra(EXTRA_PLAN_KEY).orEmpty()
        val review = intent.getBooleanExtra(EXTRA_REVIEW, false)
        val match = intent.getLongExtra(EXTRA_MATCH, 0).takeIf { it > 0 }
        if (note) dev.pcrm.notif.Reminders.clearAfterCall(this, personId!!)
        // Opened from a reminder you set: that notification has done its job.
        intent.data?.takeIf { it.host == "nudge-open" }?.lastPathSegment?.toLongOrNull()?.let {
            dev.pcrm.notif.Nudges.dismiss(this, it)
        }

        if (note || planIds != null || review || match != null) {
            // Only the note sheet, or "who was there", below.
        } else if (personId != null && go != null && savedInstanceState == null) {
            lifecycleScope.launch {
                val (person, number) = withContext(Dispatchers.IO) {
                    vm.dao.personNow(personId) to vm.dao.phonesNow().firstOrNull { it.personId == personId }?.number
                }
                val canOpen = person != null && if (go == Channel.INSTAGRAM) person.igUsernames.isNotEmpty() else number != null
                if (canOpen) {
                    vm.contactVia(this@LogActivity, person!!, go, number)
                    finish()
                } else {
                    target = LogTarget(personId, go) // nothing to open the chat with; offer the sheet instead
                }
            }
        } else {
            target = LogTarget(personId)
        }

        setContent {
            PcrmTheme {
                if (note) dev.pcrm.ui.NoteSheet(vm, personId!!) { finish() }
                if (review) dev.pcrm.ui.AutoReviewSheet(vm) { finish() }
                if (match != null) dev.pcrm.ui.MatchAskDialog(vm, match) { finish() }
                if (planIds != null) dev.pcrm.ui.PlanCheckSheet(vm, planKey, planIds.toList()) {
                    dev.pcrm.notif.Reminders.clearPlan(this, planKey)
                    finish()
                }
                target?.let { LogSheet(vm, it, quick = true, onClose = { finish() }) }
            }
        }
    }

    companion object {
        const val EXTRA_GO = "go"
        const val EXTRA_NOTE = "note"
        const val EXTRA_PLANS = "plans"
        const val EXTRA_PLAN_KEY = "plan_key"
        const val EXTRA_REVIEW = "review"
        const val EXTRA_MATCH = "match"

        /** "Who is this?" for one WhatsApp or Instagram sender: the person picker. */
        fun matchIntent(ctx: Context, accountId: Long): Intent =
            Intent(ctx, LogActivity::class.java)
                .setData(Uri.parse("pcrm://match-ask/$accountId"))
                .putExtra(EXTRA_MATCH, accountId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)

        /** What the app logged by itself, to confirm or remove. */
        fun reviewIntent(ctx: Context): Intent =
            Intent(ctx, LogActivity::class.java)
                .setData(Uri.parse("pcrm://auto-review"))
                .putExtra(EXTRA_REVIEW, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)

        /** "Did it happen, and who was there?" for one calendar event's plans. */
        fun planIntent(ctx: Context, key: String, planIds: LongArray): Intent =
            Intent(ctx, LogActivity::class.java)
                .setData(Uri.parse("pcrm://plan-check/${Uri.encode(key)}"))
                .putExtra(EXTRA_PLANS, planIds)
                .putExtra(EXTRA_PLAN_KEY, key)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)

        /** Opens the small sheet for a person's "next time" line and notes. */
        fun noteIntent(ctx: Context, personId: Long): Intent =
            Intent(ctx, LogActivity::class.java)
                .setData(Uri.parse("pcrm://note/$personId"))
                .putExtra(MainActivity.EXTRA_PERSON, personId)
                .putExtra(EXTRA_NOTE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)

        /** The data URI only makes each widget button's intent distinct; nothing reads it. */
        fun intent(ctx: Context, personId: Long?, go: Channel? = null): Intent =
            Intent(ctx, LogActivity::class.java)
                .setData(Uri.parse("pcrm://log/${personId ?: 0}/${go?.name.orEmpty()}"))
                .putExtra(MainActivity.EXTRA_PERSON, personId ?: 0L)
                .apply { if (go != null) putExtra(EXTRA_GO, go.name) }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
    }
}
