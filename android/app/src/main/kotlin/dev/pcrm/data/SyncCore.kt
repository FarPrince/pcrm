package dev.pcrm.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Sync rules, shared in spirit with desktop/pcrm_desktop.py (keep the two in step).
 *
 * Every device appends changes to its own file, one JSON object per line:
 *   {"ts":1763200000000,"dev":"phone-a1b2","id":"p:6f2c…","f":{"note":"met at the gym"}}
 *   {"ts":1763200000000,"dev":"desktop","id":"t:91ab…","del":true}
 * A record is the newest value of each field, where "newest" is the larger (ts, dev) pair.
 * A deleted record stays deleted. Applying a change twice, or in any order, gives the same result,
 * so devices only ever have to read each other's files.
 *
 * Record ids: t:<uid> tier, p:<uid> person, i:<uid> interaction, a:<uid> account,
 * m:<person uid>:<kind> pending mark, e:<uid> planned call or hangout.
 */
data class Stamp(val ts: Long, val dev: String) : Comparable<Stamp> {
    override fun compareTo(other: Stamp): Int = if (ts != other.ts) ts.compareTo(other.ts) else dev.compareTo(other.dev)
}

data class Op(val ts: Long, val dev: String, val id: String, val fields: Map<String, Any?> = emptyMap(), val del: Boolean = false) {
    val stamp get() = Stamp(ts, dev)

    fun toJson(): String {
        val o = JSONObject().put("ts", ts).put("dev", dev).put("id", id)
        if (del) o.put("del", true)
        if (fields.isNotEmpty()) {
            val f = JSONObject()
            fields.forEach { (k, v) -> f.put(k, v ?: JSONObject.NULL) }
            o.put("f", f)
        }
        return o.toString()
    }

    companion object {
        /** Parses one line of a change file; null for a blank, cut-off or foreign line. */
        fun parse(line: String): Op? = runCatching {
            if (line.isBlank()) return null
            val o = JSONObject(line)
            val f = o.optJSONObject("f")
            val fields = HashMap<String, Any?>()
            f?.keys()?.forEach { k -> fields[k] = plain(f.get(k)) }
            Op(o.getLong("ts"), o.getString("dev"), o.getString("id"), fields, o.optBoolean("del", false))
        }.getOrNull()
    }
}

/**
 * A change file that was rewritten as a snapshot (see Sync.compact) starts with a line naming that rewrite, so a
 * device that had read part of the old file knows to read the new one from the top. Readers of changes skip it.
 */
fun epochLine(epoch: String): String = JSONObject().put("epoch", epoch).toString()

/** The rewrite named by [line], or null if it is an ordinary line. */
fun epochOf(line: String): String? =
    if (line.startsWith("{\"epoch\"")) runCatching { JSONObject(line).getString("epoch") }.getOrNull() else null

/** JSON values reduced to String, Long, Boolean or null so they compare with ==. */
fun plain(v: Any?): Any? = when (v) {
    null, JSONObject.NULL -> null
    is Boolean, is String -> v
    is Int -> v.toLong()
    is Long -> v
    is Number -> v.toDouble().let { d -> if (d == Math.floor(d)) d.toLong() else d.toString() }
    else -> v.toString()
}

class SyncEntity {
    val fields = HashMap<String, Pair<Any?, Stamp>>()
    var deleted: Stamp? = null

    fun value(field: String): Any? = fields[field]?.first

    fun toJson(): String {
        val f = JSONObject()
        fields.forEach { (k, v) -> f.put(k, JSONArray().put(v.first ?: JSONObject.NULL).put(v.second.ts).put(v.second.dev)) }
        val o = JSONObject().put("f", f)
        deleted?.let { o.put("d", JSONArray().put(it.ts).put(it.dev)) }
        return o.toString()
    }

    companion object {
        fun parse(json: String): SyncEntity {
            val e = SyncEntity()
            val o = JSONObject(json)
            val f = o.getJSONObject("f")
            f.keys().forEach { k ->
                val a = f.getJSONArray(k)
                e.fields[k] = plain(a.get(0)) to Stamp(a.getLong(1), a.getString(2))
            }
            o.optJSONArray("d")?.let { e.deleted = Stamp(it.getLong(0), it.getString(1)) }
            return e
        }
    }
}

class SyncState {
    val entities = HashMap<String, SyncEntity>()

    /** Merges one change. Returns true if the record now differs. */
    fun apply(op: Op): Boolean {
        val e = entities.getOrPut(op.id) { SyncEntity() }
        var changed = false
        if (op.del && e.deleted == null) {
            e.deleted = op.stamp
            changed = true
        }
        for ((k, v) in op.fields) {
            val old = e.fields[k]
            if (old == null || op.stamp > old.second) {
                e.fields[k] = v to op.stamp
                if (old == null || old.first != v) changed = true
            }
        }
        return changed
    }

    /** Everything known, as changes that rebuild this state anywhere: one per record and stamp. */
    fun snapshot(): List<Op> {
        val ops = ArrayList<Op>()
        for ((id, e) in entities) {
            e.fields.entries.groupBy({ it.value.second }, { it.key to it.value.first })
                .forEach { (stamp, fields) -> ops += Op(stamp.ts, stamp.dev, id, fields.toMap()) }
            e.deleted?.let { ops += Op(it.ts, it.dev, id, del = true) }
        }
        return ops
    }

    /**
     * Compares what this device holds now ([current]: id to field values) with the last synced state
     * and returns the changes to publish. Records for which [deletable] is true and that are gone
     * from [current] are published as deleted.
     */
    fun diff(current: Map<String, Map<String, Any?>>, now: Long, dev: String, deletable: (String) -> Boolean): List<Op> {
        val ops = ArrayList<Op>()
        for ((id, fields) in current) {
            val e = entities[id]
            if (e?.deleted != null) continue
            val changed = HashMap<String, Any?>()
            var ts = now
            for ((k, v) in fields) {
                val old = e?.fields?.get(k)
                if (old == null || old.first != v) {
                    changed[k] = v
                    // A clock that runs behind must not make a local edit lose to the value it replaced.
                    if (old != null) ts = maxOf(ts, old.second.ts + 1)
                }
            }
            if (changed.isNotEmpty()) ops += Op(ts, dev, id, changed)
        }
        for ((id, e) in entities) {
            if (e.deleted == null && id !in current && deletable(id)) ops += Op(now, dev, id, del = true)
        }
        return ops
    }
}

/**
 * Whether this device's file in the sync folder must be written in full: something is known to sync, and the folder was
 * just chosen or not yet written in full by this version (an older version could leave a partial file), or has no file of ours, or an empty one (the folder was emptied or replaced).
 */
fun needsFullWrite(hasData: Boolean, folderChosen: Boolean, fileExists: Boolean, fileBytes: Long): Boolean =
    hasData && (folderChosen || !fileExists || fileBytes == 0L)

/** Every kind of record the app stores, the ones others point at first (tiers before people before their reminders, and so on). */
val MATERIALIZE_ORDER = listOf("t", "p", "a", "i", "m", "e", "r", "s")

/**
 * The ops in a change file's [lines] after the first [done] already read, and how many lines are now read.
 * A half-written last line is left for next time; an unreadable line before the last never gets better, so it is
 * skipped rather than holding up every line after it.
 */
fun readNewOps(lines: List<String>, done: Int): Pair<List<Op>, Int> {
    val ops = ArrayList<Op>()
    var read = done
    val rest = lines.drop(done)
    for ((n, line) in rest.withIndex()) {
        if (epochOf(line) == null) {
            val op = Op.parse(line)
            if (op != null) ops += op
            else if (n == rest.lastIndex) break
        }
        read++
    }
    return ops to read
}

/** The file's new content when it cannot be appended to. Throws if the old content could not be read: rewriting without it would drop it. */
fun rewrittenWith(old: ByteArray?, text: ByteArray, name: String): ByteArray =
    (old ?: throw IllegalStateException("Could not read $name in the sync folder.")) + text

/** A person's record with their photo, or without the field at all when photos could not be read ([photos] null), so no removal is published. */
fun withPhoto(fields: Map<String, Any?>, photos: Map<String, String>?, lookupKey: String?): Map<String, Any?> =
    if (photos == null) fields else fields + ("photo" to lookupKey?.let { photos[it] })
