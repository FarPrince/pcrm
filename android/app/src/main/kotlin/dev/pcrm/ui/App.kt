@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class, androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package dev.pcrm.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.People
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pcrm.AppViewModel
import dev.pcrm.LogTarget
import dev.pcrm.Screen
import dev.pcrm.SwipeAction
import dev.pcrm.data.Channel
import dev.pcrm.data.DAY_MS
import dev.pcrm.data.Direction
import dev.pcrm.data.InteractionRow
import dev.pcrm.data.PendingItem
import dev.pcrm.data.PendingKind
import dev.pcrm.data.Person
import dev.pcrm.data.Source
import dev.pcrm.data.Tier
import dev.pcrm.data.daysLate
import dev.pcrm.data.MarkKey
import dev.pcrm.data.dateLine
import dev.pcrm.data.queueOrder
import dev.pcrm.data.searchHit
import dev.pcrm.data.upcomingPlans
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

@Composable
fun PcrmRoot(vm: AppViewModel) {
    val snackbar = remember { SnackbarHostState() }
    val undo by vm.undo.collectAsState()
    LaunchedEffect(undo) {
        val token = undo ?: return@LaunchedEffect
        // A contact logged from a widget a while ago should not pop up now.
        if (System.currentTimeMillis() - token.at > 20_000) {
            vm.clearUndo(token)
            return@LaunchedEffect
        }
        val result = snackbar.showSnackbar(token.message, actionLabel = "Undo", duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) vm.performUndo(token) else vm.clearUndo(token)
    }
    val notice = vm.notice
    LaunchedEffect(notice) {
        val n = notice ?: return@LaunchedEffect
        val result = snackbar.showSnackbar(n.message, actionLabel = if (n.undo != null) "Undo" else null, duration = SnackbarDuration.Short)
        if (result == SnackbarResult.ActionPerformed) n.undo?.invoke()
        if (vm.notice === n) vm.notice = null
    }
    // Predictive back: while you swipe, the screen underneath shows through and the one on top shrinks
    // with your finger; let go to go back, or swipe away to stay.
    val target = vm.stack.last() to vm.stack.size
    val seek = remember { SeekableTransitionState(target) }
    LaunchedEffect(target) { seek.animateTo(target) }
    PredictiveBackHandler(enabled = vm.stack.size > 1) { progress ->
        val previous = vm.stack[vm.stack.lastIndex - 1] to vm.stack.size - 1
        try {
            progress.collect { seek.seekTo(it.progress, targetState = previous) }
            vm.back()
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            seek.animateTo(seek.currentState)
            throw e
        }
    }
    val transition = rememberTransition(seek, label = "screen")
    val motion = MaterialTheme.motionScheme

    Box(Modifier.fillMaxSize()) {
        // Opening a screen grows it in over the last; going back shrinks it away. A contact opened from a row
        // brings that row's avatar with it.
        SharedTransitionLayout {
            transition.AnimatedContent(
                contentKey = { it.first },
                transitionSpec = {
                    val forward = targetState.second >= initialState.second
                    val enter = fadeIn(motion.defaultEffectsSpec()) +
                        scaleIn(motion.defaultSpatialSpec(), initialScale = if (forward) 0.94f else 1.04f)
                    val exit = fadeOut(motion.fastEffectsSpec()) +
                        scaleOut(motion.defaultSpatialSpec(), targetScale = if (forward) 1.04f else 0.9f)
                    (enter togetherWith exit).apply { targetContentZIndex = if (forward) 1f else 0f }
                },
            ) { (screen, _) ->
                CompositionLocalProvider(LocalShared provides this@SharedTransitionLayout, LocalScreenAnim provides this) {
                    Surface(color = MaterialTheme.colorScheme.surface) {
                        when (screen) {
                            Screen.Home -> HomeScreen(vm)
                            is Screen.Contact -> ContactScreen(vm, screen.id, screen.from)
                            Screen.Match -> MatchScreen(vm)
                            is Screen.TierEditor -> TierEditorScreen(vm, screen.tierId)
                            Screen.Assign -> AssignScreen(vm)
                            Screen.Settings -> SettingsScreen(vm)
                        }
                    }
                }
            }
        }
        // Above the navigation bar on Home, and above the Log contact button too when it is showing.
        val onHome = vm.stack.last() == Screen.Home
        val lift by androidx.compose.animation.core.animateDpAsState(
            when {
                onHome && vm.tab == 0 -> 160.dp
                onHome -> 88.dp
                else -> 16.dp
            },
            motion.defaultSpatialSpec(), label = "snackbar",
        )
        SnackbarHost(
            snackbar,
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = lift),
        )
    }
    vm.logTarget?.let { LogSheet(vm, it) }
}

private class Dest(val title: String, val selected: ImageVector, val unselected: ImageVector)

private val dests = listOf(
    Dest("Recent", Icons.Filled.History, Icons.Outlined.History),
    Dest("Tiers", Icons.Filled.Layers, Icons.Outlined.Layers),
    Dest("Pending", Icons.Filled.Inbox, Icons.Outlined.Inbox),
    Dest("People", Icons.Filled.People, Icons.Outlined.People),
)

@Composable
private fun HomeScreen(vm: AppViewModel) {
    val pending by vm.pending.collectAsState()
    // One scroll position per tab, kept while you are on another tab; tapping the tab you are on scrolls to the top.
    val lists = List(dests.size) { rememberLazyListState() }
    val scope = rememberCoroutineScope()
    val bar = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    fun go(i: Int) {
        if (vm.tab == i) scope.launch { lists[i].animateScrollToItem(0) }
        else vm.tab = i
    }
    Scaffold(
        modifier = Modifier.nestedScroll(bar.nestedScrollConnection),
        topBar = {
            MediumFlexibleTopAppBar(
                title = { Text(dests[vm.tab].title) },
                subtitle = if (vm.tab == 2 && pending.isNotEmpty()) ({ Text("${pending.size} waiting on you") }) else null,
                actions = {
                    IconButton(onClick = { vm.open(Screen.Settings) }, shapes = IconButtonDefaults.shapes()) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                    }
                },
                scrollBehavior = bar,
            )
        },
        bottomBar = {
            ShortNavigationBar {
                dests.forEachIndexed { i, d ->
                    val selected = vm.tab == i
                    ShortNavigationBarItem(
                        selected = selected, onClick = { go(i) },
                        icon = {
                            BadgedBox(badge = { if (i == 2 && pending.isNotEmpty()) Badge { Text(pending.size.toString()) } }) {
                                Icon(if (selected) d.selected else d.unselected, contentDescription = null)
                            }
                        },
                        label = { Text(d.title) },
                    )
                }
            }
        },
        floatingActionButton = {
            // Shrinks to its icon once you scroll down Recent, and only Recent has it.
            val atTop by remember { derivedStateOf { lists[0].firstVisibleItemIndex == 0 } }
            ExtendedFloatingActionButton(
                onClick = { vm.logTarget = LogTarget(null) },
                expanded = atTop,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Log contact") },
                modifier = Modifier.animateFloatingActionButton(visible = vm.tab == 0, alignment = Alignment.BottomEnd),
            )
        },
    ) { pad ->
        // Fade through between tabs: the old one sinks away quickly, the new one rises in.
        AnimatedContent(
            targetState = vm.tab,
            transitionSpec = {
                (fadeIn(tween(260, delayMillis = 90, easing = EmphasizedDecelerate)) +
                    scaleIn(tween(260, delayMillis = 90, easing = EmphasizedDecelerate), initialScale = 0.96f)) togetherWith
                    (fadeOut(tween(130, easing = EmphasizedAccelerate)) + scaleOut(tween(130, easing = EmphasizedAccelerate), targetScale = 0.98f))
            },
            label = "tab",
            modifier = Modifier
                .padding(pad)
                .fillMaxSize(),
        ) { tab ->
            when (tab) {
                0 -> RecentTab(vm, lists[0])
                1 -> TiersTab(vm, lists[1])
                2 -> PendingTab(vm, pending, lists[2])
                else -> PeopleTab(vm, lists[3])
            }
        }
    }
}

private val EmphasizedDecelerate = androidx.compose.animation.core.CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val EmphasizedAccelerate = androidx.compose.animation.core.CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

// ---- Recent ----

private val recentFilters = listOf<Pair<String, Channel?>>(
    "All" to null, "Calls" to Channel.CALL, "SMS" to Channel.SMS,
    "WhatsApp" to Channel.WHATSAPP, "Instagram" to Channel.INSTAGRAM,
)

private fun describe(r: InteractionRow): String {
    val what = when {
        r.source == Source.TAP -> "Opened chat"
        r.source == Source.MANUAL && r.direction == Direction.IN -> "To reply"
        r.direction == Direction.OUT -> "Outgoing"
        r.direction == Direction.IN -> "Incoming"
        else -> "Missed"
    }
    return "${r.channel.label} · $what"
}

@Composable
private fun RecentTab(vm: AppViewModel, list: LazyListState) {
    val recent by vm.recent.collectAsState()
    val accounts by vm.accounts.collectAsState()
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val now by vm.now.collectAsState()
    var filter by rememberSaveable { mutableIntStateOf(0) }

    val unmatched = accounts.count { it.personId == null && !it.isGroup && !it.ignored }
    val channel = recentFilters[filter].second
    val rows = remember(recent, channel) { recent.filter { channel == null || it.channel == channel } }
    val groups = remember(rows, now) { rows.groupBy { dayLabel(it.at, now) } }
    val tierColor = remember(people, tiers) {
        val byTier = tiers.associate { it.id to it.color }
        people.associate { it.id to it.tierId?.let { t -> byTier[t] } }
    }
    val photos = remember(people) { people.associate { it.id to it.photoUri } }

    LazyColumn(state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp)) {
        item {
            Connected(recentFilters.map { it.first }, filter, { filter = it }, fill = false)
        }
        if (unmatched > 0) {
            item(key = "unmatched") {
                Surface(
                    onClick = { vm.open(Screen.Match) },
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    shape = RoundedCornerShape(Corner.lgPlus),
                    modifier = Modifier
                        .animateItem()
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (unmatched == 1) "1 account to match" else "$unmatched accounts to match", style = MaterialTheme.typography.titleMedium)
                            Text("Link them to contacts so their messages count", style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { vm.open(Screen.Match) }, shapes = ButtonDefaults.shapes(),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary, contentColor = MaterialTheme.colorScheme.onTertiary),
                        ) { Text("Match") }
                    }
                }
            }
        }
        if (rows.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    Icons.Outlined.History, "Nothing here yet",
                    "Calls and SMS appear once you allow access. WhatsApp and Instagram appear from the moment notification access is on.",
                    shape = MaterialShapes.Cookie9Sided,
                ) { Button(onClick = { vm.open(Screen.Settings) }, shapes = ButtonDefaults.shapes()) { Text("Set up access") } }
            }
        }
        groups.forEach { (day, list) ->
            item(key = "h$day") { SectionTitle(day, Modifier.animateItem()) }
            itemsIndexed(list, key = { _, r -> r.id }) { i, r ->
                val name = r.personName ?: r.accountName ?: "Unknown"
                SegRow(
                    index = i, count = list.size, modifier = Modifier.animateItem(),
                    onClick = { if (r.personId != null) vm.open(Screen.Contact(r.personId, from = "r${r.id}")) else vm.open(Screen.Match) },
                    leading = {
                        Avatar(
                            name, r.personId?.let { tierColor[it] }, photo = r.personId?.let { photos[it] },
                            modifier = Modifier.sharedAvatar(r.personId?.let { "r${r.id}" }),
                        )
                    },
                    headline = name,
                    supporting = if (r.personId == null) "${describe(r)} · not matched" else describe(r),
                    trailing = { Text(clock(r.at), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                )
            }
        }
    }
}

// ---- Tiers ----

@Composable
private fun TiersTab(vm: AppViewModel, list: LazyListState) {
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val now by vm.now.collectAsState()
    val byTier = remember(people) { people.groupBy { it.tierId } }
    val untiered = people.count { it.tierId == null && !it.skipped }
    var reordering by rememberSaveable { mutableStateOf(false) }
    if (reordering) {
        BackHandler { reordering = false }
        ReorderTiers(vm, tiers, byTier) { reordering = false }
        return
    }

    LazyColumn(
        state = list,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(tiers, key = { it.id }) { tier ->
            TierCard(vm, tier, queueOrder(byTier[tier.id].orEmpty(), now), now, Modifier.animateItem())
        }
        item(key = "tools") {
            if (untiered > 0) {
                SegRow(
                    index = 0, count = 2, onClick = { vm.open(Screen.Assign) },
                    headline = if (untiered == 1) "1 person without a tier" else "$untiered people without a tier",
                    supporting = "Sort them into tiers, one tap each",
                )
            }
            val rows = (if (untiered > 0) 1 else 0) + 1 + (if (tiers.size > 1) 1 else 0)
            val first = if (untiered > 0) 1 else 0
            SegRow(
                index = first, count = rows, onClick = { vm.newTier() },
                leading = { Icon(Icons.Default.Add, contentDescription = null) },
                headline = "New tier",
            )
            if (tiers.size > 1) SegRow(
                index = first + 1, count = rows, onClick = { reordering = true },
                leading = { Icon(Icons.Default.Menu, contentDescription = null) },
                headline = "Reorder tiers",
            )
        }
    }
}

/** Hold a tier and drag it, or use the arrows. The new order is saved when you let go. */
@Composable
private fun ReorderTiers(vm: AppViewModel, tiers: List<Tier>, byTier: Map<Long?, List<Person>>, onDone: () -> Unit) {
    var order by remember { mutableStateOf(tiers) }
    // Renames or new tiers from sync while this is open: keep the order you made, take the rest as it comes.
    LaunchedEffect(tiers) {
        val byId = tiers.associateBy { it.id }
        order = order.mapNotNull { byId[it.id] } + tiers.filter { t -> order.none { it.id == t.id } }
    }
    var dragKey by remember { mutableStateOf<Long?>(null) }
    var dragDy by remember { mutableFloatStateOf(0f) }
    val state = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    fun move(from: Int, to: Int) {
        if (from == to || to !in order.indices) return
        order = order.toMutableList().apply { add(to, removeAt(from)) }
    }

    LazyColumn(state = state, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
        item(key = "head") {
            Row(Modifier.padding(start = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Hold and drag, or use the arrows", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onDone) { Text("Done") }
            }
        }
        itemsIndexed(order, key = { _, t -> t.id }) { i, t ->
            val lifted = dragKey == t.id
            val scale by animateFloatAsState(if (lifted) 1.03f else 1f, label = "lift")
            val n = byTier[t.id].orEmpty().size
            Box(
                (if (lifted) Modifier.zIndex(1f) else Modifier.animateItem())
                    .graphicsLayer {
                        translationY = if (lifted) dragDy else 0f
                        scaleX = scale; scaleY = scale
                        shadowElevation = if (lifted) 12f else 0f
                        shape = RoundedCornerShape(Corner.lgPlus); clip = lifted
                    }
                    .pointerInput(t.id) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                dragKey = t.id; dragDy = 0f
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                dragDy += amount.y
                                val items = state.layoutInfo.visibleItemsInfo
                                val cur = items.firstOrNull { it.key == dragKey } ?: return@detectDragGesturesAfterLongPress
                                val mid = cur.offset + dragDy + cur.size / 2f
                                val over = items.firstOrNull { it.key is Long && it.key != dragKey && mid >= it.offset && mid <= it.offset + it.size }
                                if (over != null) {
                                    move(order.indexOfFirst { it.id == dragKey }, order.indexOfFirst { it.id == over.key })
                                    dragDy += cur.offset - over.offset
                                    haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                }
                            },
                            onDragEnd = { dragKey = null; dragDy = 0f; vm.reorderTiers(order.map { it.id }) },
                            onDragCancel = { dragKey = null; dragDy = 0f; vm.reorderTiers(order.map { it.id }) },
                        )
                    },
            ) {
                SegRow(
                    index = i, count = order.size,
                    color = if (lifted) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainer,
                    leading = { Icon(Icons.Default.Menu, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                    headline = t.name,
                    supporting = "${cadenceLabel(t.cadenceDays)} · $n ${if (n == 1) "person" else "people"}",
                    trailing = {
                        TierChip(t.copy(name = "${i + 1}"))
                        IconButton(enabled = i > 0, onClick = { move(i, i - 1); vm.reorderTiers(order.map { it.id }) }) {
                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move ${t.name} up")
                        }
                        IconButton(enabled = i < order.lastIndex, onClick = { move(i, i + 1); vm.reorderTiers(order.map { it.id }) }) {
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move ${t.name} down")
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun TierCard(vm: AppViewModel, tier: Tier, queue: List<Person>, now: Long, modifier: Modifier = Modifier) {
    val (bg, fg) = tierColors(tier.color)
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(Corner.xl), modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 14.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tier.name, style = MaterialTheme.typography.titleLargeEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${cadenceLabel(tier.cadenceDays)} · ${queue.size} ${if (queue.size == 1) "person" else "people"}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalIconButton(
                    onClick = { vm.open(Screen.TierEditor(tier.id)) },
                    shapes = IconButtonDefaults.shapes(),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = bg, contentColor = fg),
                ) {
                    Icon(Icons.Outlined.Edit, contentDescription = "Edit ${tier.name}")
                }
                Spacer(Modifier.width(8.dp))
            }
            Spacer(Modifier.height(10.dp))
            if (queue.isEmpty()) {
                Text(
                    "No one in this tier yet. Use Edit to add people.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            } else {
                LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(queue, key = { _, p -> p.id }) { i, p ->
                        val late = daysLate(p, tier, now)
                        Surface(onClick = { vm.open(Screen.Contact(p.id)) }, color = Color.Transparent, shape = RoundedCornerShape(Corner.lg), modifier = Modifier.animateItem()) {
                            Column(
                                Modifier
                                    .width(72.dp)
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Avatar(p.name, tier.color, 48.dp, emphasis = i == 0, photo = p.photoUri)
                                Text(firstName(p.name), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    when {
                                        now < p.pausedUntil -> "paused"
                                        late > 0 -> "${late}d late"
                                        p.lastContactAt == null -> "never"
                                        else -> age(p.lastContactAt, now)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (late != 0) FontWeight.Bold else FontWeight.Normal,
                                    color = if (late != 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---- Pending ----

private fun ago(at: Long, now: Long) = if (now - at < 60_000) "just now" else "${age(at, now)} ago"

fun pendingDetail(item: PendingItem, tier: Tier?, now: Long): String = when (item.kind) {
    PendingKind.CALL_BACK -> "Missed call · ${ago(item.since, now)}"
    PendingKind.TEXT_BACK -> "${item.channel?.label ?: "Message"} · ${ago(item.since, now)}"
    PendingKind.REACH_OUT -> {
        val late = daysLate(item.person, tier, now)
        (if (late > 0) "${late}d late" else "Never contacted") + (if (late > 0 && item.person.lastContactAt == null) " · never contacted" else "") +
            (tier?.let { " · ${it.name}" } ?: "") + (item.person.rhythmDays?.let { " · usually every ${it}d" } ?: "")
    }
    PendingKind.BIRTHDAY, PendingKind.DATE -> item.date?.let { dateLine(it) } ?: "Date"
    PendingKind.PLAN -> item.plan?.let { "${it.title} · ${planWhen(it.at, now)}" } ?: "Plan"
}

/** Snooze targets: four hours from now, tomorrow at 09:00, a week from now at 09:00. */
private fun snoozeOptions(now: Long): List<Pair<String, Long>> {
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    fun at9(days: Long) = today.plusDays(days).atTime(LocalTime.of(9, 0)).atZone(zone).toInstant().toEpochMilli()
    return listOf("Later today" to now + DAY_MS / 6, "Tomorrow" to at9(1), "Next week" to at9(7))
}

@Composable
private fun PendingTab(vm: AppViewModel, pending: List<PendingItem>, list: LazyListState) {
    val ctx = LocalContext.current
    val phones by vm.phones.collectAsState()
    val numbers = remember(phones) { HashMap<Long, String>().apply { phones.forEach { putIfAbsent(it.personId, it.number) } } }
    val tiers by vm.tiers.collectAsState()
    val now by vm.now.collectAsState()
    var expanded by remember { mutableStateOf<MarkKey?>(null) }
    val plans by vm.plans.collectAsState()
    val people by vm.people.collectAsState()
    val planned = remember(plans, now) { upcomingPlans(plans, now) }
    val byId = remember(people) { people.associateBy { it.id } }
    val sections = listOf(
        "Did it happen?" to listOf(PendingKind.PLAN),
        "Call back" to listOf(PendingKind.CALL_BACK),
        "Text back" to listOf(PendingKind.TEXT_BACK),
        "Birthdays and dates" to listOf(PendingKind.BIRTHDAY, PendingKind.DATE),
        "Reach out" to listOf(PendingKind.REACH_OUT),
    )
    LazyColumn(state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
        if (planned.isNotEmpty()) {
            item(key = "hplanned") { SectionTitle("Planned · ${planned.size}", Modifier.animateItem()) }
            itemsIndexed(planned, key = { _, it -> "plan${it.id}" }) { i, plan ->
                val p = byId[plan.personId]
                SegRow(
                    index = i, count = planned.size, modifier = Modifier.animateItem(), onClick = { vm.open(Screen.Contact(plan.personId)) },
                    leading = { Avatar(p?.name ?: "?", tiers.firstOrNull { it.id == p?.tierId }?.color, photo = p?.photoUri) },
                    headline = p?.name ?: plan.title,
                    supporting = "${plan.title} · ${planWhen(plan.at, now)}" + if (p == null || p.nextTime.isBlank()) "" else "\nNext time: ${p.nextTime}",
                    trailing = { TextButton(onClick = { vm.closePlan(plan, happened = false) }) { Text("Cancel") } },
                )
            }
        }
        if (pending.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    Icons.Default.Check, "All caught up",
                    "No calls to return, messages to answer, birthdays or dates coming up, or people overdue.",
                    shape = MaterialShapes.Sunny, modifier = Modifier.animateItem(),
                )
            }
        }
        sections.forEach { (title, kinds) ->
            val kind = kinds.first()
            val list = pending.filter { it.kind in kinds }.sortedBy {
                when (kind) {
                    PendingKind.REACH_OUT -> it.since
                    PendingKind.BIRTHDAY -> it.date?.days?.toLong() ?: 0 // soonest first
                    else -> -it.since
                }
            }
            if (list.isNotEmpty()) {
                item(key = "h$kind") { SectionTitle("$title · ${list.size}", Modifier.animateItem()) }
                itemsIndexed(list, key = { _, it -> "${it.kind}${it.person.id}${it.ref}" }) { i, item ->
                    val tier = tiers.firstOrNull { it.id == item.person.tierId }
                    val key = MarkKey(item.person.id, item.kind, item.ref)
                    val plan = item.plan
                    if (plan != null) SwipeRow(
                        index = i, count = list.size, modifier = Modifier.animateItem(), distance = vm.swipeDistance.fraction,
                        start = Swipe("Yes", Icons.Default.Check) { vm.closePlan(plan, happened = true) },
                        end = Swipe("No", Icons.Default.Close) { vm.closePlan(plan, happened = false) },
                    ) {
                        SegRow(
                            index = i, count = list.size, onClick = { vm.open(Screen.Contact(item.person.id)) },
                            leading = { Avatar(item.person.name, tier?.color, photo = item.person.photoUri) },
                            headline = item.person.name, supporting = pendingDetail(item, tier, now),
                            trailing = {
                                TextButton(onClick = { vm.closePlan(plan, happened = false) }) { Text("No") }
                                FilledTonalButton(onClick = { vm.closePlan(plan, happened = true) }) { Text("Yes") }
                            },
                        )
                    } else SwipeRow(
                        index = i, count = list.size, modifier = Modifier.animateItem(), distance = vm.swipeDistance.fraction,
                        // What each way does is set in Settings.
                        start = swipeFor(vm, vm.swipeRight, item),
                        end = swipeFor(vm, vm.swipeLeft, item),
                    ) { SegRow(
                        index = i, count = list.size,
                        onClick = { expanded = if (expanded == key) null else key },
                        leading = { Avatar(item.person.name, tier?.color, photo = item.person.photoUri) },
                        headline = item.person.name,
                        supporting = pendingDetail(item, tier, now) + if (item.person.nextTime.isBlank()) "" else "\nNext time: ${item.person.nextTime}",
                        supportingColor = if (kind == PendingKind.REACH_OUT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        trailing = {
                            // The usual answer in one tap: ring back, open the chat they wrote in, or choose how to reach them.
                            val number = numbers[item.person.id]
                            val direct = when {
                                item.kind == PendingKind.CALL_BACK && number != null -> Channel.CALL
                                item.kind == PendingKind.TEXT_BACK && item.channel == Channel.INSTAGRAM && !item.person.igUsername.isNullOrBlank() -> Channel.INSTAGRAM
                                item.kind == PendingKind.TEXT_BACK && item.channel in listOf(Channel.SMS, Channel.WHATSAPP) && number != null -> item.channel
                                else -> null
                            }
                            FilledTonalIconButton(shapes = IconButtonDefaults.shapes(), onClick = {
                                if (direct != null) vm.contactVia(ctx, item.person, direct, number)
                                else vm.logTarget = LogTarget(item.person.id, item.channel, done = item.takeIf { it.date != null })
                            }) {
                                when (direct) {
                                    Channel.CALL -> Icon(Icons.Default.Call, contentDescription = "Call ${item.person.name}")
                                    null -> Icon(Icons.Default.Send, contentDescription = "Contact ${item.person.name}")
                                    else -> Icon(Icons.Default.Email, contentDescription = "Message ${item.person.name} on ${direct.label}")
                                }
                            }
                        },
                        below = if (expanded == key) {
                            { PendingActions(vm, item, now) }
                        } else null,
                    ) }
                }
            }
        }
    }
}

/** One way to swipe a row: [leaves] when the row goes away afterwards, rather than springing back. */
private class Swipe(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val leaves: Boolean = false, val action: () -> Unit)

/** The swipe for a pending row's setting; null when that way is turned off. */
private fun swipeFor(vm: AppViewModel, action: SwipeAction, item: PendingItem): Swipe? {
    fun snooze(i: Int) = Swipe(action.short, Icons.Default.DateRange, leaves = true) { vm.snooze(item, snoozeOptions(System.currentTimeMillis())[i].second) }
    return when (action) {
        SwipeAction.DONE -> Swipe(action.short, Icons.Default.Check) { vm.logTarget = LogTarget(item.person.id, item.channel, done = item.takeIf { it.date != null }) }
        SwipeAction.SNOOZE_LATER -> snooze(0)
        SwipeAction.SNOOZE_TOMORROW -> snooze(1)
        SwipeAction.SNOOZE_WEEK -> snooze(2)
        SwipeAction.DISMISS -> Swipe(action.short, Icons.Default.Close, leaves = true) { vm.dismiss(item) }
        SwipeAction.OPEN -> Swipe(action.short, Icons.Default.Person) { vm.open(Screen.Contact(item.person.id)) }
        SwipeAction.OFF -> null
    }
}

/** A pending row you can swipe right ([start]) or left ([end]); the colour fills in once a swipe will count. */
@Composable
private fun SwipeRow(index: Int, count: Int, start: Swipe?, end: Swipe?, modifier: Modifier = Modifier, distance: Float = 0.35f, content: @Composable () -> Unit) {
    val threshold by rememberUpdatedState(distance)
    val state = rememberSwipeToDismissBoxState(positionalThreshold = { it * threshold })
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val armed = state.targetValue != SwipeToDismissBoxValue.Settled
    LaunchedEffect(armed) { if (armed) haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }
    SwipeToDismissBox(
        state = state,
        modifier = modifier,
        enableDismissFromStartToEnd = start != null,
        enableDismissFromEndToStart = end != null,
        onDismiss = { value ->
            val s = (if (value == SwipeToDismissBoxValue.StartToEnd) start else end) ?: return@SwipeToDismissBox
            s.action()
            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            if (!s.leaves) scope.launch { state.reset() }
        },
        backgroundContent = {
            val fromStart = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            val s = (if (fromStart) start else end) ?: return@SwipeToDismissBox
            val c = MaterialTheme.colorScheme
            val bg by androidx.compose.animation.animateColorAsState(
                when {
                    !armed -> c.surfaceContainerHighest
                    fromStart -> c.primary
                    else -> c.tertiary
                }, label = "swipe",
            )
            val fg = if (!armed) c.onSurfaceVariant else if (fromStart) c.onPrimary else c.onTertiary
            val iconScale by animateFloatAsState(if (armed) 1.15f else 0.85f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "icon")
            Row(
                Modifier
                    .fillMaxSize()
                    .padding(bottom = SegGap)
                    .clip(segShape(index, count))
                    .background(bg)
                    .padding(horizontal = 24.dp),
                horizontalArrangement = if (fromStart) Arrangement.Start else Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.dismissDirection != SwipeToDismissBoxValue.Settled) {
                    if (!fromStart) Text(s.label, color = fg, style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.width(8.dp))
                    Icon(s.icon, contentDescription = null, tint = fg, modifier = Modifier.graphicsLayer { scaleX = iconScale; scaleY = iconScale })
                    Spacer(Modifier.width(8.dp))
                    if (fromStart) Text(s.label, color = fg, style = MaterialTheme.typography.labelLarge)
                }
            }
        },
    ) { content() }
}

@Composable
private fun PendingActions(vm: AppViewModel, item: PendingItem, now: Long) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        val pad = PaddingValues(horizontal = 8.dp)
        Button(
            onClick = { vm.open(Screen.Contact(item.person.id)) },
            shapes = connectedShapes(0, 4), contentPadding = pad, modifier = Modifier.weight(1f),
        ) { Text("Open", maxLines = 1) }
        FilledTonalButton(
            onClick = {
                // Logging contact clears the other kinds by itself; a birthday or date is cleared once the contact is logged.
                vm.logTarget = LogTarget(item.person.id, item.channel, done = item.takeIf { it.date != null })
            },
            shapes = connectedShapes(1, 4), contentPadding = pad, modifier = Modifier.weight(1f),
        ) { Text("Done", maxLines = 1) }
        Box(Modifier.weight(1f)) {
            FilledTonalButton(
                onClick = { menu = true },
                shapes = connectedShapes(2, 4), contentPadding = pad, modifier = Modifier.fillMaxWidth(),
            ) { Text("Snooze", maxLines = 1) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(Corner.lg)) {
                snoozeOptions(now).forEach { (label, until) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = {
                        menu = false
                        vm.snooze(item, until)
                    })
                }
            }
        }
        FilledTonalButton(
            onClick = { vm.dismiss(item) },
            shapes = connectedShapes(3, 4), contentPadding = pad, modifier = Modifier.weight(1f),
        ) { Text("Dismiss", maxLines = 1) }
    }
}

// ---- People ----

@Composable
private fun PeopleTab(vm: AppViewModel, list: LazyListState) {
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val now by vm.now.collectAsState()
    var q by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    // All, one per tier, then "No tier" and "Skipped".
    val labels = listOf("All") + tiers.map { it.name } + listOf("No tier", "Skipped")
    val index = filter.coerceIn(0, labels.lastIndex)
    val shown = remember(people, tiers, q, index) {
        people.filter { p ->
            searchHit(p, q) != null && when {
                index == 0 -> true
                index <= tiers.size -> p.tierId == tiers[index - 1].id
                index == tiers.size + 1 -> p.tierId == null && !p.skipped
                else -> p.skipped
            }
        }
    }
    val tierById = remember(tiers) { tiers.associateBy { it.id } }

    LazyColumn(state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
        item(key = "search") {
            OutlinedTextField(
                value = q, onValueChange = { q = it }, singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                placeholder = { Text("Search names, nicknames and notes") }, shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
            )
            Connected(labels, index, { filter = it }, fill = false)
            Spacer(Modifier.height(12.dp))
        }
        if (shown.isEmpty()) item(key = "none") {
            EmptyState(
                Icons.Default.Search, if (people.isEmpty()) "No contacts yet" else "No one matches",
                if (people.isEmpty()) "People come in from your phone's contacts once you allow access." else "Try part of a name, a nickname or a word from your notes.",
                shape = MaterialShapes.Clover4Leaf,
            )
        }
        itemsIndexed(shown, key = { _, p -> p.id }) { i, p ->
            val tier = p.tierId?.let { tierById[it] }
            val late = daysLate(p, tier, now)
            // When the search matched a note rather than the name, show the part that matched.
            val hit = searchHit(p, q).orEmpty()
            // Rows slide into place as you type, without fading in and out on every keystroke.
            SegRow(
                index = i, count = shown.size, onClick = { vm.open(Screen.Contact(p.id)) },
                modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                leading = { Avatar(p.name, tier?.color, photo = p.photoUri) },
                headline = p.name,
                supporting = hit.ifEmpty { "Last contacted ${lastContacted(p, now)}" + if (late > 0) " · ${late}d late" else "" },
                supportingColor = if (late > 0 && hit.isEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                trailing = { if (tier != null) TierChip(tier) else if (p.skipped) Text("Skipped", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) },
            )
        }
    }
}
