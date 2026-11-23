@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package dev.pcrm.ui

import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import dev.pcrm.data.DAY_MS
import dev.pcrm.data.Person
import dev.pcrm.data.Tier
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
    return with(shared) { this@sharedAvatar.sharedElement(rememberSharedContentState("av-$key"), anim) }
}

@Composable
fun PcrmTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    MaterialExpressiveTheme(colorScheme = scheme, content = content)
}

const val TIER_COLOR_COUNT = 5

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

fun firstName(name: String): String = name.substringBefore(' ')

private val photoCache = LruCache<String, ImageBitmap>(300)

/** Loads a contact's thumbnail photo; null while loading or when there is none. */
@Composable
fun rememberPhoto(uri: String?): ImageBitmap? {
    if (uri == null) return null
    val ctx = LocalContext.current.applicationContext
    val photo by produceState(photoCache.get(uri), uri) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
                }.getOrNull()
            }?.also { photoCache.put(uri, it) }
        }
    }
    return photo
}

/** Contact photo, or initials when there is none, in the theme's rounded box (12dp corners at 40dp). */
@Composable
fun Avatar(name: String, colorIndex: Int?, size: Dp = 44.dp, photo: String? = null, modifier: Modifier = Modifier) {
    val (bg, fg) = tierColors(colorIndex)
    val shape: Shape = RoundedCornerShape(size * 0.3f)
    val bitmap = rememberPhoto(photo)
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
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
        late > 0 && (late <= 3 || late * 4 <= cadenceDays) -> c.tertiaryContainer to c.onTertiaryContainer
        else -> c.errorContainer to c.onErrorContainer
    }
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
fun PinnedHeader(title: String, count: Int?, modifier: Modifier = Modifier, urgent: Boolean = false) {
    val c = MaterialTheme.colorScheme
    Surface(color = c.surface, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 6.dp, end = 4.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title, style = MaterialTheme.typography.titleSmallEmphasized,
                color = if (urgent) c.error else c.primary, modifier = Modifier.weight(1f),
            )
            if (count != null) {
                if (urgent) CountPill(count, c.errorContainer, c.onErrorContainer) else CountPill(count)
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

@Composable
fun SegRow(
    index: Int,
    count: Int,
    onClick: (() -> Unit)? = null,
    leading: @Composable (() -> Unit)? = null,
    headline: String,
    supporting: String? = null,
    supportingColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    trailing: @Composable (RowScope.() -> Unit)? = null,
    below: @Composable (ColumnScope.() -> Unit)? = null,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
) {
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 44.dp)) {
                if (leading != null) {
                    leading()
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(headline, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (supporting != null) {
                        Text(supporting, style = MaterialTheme.typography.bodyMedium, color = supportingColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (trailing != null) {
                    Spacer(Modifier.width(8.dp))
                    trailing()
                }
            }
            if (below != null) below()
        }
    }
    // Pressing a row rounds it off and sinks it slightly, as on the desktop page; when rows come and go,
    // the corners of the ones next to them follow instead of jumping.
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val spatial = MaterialTheme.motionScheme.fastSpatialSpec<Dp>()
    val top by animateDpAsState(if (pressed || index == 0) Corner.lgPlus else Corner.xs, spatial, label = "top")
    val bottom by animateDpAsState(if (pressed || index == count - 1) Corner.lgPlus else Corner.xs, spatial, label = "bottom")
    val sink by animateFloatAsState(if (pressed) 0.98f else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "sink")
    val outer = modifier
        .fillMaxWidth()
        .padding(bottom = SegGap)
        .graphicsLayer { scaleX = sink; scaleY = sink }
    if (onClick != null) Surface(onClick = onClick, color = color, shape = segShape(top, bottom), interactionSource = interaction, modifier = outer, content = body)
    else Surface(color = color, shape = segShape(top, bottom), modifier = outer, content = body)
}

/** Connected button group for picking one option. [fill] spreads the buttons across the width. */
@Composable
fun Connected(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, fill: Boolean = true) {
    val row = if (fill) modifier.fillMaxWidth() else modifier.horizontalScroll(rememberScrollState())
    Row(row, horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        options.forEachIndexed { i, label ->
            ToggleButton(
                checked = i == selected,
                onCheckedChange = { onSelect(i) },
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
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 6.dp, top = 14.dp, bottom = 8.dp),
    )
}

/** Search-and-pick dialog used wherever a person has to be chosen. */
/**
 * Pick a person. With [many], the dialog stays open for the next one: the search clears, the person
 * picked leaves the list, and a check with their name pops up so you can see it worked.
 */
@Composable
fun PersonPickerDialog(title: String, people: List<Person>, tiers: List<Tier>, onPick: (Person) -> Unit, onDismiss: () -> Unit, many: Boolean = false) {
    var q by remember { mutableStateOf("") }
    val shown = remember(q, people) { people.filter { dev.pcrm.data.nameHit(it, q) } }
    val added = remember { mutableStateListOf<String>() }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(Corner.xl), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(20.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmallEmphasized)
                androidx.compose.animation.AnimatedVisibility(
                    visible = added.isNotEmpty(),
                    enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
                ) {
                    androidx.compose.animation.AnimatedContent(
                        targetState = added.size,
                        transitionSpec = {
                            (androidx.compose.animation.scaleIn(initialScale = 0.6f, animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = 500f)) +
                                androidx.compose.animation.fadeIn()) togetherWith androidx.compose.animation.fadeOut()
                        },
                        label = "added",
                    ) { n ->
                        if (n == 0) return@AnimatedContent
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = RoundedCornerShape(50), modifier = Modifier.padding(top = 10.dp),
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(androidx.compose.material.icons.Icons.Default.Check, contentDescription = null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "Added ${added[n - 1]}" + if (n > 1) " · $n so far" else "",
                                    style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = q, onValueChange = { q = it }, singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    placeholder = { Text("Name or nickname") }, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(shown, key = { it.id }) { p ->
                        val tier = tiers.firstOrNull { it.id == p.tierId }
                        Surface(
                            onClick = {
                                if (many) {
                                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm)
                                    added += firstName(p.name)
                                    q = ""
                                }
                                onPick(p)
                            },
                            color = Color.Transparent, shape = RoundedCornerShape(Corner.md), modifier = Modifier.animateItem(),
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Avatar(p.name, tier?.color, 36.dp, photo = p.photoUri)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (p.nickname.isNotBlank()) Text(
                                        p.nickname, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (tier != null) TierChip(tier)
                            }
                        }
                    }
                }
                if (shown.isEmpty()) Text("No one matches.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text(if (many && added.isNotEmpty()) "Done" else "Cancel") }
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
            Column {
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
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

// ---- Time ----

private val clockFmt = DateTimeFormatter.ofPattern("HH:mm")
private val dateFmt = DateTimeFormatter.ofPattern("EEE d MMM")

private fun localDate(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()

fun clock(at: Long): String = clockFmt.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))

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
@Composable
fun SearchPill(
    value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
) {
    TextField(
        value = value, onValueChange = onValueChange, singleLine = true,
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = if (value.isNotEmpty()) ({
            IconButton(onClick = { onValueChange("") }) { Icon(Icons.Default.Close, contentDescription = "Clear search") }
        }) else null,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = modifier,
    )
}
