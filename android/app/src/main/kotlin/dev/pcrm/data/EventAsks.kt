package dev.pcrm.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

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
    )
    data class Ask(val name: String, val candidates: List<Long>)

    private const val PREF = "event_asks"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("pcrm", Context.MODE_PRIVATE)

    fun key(eventId: Long, at: Long) = "e$eventId:$at"

    @Synchronized
    fun all(ctx: Context): Map<String, Entry> {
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
                    e.optString("group").ifEmpty { null }, if (e.has("dur")) e.getLong("dur") else null,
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
            put("asks", JSONArray(e.asks.map { a -> JSONObject().put("name", a.name).put("ids", JSONArray(a.candidates)) }))
        })
        prefs(ctx).edit().putString(PREF, o.toString()).apply()
    }

    @Synchronized
    fun put(ctx: Context, entry: Entry) = save(ctx, (all(ctx) - entry.key).values + entry)

    @Synchronized
    fun remove(ctx: Context, key: String) { if (key in all(ctx)) save(ctx, (all(ctx) - key).values) }

    /** Forgets questions about events that ended more than [PLAN_ASK_DAYS] ago. */
    @Synchronized
    fun prune(ctx: Context, now: Long) {
        val all = all(ctx)
        val keep = all.values.filter { it.end > now - PLAN_ASK_DAYS * DAY_MS }
        if (keep.size != all.size) save(ctx, keep)
    }
}
