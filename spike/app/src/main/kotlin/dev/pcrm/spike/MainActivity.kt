package dev.pcrm.spike

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject

class MainActivity : ComponentActivity() {

    private var listenerOn by mutableStateOf(false)
    private var installed by mutableStateOf("")
    private var awaitingVerdict by mutableStateOf<String?>(null)

    /** Saves the Nano results as a text file wherever the user picks (e.g. Downloads), to send on separately. */
    private var saveEverything = false
    private val saveNanoLog = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) runCatching {
            contentResolver.openOutputStream(uri)!!.use { it.write(NanoProbe.report(this, saveEverything).toByteArray()) }
            android.widget.Toast.makeText(this, "Saved", android.widget.Toast.LENGTH_SHORT).show()
        }.onFailure { android.widget.Toast.makeText(this, "Could not save: ${it.message}", android.widget.Toast.LENGTH_LONG).show() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        SpikeLog.init(this)
        setContent {
            val ctx = LocalContext.current
            val scheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.fillMaxSize()) { Screen() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        listenerOn = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.contains(packageName) == true
        installed = listOf(
            "WhatsApp" to "com.whatsapp",
            "WhatsApp Business" to "com.whatsapp.w4b",
            "Instagram" to "com.instagram.android",
        ).joinToString("\n") { (name, pkg) ->
            val v = runCatching { packageManager.getPackageInfo(pkg, 0).versionName }.getOrNull()
            if (v != null) "$name: installed, version $v" else "$name: not installed"
        }
    }

    private fun askNotifications() {
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    /** Fires a link and records whether Android found something to open it. The number or username is not logged. */
    private fun tryOpen(label: String, uri: String, pkg: String?) {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (pkg != null) i.setPackage(pkg)
        val resolved = i.resolveActivity(packageManager)?.flattenToShortString()
        val launched = try {
            startActivity(i)
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
        SpikeLog.add(
            JSONObject().put("event", "link_test").put("label", label).p("package", pkg)
                .p("resolvedTo", resolved).put("launched", launched),
            "LINK $label · resolves to ${resolved ?: "nothing"} · ${if (launched) "launched" else "NOT launched"}"
        )
        awaitingVerdict = if (launched) label else null
    }

    private fun verdict(v: String) {
        val label = awaitingVerdict ?: return
        SpikeLog.add(
            JSONObject().put("event", "link_verdict").put("label", label).put("verdict", v),
            "VERDICT $label · $v"
        )
        awaitingVerdict = null
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Screen() {
        var phone by rememberSaveable { mutableStateOf("") }
        var user by rememberSaveable { mutableStateOf("") }
        val digits = phone.filter { it.isDigit() }
        val handle = user.trim().removePrefix("@")
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        var nanoResult by rememberSaveable { mutableStateOf("Not run yet.") }
        var nanoBusy by rememberSaveable { mutableStateOf(false) }

        Column(
            Modifier
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("PCRM Spike", style = MaterialTheme.typography.headlineMedium)

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("1. Notification access", style = MaterialTheme.typography.titleMedium)
                    Text(if (listenerOn) "On. Incoming WhatsApp and Instagram notifications are being recorded." else "Off. Turn it on for PCRM Spike.")
                    Button(onClick = { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                        Text("Open notification access")
                    }
                    Text(installed, style = MaterialTheme.typography.bodySmall)
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("2. WhatsApp chat links", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = phone, onValueChange = { phone = it },
                        label = { Text("Phone number with country code") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(enabled = digits.isNotEmpty(), onClick = { tryOpen("wa.me, any app", "https://wa.me/$digits", null) }) { Text("wa.me") }
                        FilledTonalButton(enabled = digits.isNotEmpty(), onClick = { tryOpen("wa.me, WhatsApp only", "https://wa.me/$digits", "com.whatsapp") }) { Text("wa.me → WhatsApp") }
                        FilledTonalButton(enabled = digits.isNotEmpty(), onClick = { tryOpen("whatsapp://send", "whatsapp://send?phone=$digits", null) }) { Text("whatsapp://") }
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("3. Instagram chat links", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = user, onValueChange = { user = it },
                        label = { Text("Instagram username") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(enabled = handle.isNotEmpty(), onClick = { tryOpen("ig.me/m, any app", "https://ig.me/m/$handle", null) }) { Text("ig.me/m") }
                        FilledTonalButton(enabled = handle.isNotEmpty(), onClick = { tryOpen("ig.me/m, Instagram only", "https://ig.me/m/$handle", "com.instagram.android") }) { Text("ig.me/m → Instagram") }
                        FilledTonalButton(enabled = handle.isNotEmpty(), onClick = { tryOpen("instagram.com/_u profile", "https://www.instagram.com/_u/$handle", "com.instagram.android") }) { Text("Profile") }
                        FilledTonalButton(enabled = handle.isNotEmpty(), onClick = { tryOpen("instagram://user", "instagram://user?username=$handle", null) }) { Text("instagram://") }
                    }
                }
            }

            awaitingVerdict?.let { label ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Where did \"$label\" take you?", style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { verdict("right chat") }) { Text("The right chat") }
                            OutlinedButton(onClick = { verdict("app, wrong screen") }) { Text("App, wrong screen") }
                            OutlinedButton(onClick = { verdict("browser") }) { Text("Browser") }
                            OutlinedButton(onClick = { verdict("nothing or error") }) { Text("Nothing / error") }
                        }
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("5. Gemini Nano", style = MaterialTheme.typography.titleMedium)
                    Text("Asks the phone whether this app may use Gemini Nano, then sends two made-up sentences. Nothing of yours is sent.", style = MaterialTheme.typography.bodySmall)
                    Text(nanoResult, style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !nanoBusy, onClick = {
                            nanoBusy = true; nanoResult = "Running…"
                            scope.launch { nanoResult = NanoProbe.run("open"); nanoBusy = false }
                        }) { Text("Test now") }
                        FilledTonalButton(enabled = !nanoBusy, onClick = {
                            nanoBusy = true; nanoResult = "Asking the phone…"
                            scope.launch { nanoResult = NanoProbe.inventory(ctx); nanoBusy = false }
                        }) { Text("Check models") }
                        FilledTonalButton(onClick = {
                            askNotifications(); NanoProbe.scheduleBackground(ctx, 20_000)
                            nanoResult = "Go to the home screen. A notification shows the result in about 20 s."
                        }) { Text("Test in background") }
                        OutlinedButton(onClick = {
                            askNotifications(); NanoProbe.scheduleBackground(ctx, 120_000)
                            nanoResult = "Lock the phone. A notification shows the result in about 2 min."
                        }) { Text("…with screen off") }
                        FilledTonalButton(enabled = !nanoBusy, onClick = {
                            nanoBusy = true; nanoResult = "Starting download…"
                            scope.launch { nanoResult = NanoProbe.download { nanoResult = it }; nanoBusy = false }
                        }) { Text("Download model") }
                        Button(onClick = { saveEverything = false; saveNanoLog.launch("pcrm-nano-log.txt") }) { Text("Save log file") }
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("4. Log (${SpikeLog.entries.size})", style = MaterialTheme.typography.titleMedium)
                    Text("Names, ids and times are recorded. Message text is not.", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { saveEverything = true; saveNanoLog.launch("pcrm-spike-full-log.txt") }) { Text("Save full log") }
                        OutlinedButton(onClick = { SpikeLog.clear() }) { Text("Clear log") }
                    }
                    SpikeLog.entries.take(60).forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}
