package dev.pcrm

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.pcrm.data.Repo
import dev.pcrm.ui.PcrmRoot
import dev.pcrm.ui.PcrmTheme
import dev.pcrm.widget.Widgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class PcrmApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Whenever stored data changes, wherever from, the home screen widgets are redrawn.
        // So do the launcher shortcuts, when who is most overdue changes.
        Repo.get(this).onDataChanged = {
            Widgets.updateAll(this)
            runCatching { dev.pcrm.notif.Shortcuts.update(this) }
        }
        // After an app update or restart the launcher shows placeholders until each widget is drawn again.
        CoroutineScope(Dispatchers.Default).launch {
            runCatching { Widgets.updateAll(this@PcrmApp) }
            runCatching { dev.pcrm.notif.Shortcuts.update(this@PcrmApp) }
            // The testing feature log is gone; delete what it left on the phone.
            runCatching { java.io.File(filesDir, "feature-log.txt").delete(); deleteSharedPreferences("pcrm_feature_log") }
        }
        // Calls and SMS are read in the background from here on.
        dev.pcrm.notif.ImportJob.schedule(this)
    }
}

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private var locked by mutableStateOf(false)
    private var prompting = false
    private var leftAt = 0L
    private var firstStart = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A rotation, or reopening from Recents, hands back the launch intent: it was already handled.
        if (savedInstanceState == null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) handle(intent)
        setContent {
            PcrmTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (locked) LockScreen { unlock() } else PcrmRoot(vm)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** Widgets open the app on a person's page or on a tab. */
    private fun handle(intent: Intent?) {
        val person = intent?.getLongExtra(EXTRA_PERSON, 0) ?: 0
        val tab = intent?.getIntExtra(EXTRA_TAB, -1) ?: -1
        if (person > 0) {
            while (vm.stack.size > 1) vm.back()
            vm.open(Screen.Contact(person))
        } else if (tab in 0..3) {
            while (vm.stack.size > 1) vm.back()
            vm.tab = tab
        }
    }

    override fun onStart() {
        super.onStart()
        // Lock on first open and after a minute away. Without a screen lock on the phone there is nothing to lock with.
        val away = SystemClock.elapsedRealtime() - leftAt > RELOCK_MS
        val secure = getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
        if (vm.settings.lock.value && secure && (firstStart || away)) locked = true
        firstStart = false
        if (locked) unlock()
    }

    override fun onStop() {
        super.onStop()
        if (!locked) leftAt = SystemClock.elapsedRealtime()
    }

    override fun onResume() {
        super.onResume()
        vm.onResume()
    }

    private fun unlock() {
        if (prompting) return
        prompting = true
        try {
            val prompt = BiometricPrompt.Builder(this)
                .setTitle("Unlock PCRM")
                .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL)
                .build()
            prompt.authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    prompting = false
                    locked = false
                    leftAt = SystemClock.elapsedRealtime()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    prompting = false // stays locked; the Unlock button asks again
                }
            })
        } catch (e: Exception) {
            // If the phone cannot show its unlock prompt at all, opening the app beats locking you out of your own data.
            prompting = false
            locked = false
            Toast.makeText(this, "App lock is unavailable on this phone: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        const val EXTRA_PERSON = "person"
        const val EXTRA_TAB = "tab"
        /** The bottom tabs, in order; widgets, notifications and the tile open them by these. */
        const val TAB_HOME = 0
        const val TAB_RECENT = 1
        const val TAB_TIERS = 2
        const val TAB_PEOPLE = 3
        private const val RELOCK_MS = 60_000L

        /** Opens the app at a person or a tab. The data only keeps each caller's intent distinct. */
        fun openIntent(ctx: Context, personId: Long? = null, tab: Int? = null): Intent =
            Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
                .setData(Uri.parse("pcrm://open/${personId ?: 0}/${tab ?: -1}"))
                .apply {
                    if (personId != null) putExtra(EXTRA_PERSON, personId)
                    if (tab != null) putExtra(EXTRA_TAB, tab)
                }
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}

@androidx.compose.runtime.Composable
private fun LockScreen(onUnlock: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("PCRM is locked", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Use your fingerprint, face or screen lock.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(shapes = ButtonDefaults.shapes(), onClick = onUnlock) { Text("Unlock") }
    }
}
