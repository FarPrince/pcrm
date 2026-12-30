package dev.pcrm.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Questions for the "Did it happen?" notification that no plan carries. Names in calendar events the app could not settle alone ("Aditi" when two contacts are called that,
 * "Yan?", someone in a "w/" list who is not a contact), kept on this phone until the "Did it happen?"
 * notification is answered; and group calls on WhatsApp or Instagram, whose notification names only the group,
 * so who was on the call is asked ([group] set, no names). Keyed like [dev.pcrm.notif.Reminders.planKey], so one event's plans and
 * questions are asked about together.
 */
object EventAsks {
    data class Entry(
        val key: String, val title: String, val at: Long, val end: Long, val kind: PlanKind, val asks: List<Ask>,
        /** A group call: its name, and how long it lasted. */
        val group: String? = null, val durationSec: Long? = null,
        /** Answered: kept a while only so the same event is not asked about again. */
        val answered: Boolean = false,
    ) {
        /** The question once its event is [ev]. An answer holds unless the event was put off to a time still ahead. */
        internal fun follow(ev: EventNow, now: Long) =
            copy(key = key(ev.id, ev.begin), title = ev.title.ifEmpty { title }, at = ev.begin, end = ev.end, answered = answered && ev.begin <= now)
    }
    data class Ask(val name: String, val candidates: List<Long>)

    private const val PREF = "event_asks"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("pcrm", Context.MODE_PRIVATE)

    fun key(eventId: Long, at: Long) = "e$eventId:$at"

    /** The calendar event a question's key names, or null for a group call's. */
    internal fun eventId(key: String): Long? = if (key.startsWith("e")) key.drop(1).substringBefore(':').toLongOrNull() else null

    /** The questions still to answer. */
    fun all(ctx: Context): Map<String, Entry> = known(ctx).filterValues { !it.answered }

    /** Every question kept, answered ones too. */
    @Synchronized
    fun known(ctx: Context): Map<String, Entry> {
        val raw = prefs(ctx).getString(PREF, null) ?: return emptyMap()
        return runCatching {
            val o = JSONObject(raw)
            o.keys().asSequence().associateWith { k ->
                val e = o.getJSONObject(k)
                val asks = e.getJSONArray("asks")
                Entry(
                    k, e.getString("title"), e.getLong("at"), e.getLong("end"), PlanKind.valueOf(e.getString("kind")),
                    (0 until asks.length()).map { i ->
                        val a = asks.getJSONObject(i)
                        val ids = a.getJSONArray("ids")
                        Ask(a.getString("name"), (0 until ids.length()).map { ids.getLong(it) })
                    },
                    e.optString("group").ifEmpty { null }, if (e.has("dur")) e.getLong("dur") else null, e.optBoolean("answered"),
                )
            }
        }.getOrDefault(emptyMap())
    }

    @Synchronized
    private fun save(ctx: Context, entries: Collection<Entry>) {
        val o = JSONObject()
        for (e in entries) o.put(e.key, JSONObject().apply {
            put("title", e.title); put("at", e.at); put("end", e.end); put("kind", e.kind.name)
            e.group?.let { put("group", it) }
            e.durationSec?.let { put("dur", it) }
            if (e.answered) put("answered", true)
            put("asks", JSONArray(e.asks.map { a -> JSONObject().put("name", a.name).put("ids", JSONArray(a.candidates)) }))
        })
        prefs(ctx).edit().putString(PREF, o.toString()).apply()
    }

    @Synchronized
    fun put(ctx: Context, entry: Entry) = save(ctx, (known(ctx) - entry.key).values + entry)

    /** Puts [new] in place of [old] (null: forgets it), unless [old] was answered or changed meanwhile. A question already kept under the new key stays. */
    @Synchronized
    fun replace(ctx: Context, old: Entry, new: Entry?) {
        if (new == old) return
        val known = known(ctx)
        if (known[old.key] != old) return
        val rest = known - old.key
        save(ctx, if (new == null || new.key in rest) rest.values else rest.values + new)
    }

    /** Marks a question answered, also when its event was moved by less than half a day since it was shown. */
    @Synchronized
    fun answer(ctx: Context, key: String) { asked(key, known(ctx))?.let { put(ctx, it.copy(answered = true)) } }

    /** The question shown under [key], as it is now. */
    internal fun asked(key: String, known: Map<String, Entry>): Entry? = known[key] ?: eventId(key)?.let { id ->
        val at = key.substringAfter(':').toLongOrNull() ?: return null
        known.values.filter { eventId(it.key) == id && abs(it.at - at) < DAY_MS / 2 }.minByOrNull { abs(it.at - at) }
    }

    /** Forgets questions about events that ended more than [PLAN_ASK_DAYS] ago. */
    @Synchronized
    fun prune(ctx: Context, now: Long) {
        val all = known(ctx)
        val keep = all.values.filter { it.end > now - PLAN_ASK_DAYS * DAY_MS }
        if (keep.size != all.size) save(ctx, keep)
    }
}
