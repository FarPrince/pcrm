@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class, androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package dev.pcrm.ui

import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.pcrm.data.PlanKind
import dev.pcrm.data.cadenceDays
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt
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

/** Home holds what used to be Recent and Pending; widgets and notifications still ask for the old tab numbers. */
private val dests = listOf(
    Dest("Home", Icons.Filled.Home, Icons.Outlined.Home),
    Dest("Tiers", Icons.Filled.Layers, Icons.Outlined.Layers),
    Dest("People", Icons.Filled.People, Icons.Outlined.People),
)

@Composable
private fun HomeScreen(vm: AppViewModel) {
    val pending by vm.pending.collectAsState()
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    // One scroll position per tab, kept while you are on another tab; tapping the tab you are on scrolls to the top.
    val lists = List(dests.size) { rememberLazyListState() }
    val scope = rememberCoroutineScope()
    val bar = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var q by rememberSaveable { mutableStateOf("") }
    var fabOpen by rememberSaveable { mutableStateOf(false) }
    var planPick by remember { mutableStateOf(false) }
    var planFor by remember { mutableStateOf<Person?>(null) }
    BackHandler(fabOpen) { fabOpen = false }
    fun go(i: Int) {
        fabOpen = false
        if (vm.tab == i) scope.launch { lists[i].animateScrollToItem(0) }
        else vm.tab = i
    }
    Scaffold(
        modifier = Modifier.nestedScroll(bar.nestedScrollConnection),
        topBar = {
            if (vm.tab == 2) {
                // People: the search is the bar itself, with Settings outside it.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SearchPill(q, { q = it }, "Search ${people.size} people", Modifier.weight(1f))
                    IconButton(onClick = { vm.open(Screen.Settings) }, shapes = IconButtonDefaults.shapes()) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                    }
                }
            } else MediumFlexibleTopAppBar(
                title = { Text(dests[vm.tab].title) },
                subtitle = if (vm.tab == 0 && pending.isNotEmpty()) ({ Text("${pending.size} waiting on you") }) else null,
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
                            BadgedBox(badge = { if (i == 0 && pending.isNotEmpty()) Badge { Text(pending.size.toString()) } }) {
                                Icon(if (selected) d.selected else d.unselected, contentDescription = null)
                            }
                        },
                        label = { Text(d.title) },
                    )
                }
            }
        },
        floatingActionButton = {
            // Only Home has it. It opens a short menu of what you might want to note down.
            FloatingActionButtonMenu(
                expanded = fabOpen,
                button = {
                    ToggleFloatingActionButton(
                        checked = fabOpen, onCheckedChange = { fabOpen = it },
                        modifier = Modifier.animateFloatingActionButton(visible = vm.tab == 0, alignment = Alignment.BottomEnd),
                    ) {
                        val icon by remember { derivedStateOf { if (checkedProgress > 0.5f) Icons.Filled.Close else Icons.Filled.Add } }
                        Icon(icon, contentDescription = if (fabOpen) "Close menu" else "Add", modifier = Modifier.graphicsLayer { rotationZ = checkedProgress * 90f })
                    }
                },
            ) {
                FloatingActionButtonMenuItem(
                    onClick = { fabOpen = false; planPick = true },
                    icon = { Icon(Icons.Default.DateRange, contentDescription = null) }, text = { Text("Plan a call or hangout") },
                )
                FloatingActionButtonMenuItem(
                    onClick = { fabOpen = false; vm.logTarget = LogTarget(null, toReply = true) },
                    icon = { Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null) }, text = { Text("I need to reply") },
                )
                FloatingActionButtonMenuItem(
                    onClick = { fabOpen = false; vm.logTarget = LogTarget(null) },
                    icon = { Icon(Icons.Default.Edit, contentDescription = null) }, text = { Text("Log contact") },
                )
            }
        },
    ) { pad ->
        // Pull down to read the phone's logs again, with the expressive loading indicator.
        val pull = rememberPullToRefreshState()
        PullToRefreshBox(
            isRefreshing = vm.refreshing, onRefresh = { vm.refresh(manual = true) }, state = pull,
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(state = pull, isRefreshing = vm.refreshing, modifier = Modifier.align(Alignment.TopCenter))
            },
            modifier = Modifier
                .padding(pad)
                .fillMaxSize(),
        ) {
            // Fade through between tabs: the old one sinks away quickly, the new one rises in.
            AnimatedContent(
                targetState = vm.tab,
                transitionSpec = {
                    (fadeIn(tween(260, delayMillis = 90, easing = EmphasizedDecelerate)) +
                        scaleIn(tween(260, delayMillis = 90, easing = EmphasizedDecelerate), initialScale = 0.96f)) togetherWith
                        (fadeOut(tween(130, easing = EmphasizedAccelerate)) + scaleOut(tween(130, easing = EmphasizedAccelerate), targetScale = 0.98f))
                },
                label = "tab",
                modifier = Modifier.fillMaxSize(),
            ) { tab ->
                when (tab) {
                    0 -> HomeTab(vm, pending, lists[0])
                    1 -> TiersTab(vm, lists[1])
                    else -> PeopleTab(vm, q, lists[2])
                }
            }
        }
    }
    if (planPick) PersonPickerDialog("Plan with", people, tiers, onPick = { planFor = it; planPick = false }, onDismiss = { planPick = false })
    planFor?.let { p ->
        PlanDialog(p, PlanKind.CALL, onPlan = { k, at -> planFor = null; vm.plan(p, k, at) }, onDismiss = { planFor = null })
    }
}

private val EmphasizedDecelerate = androidx.compose.animation.core.CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val EmphasizedAccelerate = androidx.compose.animation.core.CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

// ---- Home: due soon, pending, then recent ----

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

/** Who goes in the Due soon carousel, most pressing first: calls and messages to return, today's dates, then the latest. */
private fun dueSoon(pending: List<PendingItem>, tiers: Map<Long, Tier>, now: Long): List<PendingItem> =
    pending.filter { it.kind != PendingKind.PLAN }
        .sortedWith(
            compareBy<PendingItem> {
                when (it.kind) {
                    PendingKind.CALL_BACK -> 0
                    PendingKind.TEXT_BACK -> 1
                    PendingKind.BIRTHDAY, PendingKind.DATE -> if (it.date?.days == 0) 2 else 4
                    else -> 3
                }
            }.thenByDescending { if (it.kind == PendingKind.REACH_OUT) daysLate(it.person, tiers[it.person.tierId ?: -1], now) else -it.since }
        )
        .distinctBy { it.person.id }
        .take(8)

@Composable
private fun HomeTab(vm: AppViewModel, pending: List<PendingItem>, list: LazyListState) {
    val recent by vm.recent.collectAsState()
    val accounts by vm.accounts.collectAsState()
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val now by vm.now.collectAsState()
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val tierById = remember(tiers) { tiers.associateBy { it.id } }

    val unmatched = accounts.count { it.personId == null && !it.isGroup && !it.ignored }
    val channel = recentFilters[filter].second
    val rows = remember(recent, channel) { recent.filter { channel == null || it.channel == channel } }
    val groups = remember(rows, now) { rows.groupBy { dayLabel(it.at, now) } }
    val tierColor = remember(people, tiers) {
        val byTier = tiers.associate { it.id to it.color }
        people.associate { it.id to it.tierId?.let { t -> byTier[t] } }
    }
    val photos = remember(people) { people.associate { it.id to it.photoUri } }
    val soon = remember(pending, tierById, now) { dueSoon(pending, tierById, now) }

    LazyColumn(state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp)) {
        if (soon.isNotEmpty()) {
            item(key = "soonhead") {
                Row(Modifier.padding(start = 6.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Due soon", style = MaterialTheme.typography.titleMediumEmphasized, modifier = Modifier.weight(1f))
                    TextButton(onClick = { scope.launch { list.animateScrollToItem(2) } }) { Text("All ${pending.size}") }
                }
            }
            item(key = "soon") { DueSoonCarousel(vm, soon, tierById, now) }
        }
        pendingSections(vm, pending, now)

        item(key = "recenthead") {
            Text(
                "Recent", style = MaterialTheme.typography.titleLargeEmphasized,
                modifier = Modifier.padding(start = 6.dp, top = 24.dp, bottom = 8.dp),
            )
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
            stickyHeader(key = "h$day") { PinnedHeader(day, list.size) }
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

/** Ring back a missed call, or open the chat they wrote in; null when neither is possible. */
private fun replyChannel(item: PendingItem, number: String?): Channel? = when {
    item.kind == PendingKind.CALL_BACK && number != null -> Channel.CALL
    item.kind == PendingKind.TEXT_BACK && item.channel == Channel.INSTAGRAM && !item.person.igUsername.isNullOrBlank() -> Channel.INSTAGRAM
    item.kind == PendingKind.TEXT_BACK && item.channel in listOf(Channel.SMS, Channel.WHATSAPP) && number != null -> item.channel
    else -> null
}

/** For reaching out or a date: the way you last got in touch, else a call. */
private fun reachChannel(person: Person, number: String?): Channel? = when {
    person.lastChannel == Channel.INSTAGRAM && !person.igUsername.isNullOrBlank() -> Channel.INSTAGRAM
    person.lastChannel in listOf(Channel.SMS, Channel.WHATSAPP) && number != null -> person.lastChannel
    number != null -> Channel.CALL
    else -> null
}

/**
 * The few people most worth getting in touch with now, as a carousel: the first card is the biggest.
 * A wide card shows the tier, what happened and when, the "Next time" note and a call or message button;
 * the carousel is only as tall as the big card needs, so it shrinks when that person has no tier or note.
 */
@Composable
private fun DueSoonCarousel(vm: AppViewModel, soon: List<PendingItem>, tiers: Map<Long, Tier>, now: Long) {
    val ctx = LocalContext.current
    val phones by vm.phones.collectAsState()
    val state = rememberCarouselState { soon.size }
    val c = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val density = LocalDensity.current
    val pad = 16.dp
    val top = 48.dp
    val chip = with(density) { type.labelMedium.lineHeight.toDp() } + 6.dp
    val name = with(density) { type.titleMediumEmphasized.lineHeight.toDp() }
    val line = with(density) { type.labelLarge.lineHeight.toDp() }
    val note = with(density) { type.bodySmall.lineHeight.toDp() }
    val base = pad * 2 + top + 12.dp + name + line
    fun needs(item: PendingItem) = base +
        (if (tiers[item.person.tierId ?: -1] != null) chip + 6.dp else 0.dp) +
        (if (item.person.nextTime.isNotBlank()) note + 2.dp else 0.dp)
    // As tall as the big card needs: it grows or shrinks as another card becomes the big one.
    val height by animateDpAsState(needs(soon[state.currentItem.coerceIn(0, soon.lastIndex)]), label = "soon height")
    HorizontalMultiBrowseCarousel(
        state = state, preferredItemWidth = 224.dp, itemSpacing = 8.dp, minSmallItemWidth = 40.dp,
        modifier = Modifier
            .fillMaxWidth()
            .height(height),
    ) { i ->
        val item = soon[i]
        val tier = tiers[item.person.tierId ?: -1]
        val cadence = cadenceDays(item.person, tier)
        val late = daysLate(item.person, tier, now)
        val (bg, fg) = when (item.kind) {
            PendingKind.REACH_OUT -> lateColors(late, cadence, tier?.color)
            PendingKind.CALL_BACK, PendingKind.TEXT_BACK -> c.tertiaryContainer to c.onTertiaryContainer
            else -> c.primaryContainer to c.onPrimaryContainer
        }
        val words = when (item.kind) {
            PendingKind.CALL_BACK -> "Call back"
            PendingKind.TEXT_BACK -> "Reply · ${age(item.since, now)}"
            PendingKind.REACH_OUT -> lateWords(late)
            else -> item.date?.let { dateLine(it).replaceFirstChar { ch -> ch.uppercase() } } ?: "Date"
        }
        val detail = when (item.kind) {
            PendingKind.REACH_OUT -> lateWords(late) + if (cadence > 0) " · " + cadenceLabel(cadence).lowercase() else ""
            PendingKind.BIRTHDAY, PendingKind.DATE -> words
            else -> pendingDetail(item, tier, now)
        }
        val number = phones.firstOrNull { it.personId == item.person.id }?.number
        val direct = when (item.kind) {
            PendingKind.CALL_BACK, PendingKind.TEXT_BACK -> replyChannel(item, number)
            PendingKind.REACH_OUT, PendingKind.BIRTHDAY, PendingKind.DATE -> reachChannel(item.person, number)
            else -> null
        }
        val info = carouselItemDrawInfo
        Surface(
            onClick = { vm.open(Screen.Contact(item.person.id)) }, color = bg, contentColor = fg,
            modifier = Modifier
                .fillMaxSize()
                .maskClip(RoundedCornerShape(Corner.xl)),
        ) {
            // The item is laid out at full width and the carousel masks it. Lay the content out in the visible part
            // only, from its left edge, so a narrow card keeps its padding and its text ends in an ellipsis.
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .layout { m, c ->
                        val r = info.maskRect
                        val w = r.width.roundToInt().coerceIn(0, c.maxWidth)
                        val p = m.measure(Constraints.fixed(w, c.maxHeight))
                        layout(c.maxWidth, c.maxHeight) { p.place(r.left.roundToInt(), 0) }
                    },
            ) {
                val width = maxWidth
                val wide = width >= 180.dp
                // While the height is still changing, leave out what does not fit yet.
                val showTier = tier != null && maxHeight >= base + chip + 6.dp
                val showNote = item.person.nextTime.isNotBlank() &&
                    maxHeight >= base + note + 2.dp + (if (showTier) chip + 6.dp else 0.dp)
                val avatar = minOf(top, width - pad * 2).coerceAtLeast(24.dp)
                Column(Modifier.fillMaxSize().padding(pad), verticalArrangement = Arrangement.SpaceBetween) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Avatar(item.person.name, tier?.color, avatar, photo = item.person.photoUri)
                        Spacer(Modifier.weight(1f))
                        if (wide && direct != null) FilledIconButton(
                            onClick = { vm.contactVia(ctx, item.person, direct, number) },
                            shapes = IconButtonDefaults.shapes(),
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = fg, contentColor = bg),
                            modifier = Modifier.size(top),
                        ) {
                            if (direct == Channel.CALL) Icon(Icons.Default.Call, contentDescription = "Call ${item.person.name}")
                            else Icon(Icons.Default.Email, contentDescription = "Message ${item.person.name} on ${direct.label}")
                        }
                    }
                    if (wide) Column {
                        if (showTier && tier != null) Surface(color = fg.copy(alpha = 0.12f), contentColor = fg, shape = CircleShape, modifier = Modifier.padding(bottom = 6.dp)) {
                            Text(tier.name, style = type.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
                        }
                        Text(item.person.name, style = type.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(detail, style = type.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (showNote) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Next time", modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(item.person.nextTime, style = type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else if (width >= 88.dp) Column {
                        Text(firstName(item.person.name), style = type.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(words, style = type.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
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
                                Avatar(p.name, tier.color, 48.dp, photo = p.photoUri)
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

/** A reach-out row says how late in its chip, so the line under the name gives the tier and cadence instead. */
private fun reachOutLine(item: PendingItem, tier: Tier?): String =
    listOfNotNull(tier?.name, cadenceLabel(cadenceDays(item.person, tier)).lowercase().takeIf { tier != null || item.person.cadenceDays != null })
        .joinToString(" · ") + (item.person.rhythmDays?.let { " · usually every ${it}d" } ?: "")

/** Snooze targets: four hours from now, tomorrow at 09:00, a week from now at 09:00. */
private fun snoozeOptions(now: Long): List<Pair<String, Long>> {
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    fun at9(days: Long) = today.plusDays(days).atTime(LocalTime.of(9, 0)).atZone(zone).toInstant().toEpochMilli()
    return listOf("Later today" to now + DAY_MS / 6, "Tomorrow" to at9(1), "Next week" to at9(7))
}

/** The Pending sections, each under a header that stays pinned while you scroll through it. */
private fun androidx.compose.foundation.lazy.LazyListScope.pendingSections(vm: AppViewModel, pending: List<PendingItem>, now: Long) {
    val sections = listOf(
        "Did it happen?" to listOf(PendingKind.PLAN),
        "Call back" to listOf(PendingKind.CALL_BACK),
        "Text back" to listOf(PendingKind.TEXT_BACK),
        "Birthdays and dates" to listOf(PendingKind.BIRTHDAY, PendingKind.DATE),
        "Overdue" to listOf(PendingKind.REACH_OUT),
    )
    item(key = "planned") { PlannedSection(vm, now) }
    if (pending.isEmpty()) {
        item(key = "caughtup") {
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
            stickyHeader(key = "h$kind") { PinnedHeader(title, list.size, urgent = kind == PendingKind.REACH_OUT) }
            itemsIndexed(list, key = { _, it -> "${it.kind}${it.person.id}${it.ref}" }) { i, item ->
                PendingRow(vm, item, i, list.size, now, Modifier.animateItem())
            }
        }
    }
}

/** Plans still ahead, each with Cancel. */
@Composable
private fun PlannedSection(vm: AppViewModel, now: Long) {
    val plans by vm.plans.collectAsState()
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val planned = remember(plans, now) { upcomingPlans(plans, now) }
    if (planned.isEmpty()) return
    val byId = remember(people) { people.associateBy { it.id } }
    Column {
        PinnedHeader("Planned", planned.size)
        planned.forEachIndexed { i, plan ->
            val p = byId[plan.personId]
            SegRow(
                index = i, count = planned.size, onClick = { vm.open(Screen.Contact(plan.personId)) },
                leading = { Avatar(p?.name ?: "?", tiers.firstOrNull { it.id == p?.tierId }?.color, photo = p?.photoUri) },
                headline = p?.name ?: plan.title,
                supporting = "${plan.title} · ${planWhen(plan.at, now)}" + if (p == null || p.nextTime.isBlank()) "" else "\nNext time: ${p.nextTime}",
                trailing = { TextButton(onClick = { vm.closePlan(plan, happened = false) }) { Text("Cancel") } },
            )
        }
    }
}

@Composable
private fun PendingRow(vm: AppViewModel, item: PendingItem, i: Int, count: Int, now: Long, modifier: Modifier) {
    val ctx = LocalContext.current
    val phones by vm.phones.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val tier = tiers.firstOrNull { it.id == item.person.tierId }
    var expanded by rememberSaveable(item.person.id, item.kind, item.ref) { mutableStateOf(false) }
    val plan = item.plan
    if (plan != null) return SwipeRow(
        index = i, count = count, modifier = modifier, distance = vm.swipeDistance.fraction,
        start = Swipe("Yes", Icons.Default.Check) { vm.closePlan(plan, happened = true) },
        end = Swipe("No", Icons.Default.Close) { vm.closePlan(plan, happened = false) },
    ) {
        SegRow(
            index = i, count = count, onClick = { vm.open(Screen.Contact(item.person.id)) },
            leading = { Avatar(item.person.name, tier?.color, photo = item.person.photoUri) },
            headline = item.person.name, supporting = pendingDetail(item, tier, now),
            trailing = {
                TextButton(onClick = { vm.closePlan(plan, happened = false) }) { Text("No") }
                FilledTonalButton(onClick = { vm.closePlan(plan, happened = true) }) { Text("Yes") }
            },
        )
    }
    val reach = item.kind == PendingKind.REACH_OUT
    val late = if (reach) daysLate(item.person, tier, now) else 0
    SwipeRow(
        index = i, count = count, modifier = modifier, distance = vm.swipeDistance.fraction,
        // What each way does is set in Settings.
        start = swipeFor(vm, vm.swipeRight, item),
        end = swipeFor(vm, vm.swipeLeft, item),
    ) {
        SegRow(
            index = i, count = count,
            onClick = { expanded = !expanded },
            leading = { Avatar(item.person.name, tier?.color, photo = item.person.photoUri) },
            headline = item.person.name,
            supporting = (if (reach) reachOutLine(item, tier) else pendingDetail(item, tier, now)) +
                if (item.person.nextTime.isBlank()) "" else "\nNext time: ${item.person.nextTime}",
            trailing = {
                if (reach) LateChip(late, cadenceDays(item.person, tier), tier?.color)
                else {
                    // The usual answer in one tap: ring back, or open the chat they wrote in.
                    val number = phones.firstOrNull { it.personId == item.person.id }?.number
                    val direct = replyChannel(item, number)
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
                }
            },
            below = if (expanded) {
                {
                    if (reach && late != 0) LateBar(late, cadenceDays(item.person, tier), tier?.color)
                    PendingActions(vm, item, now)
                }
            } else null,
        )
    }
}

/** How far past the cadence, as a thin bar in the same colour as the chip. */
@Composable
private fun LateBar(late: Int, cadence: Int, tierColor: Int?) {
    val (bg, fg) = lateColors(late, cadence, tierColor)
    val c = MaterialTheme.colorScheme
    val bar = if (bg == c.errorContainer) c.error else if (bg == c.tertiaryContainer) c.tertiary else fg
    val fraction = if (late < 0 || cadence <= 0) 1f else (late.toFloat() / cadence).coerceIn(0.08f, 1f)
    Box(
        Modifier
            .padding(top = 10.dp)
            .fillMaxWidth()
            .height(4.dp)
            .clip(CircleShape)
            .background(bg),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(bar)
        )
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

/**
 * A pending row you can swipe right ([start]) or left ([end]). A pill grows out from the edge as the row
 * moves; once the swipe will count it fills with colour and the phone ticks.
 */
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
                    !armed -> c.secondaryContainer
                    fromStart -> c.primary
                    else -> c.tertiary
                }, label = "swipe",
            )
            val fg = if (!armed) c.onSecondaryContainer else if (fromStart) c.onPrimary else c.onTertiary
            val iconScale by animateFloatAsState(if (armed) 1.15f else 0.9f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "icon")
            val density = androidx.compose.ui.platform.LocalDensity.current
            val offset = runCatching { state.requireOffset() }.getOrDefault(0f)
            val width = with(density) { kotlin.math.abs(offset).toDp() } - 16.dp
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(bottom = SegGap)
                    .clip(segShape(index, count))
                    .background(c.surfaceContainerLow)
                    .padding(horizontal = 8.dp),
                contentAlignment = if (fromStart) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                if (state.dismissDirection != SwipeToDismissBoxValue.Settled && width > 0.dp) {
                    Row(
                        Modifier
                            .width(width)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(bg),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(s.icon, contentDescription = null, tint = fg, modifier = Modifier.graphicsLayer { scaleX = iconScale; scaleY = iconScale })
                        if (width > 96.dp) {
                            Spacer(Modifier.width(8.dp))
                            Text(s.label, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                }
            }
        },
    ) { content() }
}

/** Open and Dismiss, then Done with the snooze choices in one split button. */
@Composable
private fun PendingActions(vm: AppViewModel, item: PendingItem, now: Long) {
    var menu by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = { vm.open(Screen.Contact(item.person.id)) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Open", maxLines = 1) }
        TextButton(onClick = { vm.dismiss(item) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Dismiss", maxLines = 1) }
        Spacer(Modifier.weight(1f))
        Box {
            SplitButtonLayout(
                leadingButton = {
                    // Logging contact clears the other kinds by itself; a birthday or date is cleared once the contact is logged.
                    SplitButtonDefaults.LeadingButton(onClick = {
                        vm.logTarget = LogTarget(item.person.id, item.channel, done = item.takeIf { it.date != null })
                    }) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(SplitButtonDefaults.LeadingIconSize))
                        Spacer(Modifier.width(6.dp))
                        Text("Done", maxLines = 1)
                    }
                },
                trailingButton = {
                    SplitButtonDefaults.TrailingButton(
                        checked = menu, onCheckedChange = { menu = it },
                        modifier = Modifier.semantics { contentDescription = "Snooze options" },
                    ) {
                        val turn by animateFloatAsState(if (menu) 180f else 0f, label = "turn")
                        Icon(
                            Icons.Default.KeyboardArrowDown, contentDescription = null,
                            modifier = Modifier
                                .size(SplitButtonDefaults.TrailingIconSize)
                                .graphicsLayer { rotationZ = turn },
                        )
                    }
                },
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(Corner.lg)) {
                snoozeOptions(now).forEach { (label, until) ->
                    DropdownMenuItem(
                        text = { Text("Snooze · $label") }, leadingIcon = { Icon(Icons.Default.DateRange, contentDescription = null) },
                        onClick = { menu = false; vm.snooze(item, until) },
                    )
                }
                DropdownMenuItem(
                    text = { Text("Pick a date") }, leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                    onClick = { menu = false; pickDate = true },
                )
            }
        }
    }
    if (pickDate) {
        val zone = ZoneId.systemDefault()
        val state = rememberDatePickerState(
            initialSelectedDateMillis = now + DAY_MS,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis > now
            },
        )
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    pickDate = false
                    val day = state.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate() } ?: return@TextButton
                    vm.snooze(item, day.atTime(LocalTime.of(9, 0)).atZone(zone).toInstant().toEpochMilli())
                }) { Text("Snooze") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

// ---- People ----

@Composable
private fun PeopleTab(vm: AppViewModel, q: String, list: LazyListState) {
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val now by vm.now.collectAsState()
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
    // Under a letter for each first letter; anything that does not start with a letter goes under #.
    val byLetter = remember(shown) {
        shown.groupBy { p -> p.name.firstOrNull()?.uppercaseChar()?.takeIf { it.isLetter() }?.toString() ?: "#" }
    }
    val tierById = remember(tiers) { tiers.associateBy { it.id } }

    LazyColumn(state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
        item(key = "filters") {
            Connected(labels, index, { filter = it }, fill = false)
            Spacer(Modifier.height(4.dp))
        }
        if (shown.isEmpty()) item(key = "none") {
            EmptyState(
                Icons.Default.Search, if (people.isEmpty()) "No contacts yet" else "No one matches",
                if (people.isEmpty()) "People come in from your phone's contacts once you allow access." else "Try part of a name, a nickname or a word from your notes.",
                shape = MaterialShapes.Clover4Leaf,
            )
        }
        byLetter.forEach { (letter, group) ->
            stickyHeader(key = "L$letter") { PinnedHeader(letter, null) }
            itemsIndexed(group, key = { _, p -> p.id }) { i, p ->
                val tier = p.tierId?.let { tierById[it] }
                val late = daysLate(p, tier, now)
                // When the search matched a note rather than the name, show the part that matched.
                val hit = searchHit(p, q).orEmpty()
                // Rows slide into place as you type, without fading in and out on every keystroke.
                SegRow(
                    index = i, count = group.size, onClick = { vm.open(Screen.Contact(p.id)) },
                    modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                    leading = { Avatar(p.name, tier?.color, photo = p.photoUri) },
                    headline = p.name,
                    supporting = hit.ifEmpty { listOfNotNull(tier?.name ?: if (p.skipped) "Skipped" else null, if (p.lastContactAt == null) "not contacted yet" else "talked ${lastContacted(p, now)}").joinToString(" · ") },
                    trailing = { if (late != 0) LateChip(late, cadenceDays(p, tier), tier?.color) },
                )
            }
        }
    }
}
