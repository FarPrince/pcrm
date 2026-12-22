@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package dev.pcrm.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.People
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import kotlinx.coroutines.launch
import androidx.compose.foundation.combinedClickable
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import dev.pcrm.data.DAY_MS
import dev.pcrm.data.Person
import dev.pcrm.data.Tier
import dev.pcrm.data.PendingItem
import dev.pcrm.data.PendingKind
import dev.pcrm.data.daysLate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The screen transition in progress, so an avatar can travel from one screen to the next. */
@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
val LocalShared = staticCompositionLocalOf<androidx.compose.animation.SharedTransitionScope?> { null }
val LocalScreenAnim = staticCompositionLocalOf<androidx.compose.animation.AnimatedVisibilityScope?> { null }

/** Marks an avatar that moves between screens under [key]; does nothing outside a screen transition. */
@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedAvatar(key: String?): Modifier {
    val shared = LocalShared.current
    val anim = LocalScreenAnim.current
    if (shared == null || anim == null || key == null) return this
    return with(shared) { this@sharedAvatar.sharedElement(
            rememberSharedContentState("av-$key"), anim,
            // The same length as going back, so during a back swipe the photo moves with your finger.
            boundsTransform = { _, _ -> androidx.compose.animation.core.tween(BACK_MS, easing = androidx.compose.animation.core.FastOutSlowInEasing) },
        ) }
}

@Composable
fun PcrmTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val dark = isSystemInDarkTheme()
    val black = dev.pcrm.data.Settings.get(ctx).pureBlack.value
    val scheme = remember(dark, black, ctx.resources.configuration) {
        val base = (if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)).claudeSurfaces(dark)
        if (dark && black) base.pureBlack() else base
    }
    MaterialExpressiveTheme(colorScheme = scheme, content = content)
}

/**
 * The Claude-style surfaces: a near-black (or warm off-white) page, the rounded content panel one step above it,
 * and cards and chips a step above that. The accent colours still come from the wallpaper.
 */
private fun ColorScheme.claudeSurfaces(dark: Boolean): ColorScheme = if (dark) copy(
    background = Color(0xFF0B0B0B), surface = Color(0xFF0B0B0B), surfaceDim = Color(0xFF0B0B0B),
    surfaceContainerLowest = Color(0xFF0B0B0B), surfaceContainerLow = Color(0xFF1B1B1B), surfaceContainer = Color(0xFF242424),
    surfaceContainerHigh = Color(0xFF2E2E2E), surfaceContainerHighest = Color(0xFF383838), surfaceBright = Color(0xFF383838),
    onSurface = Color(0xFFF2EFE9), onBackground = Color(0xFFF2EFE9), onSurfaceVariant = Color(0xFF9B9890),
    outlineVariant = Color(0xFF2C2C2C),
) else copy(
    background = Color(0xFFF1EFE9), surface = Color(0xFFF1EFE9), surfaceDim = Color(0xFFE6E3DB),
    surfaceContainerLowest = Color(0xFFF1EFE9), surfaceContainerLow = Color(0xFFFAF9F5), surfaceContainer = Color(0xFFF3F1EA),
    surfaceContainerHigh = Color(0xFFE9E6DD), surfaceContainerHighest = Color(0xFFE1DED4), surfaceBright = Color(0xFFFAF9F5),
    onSurface = Color(0xFF1F1E1B), onBackground = Color(0xFF1F1E1B), onSurfaceVariant = Color(0xFF6F6C64),
    outlineVariant = Color(0xFFDDDAD0),
)

/**
 * Black behind everything, for OLED screens and black themes. Cards and sheets stay a step above black, with the
 * same steps between them as before, so they still stand apart; the accent colours are untouched.
 */
private fun ColorScheme.pureBlack(): ColorScheme {
    val step = { level: Float -> lerp(Color.Black, onSurface, level) }
    return copy(
        background = Color.Black, surface = Color.Black, surfaceDim = Color.Black,
        surfaceContainerLowest = Color.Black, surfaceContainerLow = step(.07f), surfaceContainer = step(.09f),
        surfaceContainerHigh = step(.12f), surfaceContainerHighest = step(.16f), surfaceBright = step(.2f),
    )
}

const val TIER_COLOR_COUNT = 5

/**
 * A calendar for picking one day. [allowed] limits which days can be picked. The picker works in UTC midnights;
 * this turns them into plain dates both ways, so no caller has to.
 */
@OptIn(ExperimentalMaterial3Api::class)
/** The day and time of a plan or reminder, each a button that opens its picker. */
@Composable
fun WhenButtons(at: Long, now: Long, onDay: () -> Unit, onTime: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onDay, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1.4f)) {
            Icon(androidx.compose.material.icons.Icons.Default.DateRange, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(dayLabel(at, now), maxLines = 1)
        }
        OutlinedButton(onClick = onTime, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) {
            Icon(androidx.compose.material.icons.Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(clock(at), maxLines = 1)
        }
    }
}

@Composable
fun DayPickerDialog(
    initial: java.time.LocalDate,
    onPick: (java.time.LocalDate) -> Unit,
    onDismiss: () -> Unit,
    allowed: (java.time.LocalDate) -> Boolean = { true },
    title: String? = null,
    confirm: String = "OK",
) {
    val utc = java.time.ZoneOffset.UTC
    val day = { ms: Long -> java.time.Instant.ofEpochMilli(ms).atZone(utc).toLocalDate() }
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(utc).toInstant().toEpochMilli(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = allowed(day(utcTimeMillis))
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                state.selectedDateMillis?.let { onPick(day(it)) }
                onDismiss()
            }) { Text(confirm) }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text("Cancel") } },
    ) {
        // Scrolls when the window is shorter than the calendar, as in split screen or landscape.
        val scroll = Modifier.verticalScroll(rememberScrollState())
        if (title == null) DatePicker(state, scroll) else DatePicker(state, scroll, title = { Text(title, Modifier.padding(start = 24.dp, top = 16.dp)) })
    }
}

/** A 24-hour time entry in a dialog, starting at [initial]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerDialog(initial: java.time.LocalTime, onPick: (java.time.LocalTime) -> Unit, onDismiss: () -> Unit) {
    val state = androidx.compose.material3.rememberTimePickerState(initialHour = initial.hour, initialMinute = initial.minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Time") },
        text = { Box(Modifier.verticalScroll(rememberScrollState())) { androidx.compose.material3.TimeInput(state) } },
        confirmButton = {
            TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                onPick(java.time.LocalTime.of(state.hour, state.minute))
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Container and content colour for a tier's colour index; null or unknown gives neutral. */
@Composable
fun tierColors(index: Int?): Pair<Color, Color> {
    val c = MaterialTheme.colorScheme
    if (index != null && dev.pcrm.data.isCustomColor(index)) {
        val (bg, fg) = dev.pcrm.data.customTierTones(index, isSystemInDarkTheme())
        return Color(bg) to Color(fg)
    }
    return when (index) {
        0 -> c.primaryContainer to c.onPrimaryContainer
        1 -> c.tertiaryContainer to c.onTertiaryContainer
        2 -> c.secondaryContainer to c.onSecondaryContainer
        3 -> c.surfaceContainerHighest to c.onSurface
        4 -> c.errorContainer to c.onErrorContainer
        else -> c.surfaceContainerHigh to c.onSurfaceVariant
    }
}

fun initials(name: String): String =
    name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }

/** The first word of their name; a number-only name stays whole. */
fun firstName(name: String): String = if (dev.pcrm.data.isNumberName(name)) name else name.substringBefore(' ')

private val photoCache = LruCache<String, ImageBitmap>(300)

/** Loads a contact's thumbnail photo; null while loading or when there is none. */
@Composable
fun rememberPhoto(uri: String?): ImageBitmap? {
    if (uri == null) return null
    val ctx = LocalContext.current.applicationContext
    // Kept per photo, not per place on screen: when a row or card is reused for someone else, the last
    // person's photo must not stay in it.
    val photo = remember(uri) { mutableStateOf(photoCache.get(uri)) }
    LaunchedEffect(uri) {
        if (photo.value == null) {
            photo.value = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
                }.getOrNull()
            }?.also { photoCache.put(uri, it) }
        }
    }
    return photo.value
}

/** Contact photo, or initials when there is none, in the theme's rounded box: corners 30% of its size, so it keeps its shape while it grows or shrinks between screens. */
@Composable
fun Avatar(name: String, colorIndex: Int?, size: Dp = 44.dp, photo: String? = null, modifier: Modifier = Modifier, round: Boolean = false) {
    val (bg, fg) = tierColors(colorIndex)
    val shape: Shape = if (round) CircleShape else RoundedCornerShape(percent = 30)
    val bitmap = rememberPhoto(photo)
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        // Someone saved with only a number has no initials: a person shape instead.
        else if (dev.pcrm.data.isNumberName(name)) Icon(Icons.Default.Person, null, tint = fg, modifier = Modifier.size(size * 0.5f))
        else Text(initials(name), color = fg, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.36f).sp)
    }
}

/** How late someone is, said in words: "1 day late", "6 days late". */
fun lateWords(late: Int): String = when {
    late < 0 -> "Never contacted"
    late == 1 -> "1 day late"
    else -> "$late days late"
}

/**
 * Lateness as a scale: on time keeps the tier's colour, a little late (up to a quarter of the cadence,
 * or three days) turns tertiary, and anything more turns error. Colour is never the only signal; the
 * words go with it.
 */
@Composable
fun lateColors(late: Int, cadenceDays: Int, tierColor: Int?): Pair<Color, Color> {
    val c = MaterialTheme.colorScheme
    return when {
        late == 0 -> tierColors(tierColor)
        littleLate(late, cadenceDays) -> c.tertiaryContainer to c.onTertiaryContainer
        else -> c.errorContainer to c.onErrorContainer
    }
}

private fun littleLate(late: Int, cadenceDays: Int) = late > 0 && (late <= 3 || late * 4 <= cadenceDays)

/** The same scale as [lateColors], for lateness written as plain text. */
@Composable
fun lateTextColor(late: Int, cadenceDays: Int): Color = when {
    late == 0 -> MaterialTheme.colorScheme.onSurfaceVariant
    littleLate(late, cadenceDays) -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.error
}

@Composable
fun LateChip(late: Int, cadenceDays: Int, tierColor: Int?, modifier: Modifier = Modifier) {
    val (bg, fg) = lateColors(late, cadenceDays, tierColor)
    Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(Corner.sm), modifier = modifier) {
        Text(
            lateWords(late), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/** A small pill with a number, for section headers. */
@Composable
fun CountPill(n: Int, container: Color = MaterialTheme.colorScheme.secondaryContainer, content: Color = MaterialTheme.colorScheme.onSecondaryContainer) {
    Surface(color = container, contentColor = content, shape = CircleShape) {
        Text("$n", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp))
    }
}

/**
 * A section header that stays pinned to the top while its section scrolls under it, with how many
 * rows the section holds.
 */
@Composable
fun PinnedHeader(
    title: String, count: Int?, modifier: Modifier = Modifier, urgent: Boolean = false,
    /** Given, the header folds its section away on a tap and shows a chevron saying which way it is. */
    collapsed: Boolean? = null, onToggle: (() -> Unit)? = null,
) {
    val c = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val tint = if (urgent) c.error else c.primary
    Surface(
        color = c.surfaceContainerLow,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .then(if (onToggle == null) Modifier else Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClickLabel = if (collapsed == true) "Show" else "Hide") {
                haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                onToggle()
            }),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (collapsed != null) {
                val turn by animateFloatAsState(if (collapsed) -90f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "fold")
                Icon(Icons.Default.ExpandMore, null, tint = tint, modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = turn })
                Spacer(Modifier.width(4.dp))
            }
            Text(title, style = MaterialTheme.typography.titleSmallEmphasized, color = tint, modifier = Modifier.weight(1f))
            if (count != null) {
                if (urgent) CountPill(count, c.errorContainer, c.onErrorContainer) else CountPill(count)
            }
        }
    }
}

/** The way a call or message went, as the phone app shows it: ↗ out, ↙ in, and a red broken arrow for a missed call. */
@Composable
fun DirectionIcon(direction: dev.pcrm.data.Direction, modifier: Modifier = Modifier) {
    val (icon, label) = when (direction) {
        dev.pcrm.data.Direction.OUT -> Icons.AutoMirrored.Filled.CallMade to "Outgoing"
        dev.pcrm.data.Direction.IN -> Icons.AutoMirrored.Filled.CallReceived to "Incoming"
        dev.pcrm.data.Direction.MISSED -> Icons.AutoMirrored.Filled.CallMissed to "Missed"
    }
    Icon(
        icon, label, modifier = modifier.size(16.dp),
        tint = if (direction == dev.pcrm.data.Direction.MISSED) MaterialTheme.colorScheme.error else LocalContentColor.current,
    )
}

/** Each channel's own mark; [call] is the phone icon, filled in list rows and outlined on buttons. */
@Composable
fun channelPainter(channel: dev.pcrm.data.Channel, call: ImageVector = Icons.Default.Call): androidx.compose.ui.graphics.painter.Painter = when (channel) {
    dev.pcrm.data.Channel.CALL -> androidx.compose.ui.graphics.vector.rememberVectorPainter(call)
    dev.pcrm.data.Channel.SMS -> painterResource(dev.pcrm.R.drawable.ic_ch_messages)
    dev.pcrm.data.Channel.WHATSAPP -> painterResource(dev.pcrm.R.drawable.ic_ch_whatsapp)
    dev.pcrm.data.Channel.INSTAGRAM -> painterResource(dev.pcrm.R.drawable.ic_ch_instagram)
    dev.pcrm.data.Channel.IN_PERSON -> androidx.compose.ui.graphics.vector.rememberVectorPainter(Icons.Default.People)
    dev.pcrm.data.Channel.OTHER -> androidx.compose.ui.graphics.vector.rememberVectorPainter(Icons.Default.Forum)
}

/** Each channel's own mark, small, for list rows. */
@Composable
fun ChannelIcon(channel: dev.pcrm.data.Channel, modifier: Modifier = Modifier) {
    val label = when (channel) {
        dev.pcrm.data.Channel.CALL -> "Call"
        dev.pcrm.data.Channel.SMS -> "Messages"
        dev.pcrm.data.Channel.WHATSAPP -> "WhatsApp"
        dev.pcrm.data.Channel.INSTAGRAM -> "Instagram"
        dev.pcrm.data.Channel.IN_PERSON -> "In person"
        dev.pcrm.data.Channel.OTHER -> "Other"
    }
    Icon(channelPainter(channel), label, modifier.size(16.dp))
}

/** An avatar that turns into a check while [done]. */
@Composable
fun DoneAvatar(done: Boolean, size: Dp = 44.dp, label: String = "Done", avatar: @Composable () -> Unit) {
    val pop = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    androidx.compose.animation.AnimatedContent(
        done,
        transitionSpec = {
            (androidx.compose.animation.scaleIn(pop, initialScale = 0.5f) + androidx.compose.animation.fadeIn(fade)) togetherWith
                androidx.compose.animation.fadeOut(fade)
        },
        label = "done",
    ) { d ->
        if (!d) avatar()
        else Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Default.Check, contentDescription = label, tint = MaterialTheme.colorScheme.onPrimary) }
    }
}

/** A switch that ticks as it flips, like the phone's own settings. */
@Composable
fun HapticSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val haptic = LocalHapticFeedback.current
    Switch(
        checked = checked, enabled = enabled, modifier = modifier,
        onCheckedChange = {
            haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
            onCheckedChange(it)
        },
    )
}

/**
 * The floating buttons at the bottom of a tab, as in Google Messages. [content] gets whether the list is scrolled
 * down: at the top the tab's main button is wide with its words; once you scroll it shrinks to its icon and
 * another button may widen in its place. A round ↑ appears above them at the same moment, to go back to the top.
 * A tab with a single button keeps it wide.
 *
 * While [open] (search grown out of one of the buttons) the ↑ hides, and going back calls [onClose].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoxScope.TabPills(
    list: androidx.compose.foundation.lazy.LazyListState,
    visible: Boolean = true,
    open: Boolean = false,
    onClose: () -> Unit = {},
    content: @Composable RowScope.(scrolled: Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val scrolled by remember(list) { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0 } }
    val motion = MaterialTheme.motionScheme
    androidx.activity.compose.BackHandler(enabled = open && visible, onBack = onClose)
    val imeUp = WindowInsets.isImeVisible
    // Tucked away while scrolling down a short window, unless one of them is open.
    val shown = visible && (open || !LocalTucked.current)
    // A short window has no room for the ↑ on top of the row, so it goes at the row's start instead.
    val short = shortWindow()
    androidx.compose.animation.AnimatedVisibility(
        visible = shown,
        enter = floatUpIn(),
        exit = sinkDownOut(),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            // Clear the part of the keyboard over this window. A keyboard can be open without covering the window at all,
            // as in split screen.
            .imePadding()
            .padding(start = 11.dp, end = 11.dp, bottom = if (imeUp) 8.dp else 16.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val toTop = @Composable { Pill(Icons.Default.ArrowUpward, "Back to the top", { scope.launch { list.animateScrollToItem(0) } }, small = true) }
            if (!short) androidx.compose.animation.AnimatedVisibility(
                scrolled && !open,
                enter = androidx.compose.animation.scaleIn(motion.fastSpatialSpec()) + androidx.compose.animation.fadeIn(motion.fastEffectsSpec()),
                exit = androidx.compose.animation.scaleOut(motion.fastSpatialSpec()) + androidx.compose.animation.fadeOut(motion.fastEffectsSpec()),
            ) { toTop() }
            // No spacing here: each PillSlot carries its own share of the gap, so it folds away with the button
            // instead of vanishing in one step at the end and jolting the rest sideways.
            Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.Bottom) {
                if (short) PillSlot(scrolled && !open, Modifier.align(Alignment.CenterVertically)) { toTop() }
                content(scrolled)
            }
        }
    }
}

/** Whether the buttons floating over a list are tucked away for now, while scrolling down a short window. */
val LocalTucked = compositionLocalOf { false }

/**
 * One button's place in [TabPills], with half the gap on each side. A button beside an open menu or search steps
 * aside, folding away sideways with its gap, and comes back when it closes. Every button in a row of two or more
 * goes in one.
 */
@Composable
fun RowScope.PillSlot(shown: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val motion = MaterialTheme.motionScheme
    androidx.compose.animation.AnimatedVisibility(
        shown, modifier = modifier,
        enter = androidx.compose.animation.expandHorizontally(motion.defaultSpatialSpec()) + androidx.compose.animation.fadeIn(motion.defaultEffectsSpec()),
        exit = androidx.compose.animation.shrinkHorizontally(motion.defaultSpatialSpec()) + androidx.compose.animation.fadeOut(motion.fastEffectsSpec()),
    ) { Box(Modifier.padding(horizontal = 5.dp)) { content() } }
}

/** The colours of a floating button: the main one in the primary container, the others a raised surface. */
@Composable
private fun pillColors(primary: Boolean): Pair<Color, Color> {
    val c = MaterialTheme.colorScheme
    return if (primary) c.primaryContainer to c.onPrimaryContainer else c.surfaceContainerHighest to c.onSurface
}

/** The inside of a floating button: its icon, and its words beside it while [expanded]. */
@Composable
private fun PillFace(icon: ImageVector, label: String, expanded: Boolean, small: Boolean = false) {
    val side = if (small) 48.dp else 56.dp
    Row(
        Modifier
            // First, so it is the size left after everything below that animates: the pill grows and shrinks smoothly.
            .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())
            .height(side)
            // Collapsed to its icon it is exactly as wide as it is tall, so it is a circle like the rest.
            .then(if (expanded) Modifier.padding(horizontal = if (small) 12.dp else 16.dp) else Modifier.width(side)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center,
    ) {
        Icon(icon, contentDescription = if (expanded) null else label)
        if (expanded) {
            Spacer(Modifier.width(10.dp))
            Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        }
    }
}

/** One floating button for [TabPills]: round with only its icon, or wide with [label] beside it while [expanded]. */
@Composable
fun Pill(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, expanded: Boolean = false, small: Boolean = false) {
    val haptic = LocalHapticFeedback.current
    val (bg, fg) = pillColors(primary)
    Surface(
        onClick = { haptic.performHapticFeedback(HapticFeedbackType.VirtualKey); onClick() },
        shape = CircleShape, shadowElevation = 3.dp, color = bg, contentColor = fg, modifier = modifier,
    ) { PillFace(icon, label, expanded, small) }
}

/** One choice in a header button's menu. */
class PillChoice(val label: String, val icon: (@Composable () -> Unit)? = null)

/**
 * A Search button that grows into a search bar along the bottom, above the keyboard. Leave it with the ✕ or
 * back when it is empty; the ✕ clears it first when it is not.
 */
@Composable
fun SearchMorphPill(open: Boolean, onOpen: (Boolean) -> Unit, q: String, onQ: (String) -> Unit, placeholder: String, expanded: Boolean) {
    val haptic = LocalHapticFeedback.current
    val motion = MaterialTheme.motionScheme
    val (bg, fg) = pillColors(false)
    val spatial = motion.defaultSpatialSpec<androidx.compose.ui.unit.IntSize>()
    val fadeIn = motion.defaultEffectsSpec<Float>()
    val fadeOut = motion.fastEffectsSpec<Float>()
    Surface(
        shape = CircleShape, shadowElevation = if (open) 6.dp else 3.dp, color = bg, contentColor = fg,
        modifier = if (open) Modifier.fillMaxWidth() else Modifier,
    ) {
        androidx.compose.animation.AnimatedContent(
            open,
            transitionSpec = {
                (androidx.compose.animation.fadeIn(fadeIn) togetherWith androidx.compose.animation.fadeOut(fadeOut))
                    .using(androidx.compose.animation.SizeTransform(clip = true) { _, _ -> spatial })
            },
            contentAlignment = Alignment.CenterStart,
            label = "searchPill",
        ) { o ->
            if (!o) Box(Modifier.clickable { haptic.performHapticFeedback(HapticFeedbackType.VirtualKey); onOpen(true) }) {
                PillFace(Icons.Default.Search, "Search", expanded)
            }
            else {
                val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                SearchPill(
                    q, onQ, placeholder,
                    Modifier
                        .fillMaxWidth()
                        .focusRequester(focus),
                    container = Color.Transparent,
                    onClose = { onOpen(false) },
                )
            }
        }
    }
}

@Composable
fun TierChip(tier: Tier?, modifier: Modifier = Modifier) {
    val (bg, fg) = tierColors(tier?.color)
    Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(Corner.sm), modifier = modifier) {
        Text(
            tier?.name ?: "No tier",
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** The M3E corner scale, the same steps as the desktop page's --xs … --xl. */
object Corner {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val lgPlus = 20.dp
    val xl = 28.dp
}

/** [text] with every occurrence of [word] (any case) in bold. */
fun marked(text: String, word: String): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
    val w = word.trim().removePrefix("@")
    if (w.isEmpty()) { append(text); return@buildAnnotatedString }
    var from = 0
    while (true) {
        val i = text.indexOf(w, from, ignoreCase = true)
        if (i < 0) break
        append(text.substring(from, i))
        pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold))
        append(text.substring(i, i + w.length))
        pop()
        from = i + w.length
    }
    append(text.substring(from))
}

/** A strip of first letters down the edge of a long list: tap or drag along it to jump to a letter. */
@Composable
fun LetterIndex(letters: List<String>, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    var height by remember { mutableIntStateOf(1) }
    var last by remember { mutableStateOf<String?>(null) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val pick by rememberUpdatedState(onPick)
    fun at(y: Float) {
        if (letters.isEmpty()) return
        val letter = letters[(y / height * letters.size).toInt().coerceIn(0, letters.lastIndex)]
        if (letter != last) {
            last = letter
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick)
            pick(letter)
        }
    }
    val style = MaterialTheme.typography.labelSmall
    BoxWithConstraints(modifier) {
        // In a short window only every second or third letter is written; dragging still reaches them all.
        val fits = with(LocalDensity.current) { (maxHeight / (style.lineHeight.toDp() + 2.dp)).toInt() }.coerceAtLeast(1)
        val step = (letters.size + fits - 1) / fits
        val shown = letters.filterIndexed { i, _ -> i % step.coerceAtLeast(1) == 0 }
        Column(
            Modifier
                .onSizeChanged { height = maxOf(it.height, 1) }
                .pointerInput(letters) { detectTapGestures(onPress = { at(it.y); tryAwaitRelease(); last = null }) }
                .pointerInput(letters) { detectVerticalDragGestures(onDragStart = { at(it.y) }, onDragEnd = { last = null }, onDragCancel = { last = null }) { change, _ -> at(change.position.y) } }
                .padding(horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            shown.forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 1.dp)) }
        }
    }
}

/** The rounded panel every screen's content sits in, under the top bar: one shape and one margin, so they all match. */
@Composable
fun Modifier.panel(): Modifier {
    val shape = RoundedCornerShape(Corner.xl)
    return this
        .padding(horizontal = 4.dp)
        .padding(bottom = 4.dp)
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainerLow)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
}

/** Room under the last row of a list, enough to clear its rounded corners. */
val ListEnd = 24.dp

/**
 * The one menu the app uses, as the filters have: the card grows out of the corner nearest the button it hangs off and
 * shrinks back into it. It sits under the button with a small gap, or above it for a button in the lower half of the
 * screen (or with [above]), and lines up with the button's right edge when that is on the right of the screen, its
 * left edge otherwise. Place it inside the box that holds the button. Fill it with [MenuItem]s.
 */
@Composable
fun MorphMenu(expanded: Boolean, onDismiss: () -> Unit, above: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val motion = MaterialTheme.motionScheme
    val state = remember { androidx.compose.animation.core.MutableTransitionState(false) }
    state.targetState = expanded
    // Kept on screen until the shrinking has finished.
    if (!state.currentState && !state.targetState) return
    val transition = androidx.compose.animation.core.rememberTransition(state, label = "menu")
    val grow by transition.animateFloat(
        transitionSpec = { if (targetState) motion.defaultSpatialSpec() else motion.fastSpatialSpec() }, label = "grow",
    ) { if (it) 1f else 0f }
    val fade by transition.animateFloat(
        transitionSpec = { if (targetState) motion.defaultEffectsSpec() else motion.fastEffectsSpec() }, label = "fade",
    ) { if (it) 1f else 0f }
    val origin = remember { mutableStateOf(androidx.compose.ui.graphics.TransformOrigin(1f, 0f)) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val margin = with(density) { 8.dp.roundToPx() }
    val gap = with(density) { 4.dp.roundToPx() }
    val place = remember(margin, gap, above) {
        object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize,
                layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize,
            ): androidx.compose.ui.unit.IntOffset {
                val end = anchorBounds.center.x > windowSize.width / 2
                val up = above || anchorBounds.center.y > windowSize.height / 2
                val x = (if (end) anchorBounds.right - popupContentSize.width else anchorBounds.left)
                    .coerceIn(margin, (windowSize.width - margin - popupContentSize.width).coerceAtLeast(margin))
                val y = (if (up) anchorBounds.top - gap - popupContentSize.height else anchorBounds.bottom + gap)
                    .coerceAtMost(windowSize.height - margin - popupContentSize.height).coerceAtLeast(margin)
                origin.value = androidx.compose.ui.graphics.TransformOrigin(if (end) 1f else 0f, if (up) 1f else 0f)
                return androidx.compose.ui.unit.IntOffset(x, y)
            }
        }
    }
    androidx.compose.ui.window.Popup(
        popupPositionProvider = place, onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.PopupProperties(focusable = true),
    ) {
        Surface(
            shape = RoundedCornerShape(Corner.xl), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 3.dp,
            modifier = Modifier.graphicsLayer {
                val scale = 0.3f + 0.7f * grow
                scaleX = scale; scaleY = scale
                alpha = fade.coerceIn(0f, 1f)
                transformOrigin = origin.value
            },
        ) {
            Column(Modifier.widthIn(min = 200.dp, max = 280.dp).heightIn(max = 480.dp).verticalScroll(rememberScrollState()).padding(8.dp), content = content)
        }
    }
}

/** One choice in a [MorphMenu]; the one in use ([selected]) gets the tonal fill and a tick. */
@Composable
fun MenuItem(
    text: @Composable () -> Unit, onClick: () -> Unit,
    leadingIcon: (@Composable () -> Unit)? = null, selected: Boolean = false,
) {
    val c = MaterialTheme.colorScheme
    DropdownMenuItem(
        text = text, onClick = onClick, leadingIcon = leadingIcon,
        trailingIcon = if (selected) ({ Icon(Icons.Default.Check, contentDescription = "In use", Modifier.size(20.dp)) }) else null,
        colors = MenuDefaults.itemColors(textColor = if (selected) c.onSecondaryContainer else c.onSurface),
        modifier = Modifier
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(Corner.lgPlus))
            .background(if (selected) c.secondaryContainer else Color.Transparent),
    )
}


/** Space between the rows of a segmented list, as on the desktop page. */
val SegGap = 2.dp

/** Shape for row [index] of [count] in a segmented list: large outer corners, small inner ones. */
fun segShape(index: Int, count: Int): Shape = segShape(if (index == 0) Corner.lgPlus else Corner.xs, if (index == count - 1) Corner.lgPlus else Corner.xs)

private fun segShape(top: Dp, bottom: Dp): Shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)

/** Shapes for button [index] of [count] in a connected group: pill ends, small inner corners, squashing when pressed. */
@Composable
fun connectedShapes(index: Int, count: Int): ButtonShapes {
    val t = when {
        count == 1 -> return ButtonDefaults.shapes()
        index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
        index == count - 1 -> ButtonGroupDefaults.connectedTrailingButtonShapes()
        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
    }
    return ButtonShapes(t.shape, t.pressedShape)
}

/**
 * What a list shows when there is nothing in it: an expressive shape with an icon that springs in,
 * a title, a line of explanation and, if there is one, the thing to do about it.
 */
@Composable
fun EmptyState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    shape: androidx.graphics.shapes.RoundedPolygon = MaterialShapes.Cookie9Sided,
    action: (@Composable () -> Unit)? = null,
) {
    val grow = remember { androidx.compose.animation.core.Animatable(0.6f) }
    val spec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    LaunchedEffect(Unit) { grow.animateTo(1f, spec) }
    Column(
        modifier
            .fillMaxWidth()
            .padding(top = 40.dp, start = 24.dp, end = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(112.dp)
                .graphicsLayer { scaleX = grow.value; scaleY = grow.value; rotationZ = (1f - grow.value) * -60f }
                .clip(shape.toShape())
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(48.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(title, style = MaterialTheme.typography.headlineSmallEmphasized, textAlign = TextAlign.Center)
        Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) action()
    }
}

/**
 * Rows chosen several at a time: a long-press starts, then taps add or remove. Each row reads only whether it is
 * chosen and whether anyone is, so choosing one row redraws that row and the bar, not the whole list.
 */
@Stable
class Selection<K>(initial: Collection<K> = emptyList()) {
    private val chosen = mutableStateSetOf<K>().apply { addAll(initial) }
    private val any = derivedStateOf { chosen.isNotEmpty() }
    val active: Boolean get() = any.value
    val keys: Set<K> get() = chosen
    val size: Int get() = chosen.size
    fun toggle(k: K) { if (!chosen.remove(k)) chosen.add(k) }
    fun clear() = chosen.clear()
    fun retain(ks: Collection<K>) { chosen.retainAll(ks.toSet()) }
    fun setAll(ks: Collection<K>) { chosen.clear(); chosen.addAll(ks) }

    /** How a row with key [k] takes part; [can] false for one that can't be chosen. */
    @Composable
    fun pick(k: K, can: Boolean = true): Pick {
        val on by remember(k) { derivedStateOf { k in chosen } }
        return Pick(on, active, if (can) ({ toggle(k) }) else null)
    }
}

/** A [Selection] that lives through rotation; [K] must be something a Bundle holds, such as a Long or String. */
@Composable
fun <K : Any> rememberSelection(): Selection<K> =
    rememberSaveable(saver = listSaver(save = { it.keys.toList() }, restore = { Selection(it) })) { Selection() }

/** A row's part in a [Selection]: [on] when chosen, [choosing] while any row is; [toggle] null if it can't be chosen. */
@Immutable
class Pick(val on: Boolean, val choosing: Boolean, val toggle: (() -> Unit)?)

@Composable
fun SegRow(
    index: Int,
    count: Int,
    onClick: (() -> Unit)? = null,
    leading: @Composable (() -> Unit)? = null,
    headline: String,
    supporting: String? = null,
    supportingColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    /** Small icons before [supporting], such as a direction arrow and a channel mark. */
    supportingLead: @Composable (RowScope.() -> Unit)? = null,
    trailing: @Composable (RowScope.() -> Unit)? = null,
    below: @Composable (ColumnScope.() -> Unit)? = null,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    onLongClick: (() -> Unit)? = null,
    /** How many lines [supporting] may take; Settings lets its explanations run in full. */
    supportingLines: Int = 2,
    /** The row opens to show [below] when tapped, even if [below] is null while it is closed. */
    opens: Boolean = false,
    /** For a row that can be chosen with others: a long-press chooses it, taps do while choosing, and it shows a check. */
    pick: Pick? = null,
    /** Words to show in bold wherever they occur in [supporting], such as what a search matched. */
    highlight: String = "",
) {
    if (pick != null) {
        val l = leading
        return SegRow(
            index = index, count = count,
            onClick = if (pick.choosing) pick.toggle ?: {} else onClick,
            leading = l?.let { { DoneAvatar(pick.on, label = "Selected") { it() } } },
            headline = headline, supporting = supporting, supportingColor = supportingColor, supportingLead = supportingLead,
            trailing = trailing, below = below, modifier = modifier,
            color = if (pick.on) MaterialTheme.colorScheme.secondaryContainer else color,
            onLongClick = pick.toggle ?: onLongClick, supportingLines = supportingLines, opens = opens, highlight = highlight,
        )
    }
    // A row that opens takes taps on its header only: a ripple across the whole row is sized when it starts,
    // so it hangs as a round blob over the part that opens.
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val markedSupporting = remember(supporting, highlight) { marked(supporting.orEmpty(), highlight) }
    val headOnly = onClick != null && (opens || below != null)
    val click = onClick?.let { Modifier.combinedClickable(interactionSource = interaction, indication = androidx.compose.material3.ripple(), onClick = it, onLongClick = onLongClick) } ?: Modifier
    val body: @Composable () -> Unit = {
        Column(if (headOnly) Modifier else Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = (if (headOnly) click.padding(horizontal = 14.dp, vertical = 10.dp) else Modifier).heightIn(min = 44.dp)) {
                if (leading != null) {
                    leading()
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(headline, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (supportingLead != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CompositionLocalProvider(LocalContentColor provides supportingColor) { supportingLead() }
                        if (!supporting.isNullOrEmpty()) Text(markedSupporting, style = MaterialTheme.typography.bodyMedium, color = supportingColor, maxLines = supportingLines, overflow = TextOverflow.Ellipsis)
                    } else if (supporting != null) {
                        Text(markedSupporting, style = MaterialTheme.typography.bodyMedium, color = supportingColor, maxLines = supportingLines, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (trailing != null) {
                    Spacer(Modifier.width(8.dp))
                    trailing()
                }
            }
            if (below != null) {
                if (headOnly) Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp)) { below() } else below()
            }
        }
    }
    // Pressing a row rounds it off and sinks it slightly, as on the desktop page; when rows come and go,
    // the corners of the ones next to them follow instead of jumping.
    val pressed by interaction.collectIsPressedAsState()
    val spatial = MaterialTheme.motionScheme.fastSpatialSpec<Dp>()
    val top by animateDpAsState(if (pressed || index == 0) Corner.lgPlus else Corner.xs, spatial, label = "top")
    val bottom by animateDpAsState(if (pressed || index == count - 1) Corner.lgPlus else Corner.xs, spatial, label = "bottom")
    val sink by animateFloatAsState(if (pressed) 0.98f else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "sink")
    val outer = modifier
        .fillMaxWidth()
        .padding(bottom = SegGap)
        .graphicsLayer { scaleX = sink; scaleY = sink }
    val shape = segShape(top, bottom)
    Surface(
        color = color, shape = shape, content = body,
        modifier = if (onClick == null) outer else outer.clip(shape).then(if (headOnly) Modifier else click),
    )
}

/** Connected button group for picking one option. [fill] spreads the buttons across the width. */
@Composable
fun Connected(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, fill: Boolean = true) {
    val haptic = LocalHapticFeedback.current
    val row = if (fill) modifier.fillMaxWidth() else modifier.horizontalScroll(rememberScrollState())
    Row(row, horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        options.forEachIndexed { i, label ->
            ToggleButton(
                checked = i == selected,
                onCheckedChange = { haptic.performHapticFeedback(HapticFeedbackType.VirtualKey); onSelect(i) },
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = if (fill) Modifier.weight(1f) else Modifier,
            ) {
                Text(label, maxLines = 1)
            }
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmallEmphasized,
        color = MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.Bold,
        modifier = modifier.padding(start = 6.dp, top = 14.dp, bottom = 8.dp),
    )
}

/** Search-and-pick dialog used wherever a person has to be chosen. */
/**
 * Pick a person. With [many], the dialog stays open for the next one: the search clears, the person
 * picked leaves the list, and a check with their name pops up so you can see it worked.
 */
@Composable
fun PersonPickerDialog(
    title: String, people: List<Person>, tiers: List<Tier>, onPick: (Person) -> Unit, onDismiss: () -> Unit, many: Boolean = false,
    hint: String = "Name or nickname",
    /** People waiting on you, most pressing first: listed before everyone else, marked as waiting. */
    waiting: List<Long> = emptyList(),
    /** Shown above the search for what is typed; returns whether it showed anything, which hides "No one matches". */
    extra: @Composable ColumnScope.(q: String) -> Boolean = { false },
) {
    var q by remember { mutableStateOf("") }
    // The people you pick most often come first, so the usual few are at the top without typing.
    val settings = dev.pcrm.data.Settings.get(LocalContext.current)
    // Whoever is waiting on you comes before them, in the order Home lists them.
    val shown = remember(q, people, waiting) {
        val rank = waiting.withIndex().associate { (i, id) -> id to i }
        settings.byPicks(people.filter { dev.pcrm.data.nameHit(it, q) }).sortedBy { rank[it.id] ?: Int.MAX_VALUE }
    }
    val added = remember { mutableStateListOf<String>() }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val now = remember { System.currentTimeMillis() }
    val tierById = remember(tiers) { tiers.associateBy { it.id } }
    // Full screen and laid out like a search on People: a title bar, the matches as cards, and the
    // search floating along the bottom, above the keyboard and under your thumb.
    Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // The dialog has its own window; give its status bar icons the right shade for the surface behind them.
        val view = androidx.compose.ui.platform.LocalView.current
        val lightBars = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        SideEffect {
            (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.let { w ->
                androidx.core.view.WindowCompat.getInsetsController(w, view).isAppearanceLightStatusBars = lightBars
            }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize()) {
                    // One small row in a short window, as in split screen, so the matches keep the room.
                    AdaptiveTopAppBar(
                        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        subtitle = {
                            val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                            val pop = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
                            androidx.compose.animation.AnimatedContent(
                                added.size,
                                transitionSpec = {
                                    (androidx.compose.animation.fadeIn(fade) + androidx.compose.animation.scaleIn(pop, initialScale = 0.8f)) togetherWith
                                        androidx.compose.animation.fadeOut(fade)
                                },
                                label = "added",
                            ) { n ->
                                if (n == 0) Text(dev.pcrm.data.peopleCount(people.size))
                                else Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(androidx.compose.material.icons.Icons.Default.Check, contentDescription = null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Added ${added[n - 1]}" + if (n > 1) " · $n so far" else "", maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        },
                        navigationIcon = {
                            IconButton(shapes = IconButtonDefaults.shapes(), onClick = onDismiss) {
                                Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                        },
                        actions = {
                            if (many && added.isNotEmpty()) Button(shapes = ButtonDefaults.shapes(), onClick = onDismiss, modifier = Modifier.padding(end = 8.dp)) { Text("Done") }
                        },
                    )
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val extraShown = extra(q)
                        if (shown.isEmpty() && !extraShown) EmptyState(
                            Icons.Default.Search, "No one matches", "Try part of a name or a nickname.",
                            shape = MaterialShapes.Clover4Leaf,
                        )
                    }
                    // Whoever is waiting on you, then everyone else, most picked first.
                    val groups = remember(shown, waiting) {
                        val (w, rest) = shown.partition { it.id in waiting }
                        listOf("Waiting on you" to w, (if (w.isEmpty()) "" else "Everyone") to rest).filter { it.second.isNotEmpty() }
                    }
                    LazyColumn(
                        Modifier
                            .weight(1f)
                            .imePadding()
                            .padding(horizontal = 6.dp)
                            .padding(bottom = 4.dp)
                            .clip(RoundedCornerShape(Corner.xl))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow),
                        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 8.dp, bottom = ListEnd),
                    ) {
                        groups.forEach { (header, group) ->
                            if (header.isNotEmpty()) stickyHeader(key = "h$header") { PinnedHeader(header, if (header == "Waiting on you") group.size else null) }
                            itemsIndexed(group, key = { _, p -> p.id }) { i, p ->
                                val tier = p.tierId?.let { tierById[it] }
                                SegRow(
                                    index = i, count = group.size,
                                    modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                                    onClick = {
                                        if (many) {
                                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                            added += firstName(p.name)
                                            q = ""
                                        }
                                        settings.picked(p.id)
                                        onPick(p)
                                    },
                                    leading = { Avatar(p.name, tier?.color, photo = p.photoUri) },
                                    headline = p.name,
                                    supporting = listOfNotNull(
                                        p.nickname.ifBlank { null },
                                    ).plus(personSummary(p, tier, now)).joinToString(" · "),
                                )
                            }
                        }
                    }
                }
                // Focused on opening, so the keyboard is up and you can type a name straight away.
                val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                val (bg, fg) = pillColors(false)
                Surface(
                    shape = CircleShape, shadowElevation = 6.dp, color = bg, contentColor = fg,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(16.dp)
                        .fillMaxWidth(),
                ) {
                    SearchPill(q, { q = it }, hint, Modifier.fillMaxWidth().focusRequester(focus), container = Color.Transparent)
                }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            }
        }
    }
}

@Composable
fun TierPickerDialog(tiers: List<Tier>, current: Long?, onPick: (Long?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tier") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                (tiers.map<Tier, Tier?> { it } + null).forEach { t ->
                    Surface(onClick = { onPick(t?.id) }, color = Color.Transparent, shape = RoundedCornerShape(Corner.md)) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = t?.id == current, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            TierChip(t)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text("Close") } },
    )
}

// ---- Time ----

private val clockFmt = DateTimeFormatter.ofPattern("HH:mm")
private val dateFmt = DateTimeFormatter.ofPattern("EEE d MMM")

private fun localDate(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()

fun clock(at: Long): String = clockFmt.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))

/** "14:02–14:31" for a run of messages; one time when they all fall in the same minute. */
fun clockSpan(from: Long, to: Long): String = clock(from).let { a -> clock(to).let { b -> if (a == b) a else "$a–$b" } }

fun dayLabel(at: Long, now: Long): String {
    val d = localDate(at)
    val today = localDate(now)
    return when (d) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        today.plusDays(1) -> "Tomorrow"
        else -> dateFmt.format(d)
    }
}

/** Short age such as "5m", "3h", "16d", "3w", "4mo". */
fun age(at: Long, now: Long): String {
    val ms = (now - at).coerceAtLeast(0)
    val min = ms / 60_000
    val days = ms / DAY_MS
    return when {
        min < 1 -> "now"
        min < 60 -> "${min}m"
        min < 24 * 60 -> "${min / 60}h"
        days < 14 -> "${days}d"
        days < 70 -> "${days / 7}w"
        else -> "${days / 30}mo"
    }
}

/** "Last contacted 3d ago", or "Not contacted yet"; [lower] for use mid-sentence. */
fun contactedLine(p: Person, now: Long, lower: Boolean = false): String =
    (if (p.lastContactAt == null) "Not contacted yet" else "Last contacted ${lastContacted(p, now)}")
        .let { if (lower) it.replaceFirstChar(Char::lowercase) else it }

/** Under a person's name in lists: their tier (or Skipped) and when you last talked. */
fun personSummary(p: Person, tier: Tier?, now: Long): List<String> =
    listOfNotNull(tier?.name ?: if (p.skipped) "Skipped" else null, if (p.lastContactAt == null) "not contacted yet" else "talked ${lastContacted(p, now)}")

fun lastContacted(p: Person, now: Long): String =
    p.lastContactAt?.let { if (now - it < 60_000) "just now" else "${age(it, now)} ago" } ?: "never"

/** "04-17" as "17 April", "1990-04-17" as "17 April 1990". */
fun birthdayText(date: String): String = runCatching {
    val mmdd = date.takeLast(5)
    val year = if (date.length > 5) date.take(4).toInt() else null
    DateTimeFormatter.ofPattern(if (year != null) "d MMMM yyyy" else "d MMMM")
        .format(LocalDate.of(year ?: 2000, mmdd.substringBefore('-').toInt(), mmdd.substringAfter('-').toInt()))
}.getOrDefault(date)

fun cadenceLabel(days: Int): String = when (days) {
    0 -> "No cadence"
    1 -> "Daily"
    7 -> "Weekly"
    14 -> "Every 2 weeks"
    30 -> "Monthly"
    60 -> "Every 2 months"
    90 -> "Quarterly"
    180 -> "Every 6 months"
    365 -> "Yearly"
    else -> "Every $days days"
}

/** The search field used on People and in the log sheet: a filled pill with no underline. */
/** An icon on a 44dp tile shaped like [Avatar], so rows with an icon line up with rows with a person. */
@Composable
fun IconBadge(content: @Composable () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(44.dp * 0.3f)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
fun SearchPill(
    value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    /** When set, the ✕ shows even when empty, and closes the search then. */
    onClose: (() -> Unit)? = null,
) {
    TextField(
        value = value, onValueChange = onValueChange, singleLine = true,
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = if (value.isNotEmpty() || onClose != null) ({
            IconButton(shapes = IconButtonDefaults.shapes(), onClick = { if (value.isNotEmpty()) onValueChange("") else onClose?.invoke() }) {
                Icon(Icons.Default.Close, contentDescription = if (value.isNotEmpty()) "Clear search" else "Close search")
            }
        }) else null,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = container,
            unfocusedContainerColor = container,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = modifier,
    )
}

/**
 * Everything waiting on you, in the one order Home, the widget and the person picker share: plans to confirm,
 * calls to return and messages to answer (newest first), birthdays and dates (soonest first), then the people
 * most overdue.
 */
fun pendingOrder(pending: List<PendingItem>, tiers: Map<Long, Tier>, now: Long): List<PendingItem> =
    pending.sortedWith(
        compareBy<PendingItem> {
            when (it.kind) {
                PendingKind.PLAN -> 0
                PendingKind.CALL_BACK -> 1
                PendingKind.TEXT_BACK -> 2
                PendingKind.BIRTHDAY, PendingKind.DATE -> 3
                PendingKind.REACH_OUT -> 4
            }
        }.thenBy {
            when (it.kind) {
                PendingKind.BIRTHDAY, PendingKind.DATE -> (it.date?.days ?: 0).toLong()
                PendingKind.REACH_OUT -> -daysLate(it.person, tiers[it.person.tierId ?: -1], now).toLong()
                else -> -it.since
            }
        }
    )

/** Something a list needs you to do, as a tinted card at its top with one button: accounts to match, people to sort. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ActionCard(title: String, body: String, button: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = RoundedCornerShape(Corner.lgPlus),
        modifier = modifier.fillMaxWidth().padding(bottom = 4.dp),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(body, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = onClick, shapes = ButtonDefaults.shapes(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary, contentColor = MaterialTheme.colorScheme.onTertiary),
            ) { Text(button) }
        }
    }
}

/**
 * A phone number the way Google Contacts shows it: "+1 650-555-1234" for a number saved with its country code,
 * the local style for one saved without. Anything it cannot read is shown as it is.
 */
fun formatPhone(ctx: android.content.Context, number: String): String {
    val tm = ctx.getSystemService(android.telephony.TelephonyManager::class.java)
    val iso = (tm?.networkCountryIso?.ifBlank { null } ?: tm?.simCountryIso?.ifBlank { null } ?: java.util.Locale.getDefault().country).uppercase()
    return runCatching { android.telephony.PhoneNumberUtils.formatNumber(number, iso) }.getOrNull() ?: number
}

/**
 * True in a window too short for a large title bar, such as half of a split screen or a phone on its side.
 * Pages then keep their bar to one small row, so what is under it keeps most of the room. Callers recompose only
 * when this flips, not on every pixel of a split-screen divider being dragged.
 */
@Composable
fun shortWindow(): Boolean {
    val window = LocalWindowInfo.current
    val density = LocalDensity.current
    return remember(window, density) { derivedStateOf { with(density) { window.containerSize.height.toDp() } < 500.dp } }.value
}

/**
 * A page's title bar, as in the Claude app: the title on the left in a plain row, the actions as one rounded pill of
 * buttons on the right, and the back button as a round chip. The bar is one fixed height whatever the window.
 */
@Composable
fun AdaptiveTopAppBar(
    title: @Composable () -> Unit,
    subtitle: (@Composable () -> Unit)? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            // The status bar, and at the sides the navigation bar or a camera cutout in landscape.
            .windowInsetsPadding(TopAppBarDefaults.windowInsets)
            .heightIn(min = 64.dp)
            .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (navigationIcon != null) {
            Surface(shape = CircleShape, color = c.surfaceContainerHigh, contentColor = c.onSurface) { navigationIcon() }
            Spacer(Modifier.width(12.dp))
        } else Spacer(Modifier.width(4.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            ProvideTextStyle(MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold, color = c.onSurface)) { title() }
            if (subtitle != null) ProvideTextStyle(MaterialTheme.typography.labelMedium.copy(color = c.onSurfaceVariant)) { subtitle() }
        }
        // As in the mock-up: separate buttons 3dp apart, the outer corners fully round and the inner ones small.
        val group = remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
        CompositionLocalProvider(LocalBarGroup provides group) {
            Row(
                Modifier.onGloballyPositioned { group.value = it.boundsInWindow() },
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
}

/** The shape a dropdown's button takes while its menu is out: a rounded square, instead of a pill. */
@Composable
fun menuShapes(open: Boolean): ButtonShapes {
    // A radius larger than half the height is a pill, so the corners move smoothly from a pill to a rounded square.
    val corner by animateDpAsState(if (open) 14.dp else 28.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "menuCorner")
    return ButtonDefaults.shapes(shape = RoundedCornerShape(corner.coerceAtLeast(0.dp)))
}

/** A text button's fill: none at rest, a lighter tile while its menu is out. */
@Composable
fun menuTextColors(open: Boolean): ButtonColors {
    val c = MaterialTheme.colorScheme
    val rest = androidx.compose.ui.graphics.lerp(c.surfaceContainerHigh, c.onSurface, 0.2f)
    val fill by androidx.compose.animation.animateColorAsState(
        if (open) rest else rest.copy(alpha = 0f), MaterialTheme.motionScheme.fastEffectsSpec(), label = "menuFill",
    )
    return ButtonDefaults.textButtonColors(containerColor = fill)
}

/** Where the page bar's group of buttons sits on screen, so each [BarButton] can tell whether it is at an end of it. */
val LocalBarGroup = compositionLocalOf<MutableState<androidx.compose.ui.geometry.Rect>?> { null }

/**
 * A button's corners: round at the ends of its group and small inside it, all four squaring to the same moderate radius
 * as [morph] goes from 0 to 1 (while it is pressed, or while its menu is out).
 */
private class BarShape(val morph: () -> Float, val first: () -> Boolean, val last: () -> Boolean) : Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density): androidx.compose.ui.graphics.Outline {
        val end = with(density) { 22.dp.toPx() }
        val inner = with(density) { 6.dp.toPx() }
        val open = with(density) { 12.dp.toPx() }
        val k = morph()
        val limit = size.minDimension / 2
        fun radius(isEnd: Boolean) = androidx.compose.ui.util.lerp(if (isEnd) end else inner, open, k).coerceIn(0f, limit)
        val f = first(); val l = last()
        return androidx.compose.ui.graphics.Outline.Rounded(
            androidx.compose.ui.geometry.RoundRect(
                0f, 0f, size.width, size.height,
                topLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(radius(f)),
                topRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(radius(l)),
                bottomRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(radius(l)),
                bottomLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(radius(f)),
            ),
        )
    }
}

/**
 * One button in a page bar's action group: a 48 by 44 chip with round outer ends and small inner corners. While it is
 * pressed, and while [checked] (its menu is out), all four corners spring to the same radius, and when checked its fill
 * turns lighter; both spring back after.
 */
@Composable
fun BarButton(onClick: () -> Unit, modifier: Modifier = Modifier, checked: Boolean = false, content: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val group = LocalBarGroup.current
    var mine by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val morph = animateFloatAsState(if (pressed || checked) 1f else 0f, motion.fastSpatialSpec(), label = "barMorph")
    val fill by androidx.compose.animation.animateColorAsState(
        if (checked) androidx.compose.ui.graphics.lerp(c.surfaceContainerHigh, c.onSurface, 0.2f) else c.surfaceContainerHigh,
        motion.fastEffectsSpec(), label = "barFill",
    )
    val shape = remember(group) {
        BarShape(
            morph = { morph.value },
            first = { group != null && mine.left - group.value.left < 2f },
            last = { group != null && group.value.right - mine.right < 2f },
        )
    }
    Surface(
        onClick = onClick, interactionSource = interaction, shape = shape, color = fill, contentColor = c.onSurface,
        modifier = modifier.size(width = 48.dp, height = 44.dp).trackBounds { mine = it },
    ) { Box(contentAlignment = Alignment.Center) { content() } }
}

private fun Modifier.trackBounds(set: (androidx.compose.ui.geometry.Rect) -> Unit): Modifier =
    this.onGloballyPositioned { set(it.boundsInWindow()) }

/** How a bar or buttons floating over the bottom of a page come in: rising from the bottom edge. */
@Composable
fun floatUpIn(): EnterTransition =
    fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) + slideInVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) { it }

/** How they leave again: sinking back below the bottom edge, quicker than they came. */
@Composable
fun sinkDownOut(): ExitTransition =
    fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) + slideOutVertically(MaterialTheme.motionScheme.fastSpatialSpec()) { it }

/** Free text the user writes to themselves (notes, next time, reminder notes): start each sentence with a capital. */
val SentenceKeyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)

/**
 * For a text field inside a scrolling column or sheet: while it has focus, keep scrolling it into view as the
 * keyboard slides up, so the field is never left hidden behind the keyboard. The keyboard's height is followed
 * inside the effect, so its animation doesn't recompose the page around the field.
 */
@Composable
fun Modifier.keepAboveKeyboard(): Modifier {
    val bring = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(focused, ime, density) {
        if (focused) snapshotFlow { ime.getBottom(density) }
            .filter { it > 0 }
            .collectLatest { runCatching { bring.bringIntoView() } }
    }
    return this
        .bringIntoViewRequester(bring)
        .onFocusChanged { focused = it.hasFocus }
}
