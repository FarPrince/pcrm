@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package dev.pcrm.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.lifecycleScope
import dev.pcrm.AppViewModel
import dev.pcrm.ui.Connected
import dev.pcrm.ui.PcrmTheme
import dev.pcrm.ui.SectionTitle
import dev.pcrm.ui.SegRow
import dev.pcrm.ui.TierChip
import dev.pcrm.ui.cadenceLabel
import kotlinx.coroutines.launch

/**
 * Settings for each widget: its background, plus the tiers for Reach out (several tiers, people per tier)
 * and Tier queue (one tier). Shown when the widget is added, when an empty Reach out widget is tapped and from the
 * home screen's widget settings.
 */
class WidgetConfigActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        setResult(RESULT_CANCELED, result)
        val kind = AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)?.let { WidgetKind.of(it.provider.className) }
        if (kind == null) {
            finish()
            return
        }
        val reachOut = kind == WidgetKind.REACH
        val tiered = reachOut || kind == WidgetKind.TIER
        val glanceId = GlanceAppWidgetManager(this).getGlanceIdBy(widgetId)

        var chosen by mutableStateOf(emptySet<String>())
        var single by mutableStateOf<String?>(null)
        var count by mutableIntStateOf(5)
        var background by mutableStateOf(Background.SOLID)
        var loaded by mutableStateOf(false)
        lifecycleScope.launch {
            val prefs: Preferences = getAppWidgetState(this@WidgetConfigActivity, PreferencesGlanceStateDefinition, glanceId)
            chosen = prefs[Widgets.TIERS].orEmpty()
            single = prefs[Widgets.TIER]
            count = prefs[Widgets.COUNT] ?: 5
            background = Background.of(prefs[Widgets.BACKGROUND])
            loaded = true
        }

        fun save(allTiers: List<String>) = lifecycleScope.launch {
            updateAppWidgetState(this@WidgetConfigActivity, glanceId) { p ->
                p[Widgets.BACKGROUND] = background.name
                if (reachOut) {
                    // Every tier ticked is stored as "all", so tiers added later show up too.
                    p[Widgets.TIERS] = if (chosen.containsAll(allTiers)) emptySet() else chosen
                    p[Widgets.COUNT] = count
                } else if (tiered) {
                    single?.let { p[Widgets.TIER] = it }
                }
            }
            redraw(this@WidgetConfigActivity, glanceId, kind)
            setResult(RESULT_OK, result)
            finish()
        }

        setContent {
            PcrmTheme {
                val tiers by vm.tiers.collectAsState()
                // With nothing stored yet, Reach out starts with every tier ticked and Tier queue with the first.
                LaunchedEffect(loaded, tiers) {
                    if (loaded && tiers.isNotEmpty()) {
                        if (chosen.isEmpty()) chosen = tiers.map { it.uid }.toSet()
                        if (single == null || tiers.none { it.uid == single }) single = tiers.first().uid
                    }
                }
                Scaffold(topBar = { TopAppBar(title = { Text(kind.title) }) }) { pad ->
                    Column(
                        Modifier
                            .padding(pad)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 24.dp),
                    ) {
                        SectionTitle("Background")
                        Connected(Background.entries.map { it.label }, background.ordinal, { background = Background.entries[it] })
                        Text(
                            when (background) {
                                Background.SOLID -> "The theme colour, as the other widgets on your home screen."
                                Background.BLURRED -> "The theme colour, see-through. Android does not let widgets blur the wallpaper itself."
                                Background.CLEAR -> "No background: the content sits on your wallpaper."
                            },
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp),
                        )
                        if (tiered) SectionTitle(if (reachOut) "Tiers to show" else "Tier to show")
                        if (tiered && tiers.isEmpty()) Text("No tiers yet. Create one in the app first.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (tiered) tiers.forEachIndexed { i, t ->
                            SegRow(
                                index = i, count = tiers.size,
                                onClick = {
                                    if (reachOut) chosen = if (t.uid in chosen) chosen - t.uid else chosen + t.uid
                                    else single = t.uid
                                },
                                leading = {
                                    if (reachOut) Checkbox(checked = t.uid in chosen, onCheckedChange = null)
                                    else RadioButton(selected = t.uid == single, onClick = null)
                                },
                                headline = t.name,
                                trailing = { TierChip(t.copy(name = cadenceLabel(t.cadenceDays))) },
                            )
                        }
                        if (reachOut) {
                            SectionTitle("People per tier")
                            Connected((1..5).map { it.toString() }, count - 1, { count = it + 1 })
                            Text(
                                "People appear in queue order, so the first one is who you have gone longest without contacting. " +
                                    "Tapping a person opens a quick log sheet. Smaller widget sizes show fewer people.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp),
                            )
                        } else {
                            Spacer(Modifier.height(16.dp))
                        }
                        Button(shapes = ButtonDefaults.shapes(), 
                            onClick = { save(tiers.map { it.uid }) },
                            enabled = loaded && (!tiered || tiers.isNotEmpty()) && (!reachOut || chosen.isNotEmpty()),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp),
                        ) { Text("Save", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }
}
