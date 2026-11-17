package dev.pcrm.spike

import android.content.Context
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Append-only log of what the spike observes. One JSON object per line in
 * files/spike.jsonl (app-private; pull with `adb shell run-as dev.pcrm.spike cat files/spike.jsonl`).
 * Message text is never written, only its length and shape.
 */
object SpikeLog {
    const val TAG = "PCRMSpike"

    /** One-line summaries for the on-screen list, newest first. */
    val entries = mutableStateListOf<String>()

    private var file: File? = null
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun init(ctx: Context) {
        if (file != null) return
        val f = File(ctx.applicationContext.filesDir, "spike.jsonl")
        file = f
        if (f.exists()) {
            f.readLines().takeLast(200).forEach { line ->
                val s = runCatching { JSONObject(line).optString("_summary") }.getOrNull()
                if (!s.isNullOrEmpty()) entries.add(0, s)
            }
        }
    }

    @Synchronized
    fun add(o: JSONObject, summary: String) {
        val now = System.currentTimeMillis()
        val line = clock.format(Date(now)) + "  " + summary
        o.put("ts", now)
        o.put("_summary", line)
        runCatching { file?.appendText(o.toString() + "\n") }
            .onFailure { Log.w(TAG, "write failed", it) }
        Log.i(TAG, line)
        entries.add(0, line)
        while (entries.size > 200) entries.removeAt(entries.lastIndex)
    }

    @Synchronized
    fun clear() {
        file?.delete()
        entries.clear()
    }
}

fun JSONObject.p(key: String, value: Any?): JSONObject = put(key, value ?: JSONObject.NULL)
