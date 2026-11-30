package dev.pcrm.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalGlanceId
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.pcrm.LogActivity
import dev.pcrm.MainActivity
import dev.pcrm.R
import dev.pcrm.data.Channel
import dev.pcrm.data.PendingItem
import dev.pcrm.data.PendingKind
import dev.pcrm.data.Person
import dev.pcrm.data.Repo
import dev.pcrm.data.Tier
import dev.pcrm.data.daysLate
import dev.pcrm.data.queueOrder
import dev.pcrm.ui.age
import dev.pcrm.ui.cadenceLabel
import dev.pcrm.ui.firstName
import dev.pcrm.ui.initials
import dev.pcrm.ui.pendingDetail
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/** Everything the widgets draw from, read from the same database as the app. */
class WidgetData(
    val tiers: List<Tier>,
    val people: List<Person>,
    val pending: List<PendingItem>,
    /** First phone number per person, for the call button. */
    val numbers: Map<Long, String>,
    val now: Long,
) {
    fun tier(p: Person): Tier? = tiers.firstOrNull { it.id == p.tierId }
    fun queue(t: Tier): List<Person> = queueOrder(people.filter { it.tierId == t.id }, now)
}

object Widgets {
    val TIER = stringPreferencesKey("tier")
    val TIERS = stringSetPreferencesKey("tiers")
    val COUNT = intPreferencesKey("count")
    /** A [Background] name; nothing stored means solid. */
    val BACKGROUND = stringPreferencesKey("background")

    /**
     * Bumped when a widget's settings are saved. A running widget does not re-read its stored settings
     * on update(), so each one watches this and reads them again itself.
     */
    internal val settingsSaved = MutableStateFlow(0)

    suspend fun updateAll(ctx: Context) {
        PendingWidget().updateAll(ctx)
        TierQueueWidget().updateAll(ctx)
        QuickLogWidget().updateAll(ctx)
        ReachOutWidget().updateAll(ctx)
    }

    /** Emits again whenever the data changes, and once a minute so "5m ago" keeps moving. */
    fun data(ctx: Context): Flow<WidgetData> {
        val repo = Repo.get(ctx)
        val dao = repo.dao
        val minute = flow {
            while (true) {
                emit(System.currentTimeMillis())
                delay(60_000)
            }
        }
        val numbers = dao.phones().map { phones ->
            HashMap<Long, String>().apply { phones.forEach { putIfAbsent(it.personId, it.number) } }
        }
        return combine(dao.people(), dao.tiers(), repo.pending(minute), numbers) { people, tiers, pending, numbers ->
            WidgetData(tiers, people, pending, numbers, System.currentTimeMillis())
        }
    }
}

/** What each widget draws behind its content, chosen in its settings. */
enum class Background(val label: String) {
    SOLID("Solid"),
    // Widgets cannot blur the wallpaper behind them, so this is the same colour, see-through.
    BLURRED("Blurred"),
    CLEAR("Clear");

    companion object {
        fun of(name: String?): Background = entries.firstOrNull { it.name == name } ?: SOLID
    }
}

// ---- Shared pieces ----

private typealias Colors = Pair<ColorProvider, ColorProvider>

@Composable
private fun tierColors(index: Int?): Colors {
    val c = GlanceTheme.colors
    if (index != null && dev.pcrm.data.isCustomColor(index)) {
        val (dayBg, dayFg) = dev.pcrm.data.customTierTones(index, dark = false)
        val (nightBg, nightFg) = dev.pcrm.data.customTierTones(index, dark = true)
        return androidx.glance.color.ColorProvider(day = androidx.compose.ui.graphics.Color(dayBg), night = androidx.compose.ui.graphics.Color(nightBg)) to
            androidx.glance.color.ColorProvider(day = androidx.compose.ui.graphics.Color(dayFg), night = androidx.compose.ui.graphics.Color(nightFg))
    }
    return when (index) {
        0 -> c.primaryContainer to c.onPrimaryContainer
        1 -> c.tertiaryContainer to c.onTertiaryContainer
        2 -> c.secondaryContainer to c.onSecondaryContainer
        4 -> c.errorContainer to c.onErrorContainer
        else -> c.surfaceVariant to c.onSurfaceVariant
    }
}

@Composable
private fun text(size: Int, bold: Boolean = false, color: ColorProvider = GlanceTheme.colors.onSurface, center: Boolean = false) =
    TextStyle(
        color = color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        textAlign = if (center) TextAlign.Center else TextAlign.Start,
    )

/** Initials avatar; the person who is next in a queue gets the squarer shape. */
@Composable
private fun Avatar(name: String, color: Int?, size: Dp, next: Boolean = false) {
    val (bg, fg) = tierColors(color)
    Box(
        GlanceModifier.size(size).background(bg).cornerRadius(if (next) size * 0.3f else size / 2),
        contentAlignment = Alignment.Center,
    ) {
        // Someone saved with only a number has no initials: a person shape, as in the app.
        if (dev.pcrm.data.isNumberName(name)) Image(ImageProvider(R.drawable.ic_w_person), null, GlanceModifier.size(size * 0.5f), colorFilter = ColorFilter.tint(fg))
        else Text(initials(name), style = text((size.value * 0.36f).toInt(), bold = true, color = fg), maxLines = 1)
    }
}

@Composable
private fun Chip(label: String, color: Int?, modifier: GlanceModifier = GlanceModifier) {
    val (bg, fg) = tierColors(color)
    Box(modifier.background(bg).cornerRadius(8.dp).padding(horizontal = 8.dp, vertical = 3.dp), contentAlignment = Alignment.Center) {
        Text(label, style = text(12, bold = true, color = fg), maxLines = 1)
    }
}

@Composable
private fun IconButton(icon: Int, description: String, action: Action, size: Dp = 36.dp, filled: Boolean = true) {
    val c = GlanceTheme.colors
    Box(
        GlanceModifier.size(size).cornerRadius(size / 2).background(if (filled) c.primary else c.secondaryContainer).clickable(action),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            ImageProvider(icon), contentDescription = description, modifier = GlanceModifier.size(size * 0.5f),
            colorFilter = ColorFilter.tint(if (filled) c.onPrimary else c.onSecondaryContainer),
        )
    }
}

@Composable
private fun background(): Background = Background.of(LocalSettings.current[Widgets.BACKGROUND])

/**
 * Widget background with the rounded corners and padding every widget shares. [solid] and [frosted]
 * are the colours for the Solid and Blurred backgrounds; Clear draws none.
 */
@Composable
private fun Frame(
    modifier: GlanceModifier = GlanceModifier,
    solid: ColorProvider = GlanceTheme.colors.widgetBackground,
    frosted: ColorProvider = ColorProvider(R.color.widget_frosted),
    padding: Dp = 12.dp,
    content: @Composable () -> Unit,
) {
    val box = when (background()) {
        Background.SOLID -> modifier.fillMaxSize().background(solid)
        Background.BLURRED -> modifier.fillMaxSize().background(frosted)
        // Transparent rather than no background: the home screen reuses the widget's views on an update,
        // and a view with no background set keeps the one it had.
        Background.CLEAR -> modifier.fillMaxSize().background(ColorProvider(androidx.compose.ui.graphics.Color.Transparent))
    }
    Box(box.cornerRadius(24.dp).padding(padding)) { content() }
}

/** "16d late", "never" or "5d": how long since you contacted them, and whether that is past the cadence. */
private fun lastLabel(p: Person, tier: Tier?, now: Long): Pair<String, Boolean> {
    val late = daysLate(p, tier, now)
    return when {
        now < p.pausedUntil -> "paused" to false
        late > 0 -> (if (late >= 21) "${late / 7}w late" else "${late}d late") to true
        p.lastContactAt == null -> "never" to (late != 0)
        else -> age(p.lastContactAt, now) to false
    }
}

@Composable
private fun LastText(p: Person, tier: Tier?, now: Long, size: Int = 12, center: Boolean = false, modifier: GlanceModifier = GlanceModifier) {
    val (label, late) = lastLabel(p, tier, now)
    Text(
        label, maxLines = 1, modifier = modifier,
        style = text(size, bold = late, color = if (late) GlanceTheme.colors.error else GlanceTheme.colors.onSurfaceVariant, center = center),
    )
}

private fun openApp(ctx: Context, personId: Long? = null, tab: Int? = null): Action =
    actionStartActivity(
        Intent(ctx, MainActivity::class.java)
            .setData(Uri.parse("pcrm://open/${personId ?: 0}/${tab ?: -1}")) // only makes each button's intent distinct
            .apply {
                if (personId != null) putExtra(MainActivity.EXTRA_PERSON, personId)
                if (tab != null) putExtra(MainActivity.EXTRA_TAB, tab)
            }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    )

private fun openLog(ctx: Context, personId: Long?, go: Channel? = null): Action =
    actionStartActivity(LogActivity.intent(ctx, personId, go))

/** A person in a queue, as a small column: avatar, optionally the first name, and the last contact. */
@Composable
private fun PersonCell(ctx: Context, p: Person, tier: Tier, now: Long, next: Boolean, avatar: Dp, name: Boolean, modifier: GlanceModifier) {
    Column(
        modifier.clickable(openLog(ctx, p.id)),
        horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(p.name, tier.color, avatar, next)
        if (name) Text(firstName(p.name), style = text(12, bold = true, center = true), maxLines = 1)
        LastText(p, tier, now, center = true)
    }
}

/** A person as a list row: avatar, name, last contact on the right. */
@Composable
private fun PersonRow(ctx: Context, p: Person, tier: Tier?, now: Long, next: Boolean, full: Boolean, height: Dp = 38.dp) {
    Row(GlanceModifier.fillMaxWidth().height(height).clickable(openLog(ctx, p.id)), verticalAlignment = Alignment.CenterVertically) {
        Avatar(p.name, tier?.color, 28.dp, next)
        Spacer(GlanceModifier.width(8.dp))
        Column(GlanceModifier.defaultWeight()) {
            Text(if (full) p.name else firstName(p.name), style = text(13, bold = true), maxLines = 1)
            if (full && p.nextTime.isNotBlank()) Text(p.nextTime, style = text(11, color = GlanceTheme.colors.onSurfaceVariant), maxLines = 1)
        }
        Spacer(GlanceModifier.width(6.dp))
        LastText(p, tier, now)
    }
}

@Composable
private fun Hint(message: String) {
    Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(message, style = text(13, color = GlanceTheme.colors.onSurfaceVariant, center = true))
    }
}

/** This widget's own settings (background, tiers), read from [Widgets.settingsSaved] rather than currentState(). */
private val LocalSettings = staticCompositionLocalOf { emptyPreferences() }

private fun onWallpaper(ctx: Context) = androidx.compose.material3.dynamicDarkColorScheme(ctx).let {
    androidx.glance.material3.ColorProviders(light = it, dark = it)
}

private abstract class DataWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val flow = Widgets.data(context)
        val initial = flow.first()
        val settings = Widgets.settingsSaved.map { getAppWidgetState<Preferences>(context, PreferencesGlanceStateDefinition, id) }
        val initialSettings = settings.first()
        provideContent {
            val data by flow.collectAsState(initial)
            val prefs by settings.collectAsState(initialSettings)
            // With no background the widget sits on the wallpaper, where home screen labels are light:
            // the dark theme's colours, whatever the phone's theme.
            val clear = Background.of(prefs[Widgets.BACKGROUND]) == Background.CLEAR
            CompositionLocalProvider(LocalSettings provides prefs) {
                GlanceTheme(colors = if (clear) onWallpaper(context) else GlanceTheme.colors) { Content(data) }
            }
        }
    }

    @Composable
    abstract fun Content(data: WidgetData)
}

// ---- Pending ----

private class PendingWidget : DataWidget() {
    @Composable
    override fun Content(data: WidgetData) {
        val ctx = LocalContext.current
        val size = LocalSize.current
        val c = GlanceTheme.colors
        // In the same order as Home in the app.
        val items = dev.pcrm.ui.pendingOrder(data.pending, data.tiers.associateBy { it.id }, data.now)

        if (size.height < 100.dp || size.width < 170.dp) {
            // Smallest sizes: just the number.
            Frame(GlanceModifier.clickable(openApp(ctx, tab = MainActivity.TAB_HOME))) {
                Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
                    if (size.width >= 110.dp) {
                        Box(GlanceModifier.size(40.dp).cornerRadius(20.dp).background(c.primaryContainer), contentAlignment = Alignment.Center) {
                            Image(ImageProvider(R.drawable.ic_w_bell), "Waiting on you", GlanceModifier.size(22.dp), colorFilter = ColorFilter.tint(c.onPrimaryContainer))
                        }
                        Spacer(GlanceModifier.width(10.dp))
                    }
                    Column {
                        Text(items.size.toString(), style = text(26, bold = true), maxLines = 1)
                        Text("waiting", style = text(12, color = c.onSurfaceVariant), maxLines = 1)
                    }
                }
            }
            return
        }

        Frame {
            Column(GlanceModifier.fillMaxSize()) {
                Row(GlanceModifier.fillMaxWidth().height(28.dp).clickable(openApp(ctx, tab = MainActivity.TAB_HOME)), verticalAlignment = Alignment.CenterVertically) {
                    Text("Waiting on you", style = text(16, bold = true), modifier = GlanceModifier.defaultWeight())
                    Chip(items.size.toString(), 0)
                }
                if (items.isEmpty()) {
                    Hint("All caught up")
                } else {
                    LazyColumn(GlanceModifier.fillMaxSize()) {
                        items(items, itemId = { it.person.id * 100_000 + it.kind.ordinal * 10_000 + (it.ref.filter(Char::isDigit).toIntOrNull() ?: 0) }) { item ->
                            val tier = data.tier(item.person)
                            Row(GlanceModifier.fillMaxWidth().height(46.dp), verticalAlignment = Alignment.CenterVertically) {
                                Row(
                                    GlanceModifier.defaultWeight().fillMaxHeight().clickable(openApp(ctx, personId = item.person.id)),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Avatar(item.person.name, tier?.color, 34.dp, next = item.kind == PendingKind.REACH_OUT)
                                    Spacer(GlanceModifier.width(10.dp))
                                    Column {
                                        Text(item.person.name, style = text(14, bold = true), maxLines = 1)
                                        Text(
                                            pendingDetail(item, tier, data.now) + if (item.person.nextTime.isBlank()) "" else " · ${item.person.nextTime}", maxLines = 1,
                                            style = text(12, color = if (item.kind == PendingKind.REACH_OUT) c.error else c.onSurfaceVariant),
                                        )
                                    }
                                }
                                if (size.width >= 250.dp) {
                                    Spacer(GlanceModifier.width(6.dp))
                                    val number = data.numbers[item.person.id]
                                    when {
                                        // Calls are logged by the phone itself once they connect.
                                        item.kind == PendingKind.CALL_BACK && number != null -> IconButton(
                                            R.drawable.ic_w_phone, "Call ${item.person.name}",
                                            actionStartActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)),
                                        )
                                        // Opens the chat they wrote in; for WhatsApp and Instagram that counts as contact.
                                        item.kind == PendingKind.TEXT_BACK && item.channel != null -> IconButton(
                                            R.drawable.ic_w_message, "Message ${item.person.name}", openLog(ctx, item.person.id, item.channel),
                                        )
                                        else -> IconButton(
                                            R.drawable.ic_w_message, "Contact ${item.person.name}", openLog(ctx, item.person.id), filled = false,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---- Tier queue ----

private class TierQueueWidget : DataWidget() {
    @Composable
    override fun Content(data: WidgetData) {
        val ctx = LocalContext.current
        val size = LocalSize.current
        val c = GlanceTheme.colors
        val chosen = LocalSettings.current[Widgets.TIER]
        val tier = data.tiers.firstOrNull { it.uid == chosen } ?: data.tiers.firstOrNull()
        if (tier == null) {
            Frame(GlanceModifier.clickable(openApp(ctx, tab = MainActivity.TAB_TIERS))) { Hint("No tiers yet") }
            return
        }
        val queue = data.queue(tier)
        val first = queue.firstOrNull()
        if (first == null) {
            Frame(GlanceModifier.clickable(openApp(ctx, tab = MainActivity.TAB_TIERS))) { Hint("No one in ${tier.name} yet") }
            return
        }

        when {
            // One row high: who is next.
            size.height < 100.dp -> Frame(GlanceModifier.clickable(openLog(ctx, first.id))) {
                Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(first.name, tier.color, 40.dp, next = true)
                    Spacer(GlanceModifier.width(10.dp))
                    Column(GlanceModifier.defaultWeight()) {
                        Text("${tier.name} · next", style = text(12, color = c.onSurfaceVariant), maxLines = 1)
                        Text(if (size.width < 200.dp) firstName(first.name) else first.name, style = text(16, bold = true), maxLines = 1)
                        if (first.nextTime.isNotBlank() && size.height >= 70.dp) Text(first.nextTime, style = text(12, color = c.onSurfaceVariant), maxLines = 1)
                    }
                    if (size.width >= 200.dp) LastText(first, tier, data.now, size = 13)
                }
            }

            // Narrow: next person and how long it has been.
            size.width < 250.dp -> Frame(GlanceModifier.clickable(openLog(ctx, first.id))) {
                Column(GlanceModifier.fillMaxSize()) {
                    Chip(tier.name, tier.color)
                    Spacer(GlanceModifier.defaultWeight())
                    Avatar(first.name, tier.color, 54.dp, next = true)
                    Spacer(GlanceModifier.height(6.dp))
                    Text(first.name, style = text(15, bold = true), maxLines = 1)
                    LastText(first, tier, data.now, size = 13)
                    if (first.nextTime.isNotBlank()) Text(first.nextTime, style = text(12, color = c.onSurfaceVariant), maxLines = 2)
                }
            }

            else -> Frame {
                Column(GlanceModifier.fillMaxSize()) {
                    Row(GlanceModifier.fillMaxWidth().height(28.dp).clickable(openApp(ctx, tab = MainActivity.TAB_TIERS)), verticalAlignment = Alignment.CenterVertically) {
                        Text(tier.name, style = text(16, bold = true), maxLines = 1, modifier = GlanceModifier.defaultWeight())
                        Chip(cadenceLabel(tier.cadenceDays), tier.color)
                    }
                    if (size.height < 230.dp) {
                        // Wide and short: the front of the queue side by side.
                        val n = ((size.width.value - 24) / 64).toInt().coerceIn(1, 6)
                        Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                            queue.take(n).forEachIndexed { i, p ->
                                PersonCell(ctx, p, tier, data.now, next = i == 0, avatar = if (size.height < 150.dp) 36.dp else 46.dp, name = true, modifier = GlanceModifier.defaultWeight())
                            }
                        }
                    } else {
                        // Tall: the whole queue, scrolling.
                        LazyColumn(GlanceModifier.fillMaxSize()) {
                            items(queue, itemId = { it.id }) { p -> PersonRow(ctx, p, tier, data.now, next = p.id == first.id, full = true, height = 42.dp) }
                        }
                    }
                }
            }
        }
    }
}

// ---- Quick log ----

private class QuickLogWidget : DataWidget() {
    @Composable
    override fun Content(data: WidgetData) {
        val ctx = LocalContext.current
        val size = LocalSize.current
        val c = GlanceTheme.colors
        val pick = openLog(ctx, null)

        if (size.width < 250.dp) {
            // With no background the + and label sit on the wallpaper, so they take the plain text colour.
            val fg = if (background() == Background.CLEAR) c.onSurface else c.onTertiaryContainer
            Frame(GlanceModifier.clickable(pick), solid = c.tertiaryContainer, frosted = ColorProvider(R.color.widget_frosted_tertiary), padding = 6.dp) {
                val icon = @Composable {
                    Image(ImageProvider(R.drawable.ic_w_plus), "Log contact", GlanceModifier.size(26.dp), colorFilter = ColorFilter.tint(fg))
                }
                if (size.width < 130.dp) {
                    Column(GlanceModifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically) {
                        icon()
                        if (size.height >= 64.dp) Text("Log", style = text(13, bold = true, color = fg), maxLines = 1)
                    }
                } else {
                    Row(GlanceModifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically) {
                        icon()
                        Spacer(GlanceModifier.width(6.dp))
                        Text("Log contact", style = text(15, bold = true, color = fg), maxLines = 1)
                    }
                }
            }
            return
        }

        // Wide: whoever is next in the first few tiers, one tap each, plus search.
        val next = data.tiers.mapNotNull { t -> data.queue(t).firstOrNull()?.let { it to t } }.take(((size.width.value - 190) / 46).toInt().coerceIn(1, 4))
        Frame {
            Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight().clickable(pick)) {
                    Text("I just contacted…", style = text(15, bold = true), maxLines = 1)
                    Text("Tap a person or search", style = text(12, color = c.onSurfaceVariant), maxLines = 1)
                }
                next.forEach { (p, t) ->
                    Spacer(GlanceModifier.width(6.dp))
                    Box(GlanceModifier.clickable(openLog(ctx, p.id))) { Avatar(p.name, t.color, 40.dp, next = true) }
                }
                Spacer(GlanceModifier.width(6.dp))
                IconButton(R.drawable.ic_w_search, "Search people", pick, size = 40.dp, filled = false)
            }
        }
    }
}

// ---- Reach out ----

private class ReachOutWidget : DataWidget() {
    @Composable
    override fun Content(data: WidgetData) {
        val ctx = LocalContext.current
        val size = LocalSize.current
        val prefs = LocalSettings.current
        val chosen = prefs[Widgets.TIERS].orEmpty()
        val perTier = (prefs[Widgets.COUNT] ?: 5).coerceIn(1, 5)
        // Nothing chosen yet means every tier.
        val rows = data.tiers.filter { chosen.isEmpty() || it.uid in chosen }.map { it to data.queue(it) }.filter { it.second.isNotEmpty() }
        val edit = actionStartActivity(
            Intent(ctx, WidgetConfigActivity::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, GlanceAppWidgetManager(ctx).getAppWidgetId(LocalGlanceId.current))
                .setData(Uri.parse("pcrm://config/${LocalGlanceId.current.hashCode()}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        if (rows.isEmpty()) {
            Frame(GlanceModifier.clickable(edit)) { Hint("No one in the chosen tiers yet. Tap to choose tiers.") }
            return
        }

        if (size.width < 250.dp) {
            // Narrow: the next person from each tier.
            val fit = ((size.height.value - 20) / 38).toInt().coerceAtLeast(1)
            Frame(padding = 10.dp) {
                Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    rows.take(fit).forEach { (tier, queue) -> PersonRow(ctx, queue.first(), tier, data.now, next = true, full = false) }
                }
            }
            return
        }

        val header = size.height >= 230.dp
        val space = size.height.value - 24 - (if (header) 30 else 0)
        val shown = rows.take((space / 44).toInt().coerceAtLeast(1))
        val rowHeight = space / shown.size
        val names = rowHeight >= 66
        val columns = minOf(perTier, ((size.width.value - 24 - 84) / 46).toInt().coerceAtLeast(1))
        Frame {
            Column(GlanceModifier.fillMaxSize()) {
                if (header) {
                    // The widget's own settings (long-press) choose the tiers, so no edit button here.
                    Box(GlanceModifier.fillMaxWidth().height(30.dp).clickable(openApp(ctx, tab = MainActivity.TAB_TIERS)), contentAlignment = Alignment.CenterStart) {
                        Text("Reach out", style = text(16, bold = true), maxLines = 1)
                    }
                }
                shown.forEach { (tier, queue) ->
                    Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                        Chip(tier.name, tier.color, GlanceModifier.width(80.dp))
                        Spacer(GlanceModifier.width(4.dp))
                        val people = queue.take(columns)
                        people.forEachIndexed { i, p ->
                            PersonCell(ctx, p, tier, data.now, next = i == 0, avatar = if (names) 32.dp else 28.dp, name = names, modifier = GlanceModifier.defaultWeight())
                        }
                        // Keep columns lined up across tiers when a queue is short.
                        repeat(columns - people.size) { Spacer(GlanceModifier.defaultWeight()) }
                    }
                }
            }
        }
    }
}

// ---- Receivers (one per widget in the phone's widget picker) ----

abstract class PcrmReceiver : GlanceAppWidgetReceiver() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        // The half-hourly refresh is also a chance to pick up changes made on the computer.
        Repo.get(context).requestSync()
        dev.pcrm.notif.ImportJob.schedule(context)
        dev.pcrm.notif.ImportJob.soon(context)
    }
}

class PendingReceiver : PcrmReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PendingWidget()
}

class TierQueueReceiver : PcrmReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TierQueueWidget()
}

class QuickLogReceiver : PcrmReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickLogWidget()
}

class ReachOutReceiver : PcrmReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ReachOutWidget()
}

/** The four widgets, told apart by the receiver a widget ID belongs to. */
enum class WidgetKind(val title: String) {
    PENDING("Waiting on you widget"), TIER("Tier queue widget"), QUICK("Quick log widget"), REACH("Reach out widget");

    companion object {
        fun of(receiverClass: String): WidgetKind? = when (receiverClass) {
            PendingReceiver::class.java.name -> PENDING
            TierQueueReceiver::class.java.name -> TIER
            QuickLogReceiver::class.java.name -> QUICK
            ReachOutReceiver::class.java.name -> REACH
            else -> null
        }
    }
}

/** Used by the setup screen to redraw one widget after its choices are saved. */
suspend fun redraw(ctx: Context, id: GlanceId, kind: WidgetKind) {
    Widgets.settingsSaved.value++
    when (kind) {
        WidgetKind.PENDING -> PendingWidget().update(ctx, id)
        WidgetKind.TIER -> TierQueueWidget().update(ctx, id)
        WidgetKind.QUICK -> QuickLogWidget().update(ctx, id)
        WidgetKind.REACH -> ReachOutWidget().update(ctx, id)
    }
}
