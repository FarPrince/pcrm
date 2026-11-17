package dev.pcrm.spike

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.app.Notification
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerationConfig
import com.google.mlkit.genai.prompt.ModelConfig
import com.google.mlkit.genai.prompt.ModelPreference
import com.google.mlkit.genai.prompt.ModelReleaseStage
import com.google.mlkit.genai.summarization.Summarization
import com.google.mlkit.genai.summarization.SummarizerOptions
import com.google.mlkit.genai.proofreading.Proofreading
import com.google.mlkit.genai.proofreading.ProofreaderOptions
import com.google.mlkit.genai.rewriting.Rewriting
import com.google.mlkit.genai.rewriting.RewriterOptions
import com.google.mlkit.genai.imagedescription.ImageDescription
import com.google.mlkit.genai.imagedescription.ImageDescriberOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.speechRecognizerOptions
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/**
 * Checks whether this app may use the Gemini Nano that is already on the phone, and whether it works
 * while the app is not on screen. Only made-up example sentences are sent to the model.
 */
object NanoProbe {
    /** Made-up input, shaped like what PCRM would send: a typed log phrase and a spoken after-call note. */
    private val PROMPTS = listOf(
        "phrase" to """Turn this into one line of JSON with keys action (call, text, meet or reply), person and when: "called Hana yesterday around 7"""",
        "note" to """Split this note about a friend into JSON with keys note, next_time and date (or null): "she's moving to Osaka in March, ask about the new job"""",
    )

    private fun statusName(s: Int) = when (s) {
        FeatureStatus.AVAILABLE -> "AVAILABLE"
        FeatureStatus.DOWNLOADABLE -> "DOWNLOADABLE"
        FeatureStatus.DOWNLOADING -> "DOWNLOADING"
        FeatureStatus.UNAVAILABLE -> "UNAVAILABLE"
        else -> "status $s"
    }

    private fun errorName(c: Int) = when (c) {
        GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> "BACKGROUND_USE_BLOCKED"
        GenAiException.ErrorCode.NOT_AVAILABLE -> "NOT_AVAILABLE"
        GenAiException.ErrorCode.NOT_SUPPORTED -> "NOT_SUPPORTED"
        GenAiException.ErrorCode.BUSY -> "BUSY"
        GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> "BATTERY_QUOTA_EXCEEDED"
        GenAiException.ErrorCode.AICORE_INCOMPATIBLE -> "AICORE_INCOMPATIBLE"
        GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE -> "NEEDS_SYSTEM_UPDATE"
        else -> "error $c"
    }

    private fun describe(e: Throwable): String {
        val ge = generateSequence(e) { it.cause }.filterIsInstance<GenAiException>().firstOrNull()
        return if (ge != null) "${errorName(ge.errorCode)} (${ge.message?.take(120)})"
        else "${e.javaClass.simpleName}: ${e.message?.take(160)}"
    }

    private fun log(where: String, step: String, ok: Boolean, detail: String) {
        SpikeLog.add(
            JSONObject().put("event", "nano").put("where", where).put("step", step).put("ok", ok).put("detail", detail),
            "NANO [$where] $step · ${if (ok) "ok" else "FAILED"} · $detail"
        )
    }

    /** Runs the checks; returns a one-line outcome. [where] is "open" or "background". */
    suspend fun run(where: String): String {
        // Use the first model variant the phone already has; the default one first.
        var model: com.google.mlkit.genai.prompt.GenerativeModel? = null
        var lastStatus = "no variant answered"
        for ((label, cfg) in VARIANTS) {
            val m = runCatching { client(cfg) }.getOrElse { log(where, "client $label", false, describe(it)); continue }
            val st = runCatching { withTimeout(30_000) { m.checkStatus() } }.getOrElse {
                log(where, "status $label", false, describe(it)); runCatching { m.close() }; continue
            }
            log(where, "status $label", st == FeatureStatus.AVAILABLE, statusName(st))
            lastStatus = statusName(st)
            if (st == FeatureStatus.AVAILABLE) { model = m; break }
            runCatching { m.close() }
        }
        if (model == null) return "No model variant is downloaded ($lastStatus)"
        try {

            runCatching { model.getBaseModelName() }.onSuccess { log(where, "model", true, it) }
            runCatching { model.getTokenLimit() }.onSuccess { log(where, "token limit", true, "$it") }

            var outcome = "Generated"
            for ((name, prompt) in PROMPTS) {
                val t0 = System.currentTimeMillis()
                runCatching { withTimeout(60_000) { model.generateContent(prompt) } }
                    .onSuccess { r ->
                        val text = r.candidates.firstOrNull()?.text.orEmpty().replace("\n", " ")
                        log(where, "generate $name", true, "${System.currentTimeMillis() - t0} ms · ${text.take(220)}")
                    }
                    .onFailure {
                        log(where, "generate $name", false, "${System.currentTimeMillis() - t0} ms · ${describe(it)}")
                        outcome = "Generate failed: ${describe(it)}"
                    }
            }
            return outcome
        } finally {
            runCatching { model.close() }
        }
    }

    /** Plain-text report: phone details and the Nano lines of the log only (no notification or link entries). */
    fun report(ctx: Context, everything: Boolean = false): String {
        fun ver(pkg: String) = runCatching {
            val i = ctx.packageManager.getPackageInfo(pkg, 0); "${i.versionName} (${i.longVersionCode})"
        }.getOrDefault("not found")
        val f = java.io.File(ctx.filesDir, "spike.jsonl")
        val lines = if (f.exists()) f.readLines().mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
            .filter { everything || it.optString("event").startsWith("nano") }
            .map { if (everything) it.toString() else it.optString("_summary") } else emptyList()
        return buildString {
            appendLine(if (everything) "PCRM spike, full log (one JSON object per line)" else "PCRM Gemini Nano test")
            appendLine("Saved: ${java.util.Date()}")
            appendLine("Phone: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} (${android.os.Build.DEVICE})")
            appendLine("Android: ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT}), build ${android.os.Build.DISPLAY}")
            appendLine("Security patch: ${android.os.Build.VERSION.SECURITY_PATCH}")
            appendLine("AICore: ${ver("com.google.android.aicore")}")
            appendLine("Private Compute Services: ${ver("com.google.android.as.oss")}")
            appendLine("Play services: ${ver("com.google.android.gms")}")
            appendLine()
            if (lines.isEmpty()) appendLine("No Nano tests have been run yet.") else lines.forEach { appendLine(it) }
        }
    }

    /** The four Prompt API model variants: default (fast/stable) first. */
    private val VARIANTS = listOf(
        "default" to null,
        "full" to (ModelPreference.FULL to ModelReleaseStage.STABLE),
        "fast preview" to (ModelPreference.FAST to ModelReleaseStage.PREVIEW),
        "full preview" to (ModelPreference.FULL to ModelReleaseStage.PREVIEW),
    )

    private fun client(cfg: Pair<Int, Int>?) = if (cfg == null) Generation.getClient() else Generation.getClient(
        GenerationConfig.Builder().apply {
            modelConfig = ModelConfig.builder().apply { preference = cfg.first; releaseStage = cfg.second }.build()
        }.build()
    )

    private suspend fun <T> ListenableFuture<T>.wait(): T = withContext(Dispatchers.IO) { get(30, TimeUnit.SECONDS) }

    /**
     * Asks AICore, without downloading or running anything, which on-device models this app could use:
     * the four Prompt API variants and the single-task features. Returns one line per model.
     */
    suspend fun inventory(ctx: Context): String {
        val out = mutableListOf<String>()
        suspend fun entry(name: String, status: suspend () -> Int, modelName: (suspend () -> String)?) {
            val line = runCatching {
                val st = status()
                val base = if (modelName != null) runCatching { modelName() }.getOrNull() else null
                statusName(st) + (base?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
            }.getOrElse { "error · ${describe(it)}" }
            log("open", "model $name", line.startsWith("AVAILABLE"), line)
            out += "$name: $line"
        }
        for ((label, cfg) in VARIANTS) {
            val m = runCatching { client(cfg) }.getOrNull()
            if (m == null) { out += "prompt $label: no client"; continue }
            entry("prompt $label", { withTimeout(30_000) { m.checkStatus() } }, { withTimeout(15_000) { m.getBaseModelName() } })
            runCatching { m.close() }
        }
        runCatching {
            val c = Summarization.getClient(SummarizerOptions.builder(ctx).setInputType(SummarizerOptions.InputType.CONVERSATION)
                .setOutputType(SummarizerOptions.OutputType.ONE_BULLET).setLanguage(SummarizerOptions.Language.ENGLISH).build())
            entry("summarize", { c.checkFeatureStatus().wait() }, { c.getBaseModelName().wait() }); c.close()
        }.onFailure { out += "summarize: ${describe(it)}" }
        runCatching {
            val c = Proofreading.getClient(ProofreaderOptions.builder(ctx).setInputType(ProofreaderOptions.InputType.KEYBOARD)
                .setLanguage(ProofreaderOptions.Language.ENGLISH).build())
            entry("proofread", { c.checkFeatureStatus().wait() }, { c.getBaseModelName().wait() }); c.close()
        }.onFailure { out += "proofread: ${describe(it)}" }
        runCatching {
            val c = Rewriting.getClient(RewriterOptions.builder(ctx).setOutputType(RewriterOptions.OutputType.REPHRASE)
                .setLanguage(RewriterOptions.Language.ENGLISH).build())
            entry("rewrite", { c.checkFeatureStatus().wait() }, { c.getBaseModelName().wait() }); c.close()
        }.onFailure { out += "rewrite: ${describe(it)}" }
        runCatching {
            val c = ImageDescription.getClient(ImageDescriberOptions.builder(ctx).build())
            entry("image description", { c.checkFeatureStatus().wait() }, { c.getBaseModelName().wait() }); c.close()
        }.onFailure { out += "image description: ${describe(it)}" }
        for ((label, mode) in listOf("basic" to SpeechRecognizerOptions.Mode.MODE_BASIC, "advanced" to SpeechRecognizerOptions.Mode.MODE_ADVANCED)) {
            runCatching {
                val c = SpeechRecognition.getClient(speechRecognizerOptions { locale = java.util.Locale.US; preferredMode = mode })
                entry("speech $label", { withTimeout(30_000) { c.checkStatus() } }, null); c.close()
            }.onFailure { out += "speech $label: ${describe(it)}" }
        }
        return out.joinToString("\n")
    }

    /** Asks AICore to fetch the model this app would use. Reports progress through [onUpdate]. */
    suspend fun download(onUpdate: (String) -> Unit): String {
        val model = runCatching { Generation.getClient() }.getOrElse { return "No client: ${describe(it)}" }
        try {
            val before = runCatching { model.checkStatus() }.getOrNull()
            log("open", "download", true, "starting, status was ${before?.let { statusName(it) }}")
            var total = 0L
            var result = "Download ended without a result"
            model.download().collect { st ->
                when (st) {
                    is DownloadStatus.DownloadStarted -> { total = st.bytesToDownload; log("open", "download", true, "started · ${total / 1_000_000} MB"); onUpdate("Downloading ${total / 1_000_000} MB…") }
                    is DownloadStatus.DownloadProgress -> onUpdate("Downloaded ${st.totalBytesDownloaded / 1_000_000} of ${total / 1_000_000} MB…")
                    is DownloadStatus.DownloadCompleted -> { result = "Downloaded. Press Test now."; log("open", "download", true, "completed") }
                    is DownloadStatus.DownloadFailed -> { result = "Download failed: ${describe(st.e)}"; log("open", "download", false, describe(st.e)) }
                }
            }
            return result
        } catch (e: Throwable) {
            log("open", "download", false, describe(e)); return "Download failed: ${describe(e)}"
        } finally {
            runCatching { model.close() }
        }
    }

    private const val JOB = 77

    /** Runs the checks from a background job a little later, while the user is on the home screen. */
    fun scheduleBackground(ctx: Context, delayMs: Long) {
        val info = JobInfo.Builder(JOB, ComponentName(ctx, NanoJob::class.java))
            .setMinimumLatency(delayMs).setOverrideDeadline(delayMs + 30_000).build()
        ctx.getSystemService(JobScheduler::class.java).schedule(info)
        SpikeLog.add(JSONObject().put("event", "nano_scheduled").put("delayMs", delayMs),
            "NANO background test set for ${delayMs / 1000} s from now. Go to the home screen.")
    }

    fun notify(ctx: Context, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("nano", "Nano test", NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(77, Notification.Builder(ctx, "nano")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Nano background test")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .build())
    }
}

class NanoJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        SpikeLog.init(this)
        scope.launch {
            val outcome = runCatching { NanoProbe.run("background") }.getOrElse { "Crashed: ${it.message}" }
            NanoProbe.notify(this@NanoJob, outcome)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false
}
