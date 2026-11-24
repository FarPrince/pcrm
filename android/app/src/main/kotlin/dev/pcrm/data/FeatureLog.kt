package dev.pcrm.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * TESTING ONLY. Everything the app does by itself, written to a small file on the phone, so each feature can be
 * checked off in Settings › Feature check once it has been seen working. Names, channels and times only, never
 * message text. When every feature is checked, "Remove logs" deletes the file and stops logging for good;
 * after that, this file and its calls can be taken out of the code.
 */
object FeatureLog {
    enum class Feature(val title: String, val how: String) {
        WA_MESSAGE("WhatsApp message", "Someone messages you on WhatsApp"),
        IG_MESSAGE("Instagram DM", "Someone sends you a DM on Instagram"),
        APP_CALL_IN("App call you answered", "Answer a WhatsApp or Instagram call, then hang up"),
        APP_CALL_OUT("App call you made", "Call someone on WhatsApp or Instagram, then hang up"),
        APP_CALL_MISSED("Missed app call", "Miss a WhatsApp or Instagram call"),
        GROUP_CALL("Group call asks who was on it", "Be on a WhatsApp group call, then hang up"),
        SKIPPED("Other notifications skipped", "Stories, posts, likes and status updates are ignored"),
        AUTO_MATCH("Sender matched by itself", "A WhatsApp sender saved under the same name as a contact"),
        MATCH_ASK("\"Who is this?\" notification", "A message or call from someone not matched yet"),
        RINGING("\"Next time\" while they ring", "A contact with a \"next time\" line calls your phone"),
        CALL_LOG("Phone calls read", "Make or get a phone call with a contact"),
        SMS_LOG("Texts read", "Send or get an SMS with a contact"),
        AFTER_CALL("After a call", "A phone call with someone in a tier ends"),
        AUTO_CHECK("\"Logged automatically\"", "Anything above gets logged by itself"),
        CALENDAR("Calendar event picked up", "Add \"Call Hana\" or \"Dinner with Hana\" to your calendar"),
        PLAN_CHECK("\"Did it happen?\"", "A plan or picked-up event ends"),
        MORNING("Morning notifications", "After 8 am: birthdays, summary, overdue people"),
        NUDGE("Reminder you set", "Set a \"Remind me\" on a contact and wait for it"),
    }

    private const val FILE = "feature-log.txt"
    private const val MAX_LINES = 400
    private const val PREFS = "pcrm_feature_log"
    private const val CONFIRMED = "confirmed"
    private const val REMOVED = "removed"

    data class Entry(val at: Long, val feature: Feature, val text: String)

    /** Bumped on every change, so open screens redraw. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun file(ctx: Context) = File(ctx.filesDir, FILE)

    /** False once the logs were removed: nothing is written any more. */
    fun active(ctx: Context): Boolean = !prefs(ctx).getBoolean(REMOVED, false)

    @Synchronized
    fun log(ctx: Context, feature: Feature, text: String) {
        if (!active(ctx)) return
        runCatching {
            val f = file(ctx)
            val line = "${System.currentTimeMillis()}\t${feature.name}\t${text.replace('\n', ' ').replace('\t', ' ')}"
            val lines = (if (f.exists()) f.readLines() else emptyList()) + line
            f.writeText(lines.takeLast(MAX_LINES).joinToString("\n", postfix = "\n"))
            android.util.Log.i("PCRM", "${feature.name}: $text")
        }
        _version.value++
    }

    /** Newest first. */
    @Synchronized
    fun entries(ctx: Context): List<Entry> = runCatching {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        f.readLines().mapNotNull { l ->
            val p = l.split('\t', limit = 3)
            val feature = Feature.entries.firstOrNull { it.name == p.getOrNull(1) } ?: return@mapNotNull null
            Entry(p[0].toLongOrNull() ?: return@mapNotNull null, feature, p.getOrElse(2) { "" })
        }.asReversed()
    }.getOrDefault(emptyList())

    fun confirmed(ctx: Context): Set<Feature> =
        prefs(ctx).getStringSet(CONFIRMED, emptySet())!!.mapNotNull { n -> Feature.entries.firstOrNull { it.name == n } }.toSet()

    fun confirm(ctx: Context, feature: Feature, ok: Boolean) {
        val now = confirmed(ctx).map { it.name }.toMutableSet()
        if (ok) now += feature.name else now -= feature.name
        prefs(ctx).edit().putStringSet(CONFIRMED, now).apply()
        _version.value++
    }

    /** Deletes the log and stops logging. */
    @Synchronized
    fun remove(ctx: Context) {
        file(ctx).delete()
        prefs(ctx).edit().putBoolean(REMOVED, true).apply()
        _version.value++
    }
}
