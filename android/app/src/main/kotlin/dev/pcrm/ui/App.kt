@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class, androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package dev.pcrm.ui

import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Reorder
import dev.pcrm.data.igUsernames
import androidx.compose.material.icons.filled.PersonOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.HorizontalFloatingToolbar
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.CompositionLocalProvider
import dev.pcrm.data.PlanKind
import dev.pcrm.data.bursts
import dev.pcrm.data.burstLabel
import dev.pcrm.data.groupsAsMessages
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
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.gestures.draggable
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
import androidx.compose.material3.ButtonDefaults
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
import dev.pcrm.data.nextDue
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
    val haptic = LocalHapticFeedback.current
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
        // Short is 4 s; a change to several people stays up for 6 s, to give time to read it and undo.
        val result = withTimeoutOrNull(if (n.long) 6_000 else Long.MAX_VALUE) {
            snackbar.showSnackbar(n.message, actionLabel = n.undo?.let { "Undo" }, duration = if (n.long) SnackbarDuration.Indefinite else SnackbarDuration.Short)
        }
        if (result == null) snackbar.currentSnackbarData?.dismiss()
        if (result == SnackbarResult.ActionPerformed) {
            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            n.undo?.invoke()
        }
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
                    if (forward) {
                        val enter = fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.defaultSpatialSpec(), initialScale = 0.94f)
                        val exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.defaultSpatialSpec(), targetScale = 1.04f)
                        (enter togetherWith exit).apply { targetContentZIndex = 1f }
                    } else {
                        // Back is also what a back swipe seeks through, so these are timed against the swipe:
                        // the screen underneath shows at once, the one on top shrinks with your finger and
                        // stays solid, and only fades in the last part, after you let go.
                        val enter = fadeIn(tween(BACK_MS / 4)) + scaleIn(tween(BACK_MS), initialScale = 1.04f)
                        val exit = scaleOut(tween(BACK_MS), targetScale = 0.9f) +
                            fadeOut(tween(BACK_MS / 4, delayMillis = BACK_MS * 3 / 4))
                        (enter togetherWith exit).apply { targetContentZIndex = 0f }
                    }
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
        // Above the tab bar and the pills over it on Home, and above the floating toolbar on a contact's page.
        val lift by androidx.compose.animation.core.animateDpAsState(
            when (vm.stack.last()) {
                Screen.Home -> 160.dp
                is Screen.Contact -> 96.dp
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
    vm.nudgeTarget?.let { NudgeSheet(vm, it) }
}

private class Dest(val title: String, val selected: ImageVector, val unselected: ImageVector)

/** In the order of MainActivity.TAB_*, which widgets and notifications use to open a tab. */
private val dests = listOf(
    Dest("Home", Icons.Filled.Home, Icons.Outlined.Home),
    Dest("Recent", Icons.Filled.History, Icons.Outlined.History),
    Dest("Tiers", Icons.Filled.Layers, Icons.Outlined.Layers),
    Dest("People", Icons.Filled.People, Icons.Outlined.People),
)

/** Room the floating tab bar takes at the bottom: its height and the gap under it. */
private val NavClearance = 80.dp

/**
 * The tabs as a floating pill centred at the bottom, as in M3 Expressive: the tab you are on is a filled pill
 * with its name, the others just their icons, and the filled pill slides and grows as you switch.
 */
@Composable
private fun FloatingTabs(tab: Int, badge: Int, go: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    Surface(shape = CircleShape, color = c.surfaceContainerHighest, shadowElevation = 3.dp, modifier = modifier) {
        Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            dests.forEachIndexed { i, d ->
                val selected = tab == i
                val bg by androidx.compose.animation.animateColorAsState(if (selected) c.secondaryContainer else Color.Transparent, motion.defaultEffectsSpec(), label = "tabBg")
                Surface(
                    onClick = { go(i) }, shape = CircleShape, color = bg,
                    contentColor = if (selected) c.onSecondaryContainer else c.onSurfaceVariant,
                    modifier = Modifier.semantics { this.selected = selected; role = Role.Tab },
                ) {
                    Row(
                        // Sized around the padding, since resizing clips to its bounds and the count pokes past the icon.
                        Modifier
                            .animateContentSize(motion.defaultSpatialSpec())
                            .height(48.dp)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // The count overlaps the icon's corner but stays inside the pill, which clips anything past its edge.
                        Box {
                            Icon(if (selected) d.selected else d.unselected, contentDescription = if (selected) null else d.title)
                            if (i == 0 && badge > 0) Badge(Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-4).dp)) {
                                Text(if (badge > 99) "99+" else badge.toString())
                            }
                        }
                        if (selected) {
                            Spacer(Modifier.width(8.dp))
                            Text(d.title, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(vm: AppViewModel) {
    val pending by vm.pending.collectAsState()
    val loaded by vm.pendingLoaded.collectAsState()
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    // One scroll position per tab, kept while you are on another tab; tapping the tab you are on scrolls to the top.
    val lists = List(dests.size) { rememberLazyListState() }
    val scope = rememberCoroutineScope()
    val bar = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var q by rememberSaveable { mutableStateOf("") }
    var planPick by remember { mutableStateOf(false) }
    var planFor by remember { mutableStateOf<Person?>(null) }
    val haptic = LocalHapticFeedback.current
    fun go(i: Int) {
        haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
        if (vm.tab == i) scope.launch { lists[i].animateScrollToItem(0) }
        else vm.tab = i
    }
    Scaffold(
        modifier = Modifier.nestedScroll(bar.nestedScrollConnection),
        topBar = {
            // The same bar on every tab, so each one starts at the same place and Settings never moves.
            MediumFlexibleTopAppBar(
                title = { FadeText(dests[vm.tab].title) },
                // Every tab has a line under its title, so the bar is the same height and lists start at the same place.
                subtitle = {
                    FadeText(
                        when (vm.tab) {
                            0 -> if (!loaded) " " else if (pending.isEmpty()) "All caught up" else "${pending.size} waiting on you"
                            1 -> "Calls and messages, newest first"
                            2 -> "${tiers.size} tiers · ${people.count { it.tierId != null }} people"
                            else -> dev.pcrm.data.peopleCount(people.size)
                        },
                    )
                },
                actions = {
                    IconButton(onClick = { vm.open(Screen.Settings) }, shapes = IconButtonDefaults.shapes()) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                    }
                },
                scrollBehavior = bar,
                // One flat colour whether scrolled or not, like the rest of the page, with no edge under the bar.
                colors = TopAppBarDefaults.topAppBarColors(scrolledContainerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { pad ->
        // Pull down to read the phone's logs again, with the expressive loading indicator.
        val pull = rememberPullToRefreshState()
        PullToRefreshBox(
            isRefreshing = vm.refreshing, onRefresh = { vm.refresh(manual = true) }, state = pull,
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(state = pull, isRefreshing = vm.refreshing, modifier = Modifier.align(Alignment.TopCenter))
            },
            // The bars below are already accounted for, so the keyboard lifts the pills only by what it covers beyond them.
            modifier = Modifier
                .padding(pad)
                .consumeWindowInsets(pad)
                .fillMaxSize(),
        ) {
          // The tabs float as one pill over the bottom of the page, and the tab buttons sit above it.
          CompositionLocalProvider(LocalNavClearance provides NavClearance) {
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
                    0 -> HomeTab(vm, withLeaving(pending, vm.justDone), loaded, lists[0], onPlan = { planPick = true })
                    1 -> RecentTab(vm, lists[1])
                    2 -> TiersTab(vm, lists[2])
                    else -> PeopleTab(vm, q, { q = it }, lists[3])
                }
            }
          }
            FloatingTabs(vm.tab, pending.size, ::go, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
        }
    }
    if (planPick) PersonPickerDialog("Plan with", people, tiers, waiting = vm.waitingIds(), onPick = { planFor = it; planPick = false }, onDismiss = { planPick = false })
    planFor?.let { p ->
        PlanDialog(p, PlanKind.CALL, onPlan = { k, at -> planFor = null; vm.plan(p, k, at) }, onDismiss = { planFor = null })
    }
}

/** Words that cross-fade when they change, for the bar's title and subtitle as you switch tabs. */
@Composable
private fun FadeText(text: String) {
    val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    AnimatedContent(text, transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) }, label = "barText") { Text(it, maxLines = 1) }
}

private val EmphasizedDecelerate = androidx.compose.animation.core.CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val EmphasizedAccelerate = androidx.compose.animation.core.CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

// ---- Home: due soon, then pending ----

/**
 * [pending] as Home shows it: a row just marked done is already saved and gone from [pending], but stays while its
 * person is in [leaving] so its check can play; then it leaves. The sections sort rows themselves, so order is free.
 */
@Composable
private fun withLeaving(pending: List<PendingItem>, leaving: List<Long>): List<PendingItem> {
    var last by remember { mutableStateOf(pending) }
    val shown = if (leaving.isEmpty()) pending
    else pending + last.filter { it.person.id in leaving && it !in pending }
    SideEffect { last = shown }
    return shown
}

private val recentFilters = listOf<Pair<String, Channel?>>(
    "All" to null, "Calls" to Channel.CALL, "Messages" to Channel.SMS,
    "WhatsApp" to Channel.WHATSAPP, "Instagram" to Channel.INSTAGRAM,
)

/** What a swipe on a Pending row offers, for a Due soon card, which is not in the list to swipe. */
@Composable
private fun CarouselMenu(vm: AppViewModel, item: PendingItem, open: Boolean, onClose: () -> Unit) {
    DropdownMenu(expanded = open, onDismissRequest = onClose, shape = RoundedCornerShape(Corner.lg)) {
        listOf(SwipeAction.DONE, SwipeAction.SNOOZE_LATER, SwipeAction.SNOOZE_TOMORROW, SwipeAction.SNOOZE_WEEK, SwipeAction.DISMISS).forEach { a ->
            val s = swipeFor(vm, a, item) ?: return@forEach
            DropdownMenuItem(text = { Text(a.label) }, leadingIcon = { Icon(s.icon, null) }, onClick = { onClose(); s.action() })
        }
    }
}

/**
 * Who goes in the Due soon carousel: the three most pressing people, and only when more than three are waiting.
 * With three or fewer, everyone is simply in the list, where nobody is hidden off to the side.
 */
private fun dueSoon(pending: List<PendingItem>, tiers: Map<Long, Tier>, now: Long): List<PendingItem> {
    val first = pendingOrder(pending.filter { it.kind != PendingKind.PLAN }, tiers, now).distinctBy { it.person.id }
    return if (first.size > 3) first.take(3) else emptyList()
}

@Composable
private fun HomeTab(vm: AppViewModel, pending: List<PendingItem>, loaded: Boolean, list: LazyListState, onPlan: () -> Unit) {
    val tiers by vm.tiers.collectAsState()
    val now by vm.now.collectAsState()
    val scope = rememberCoroutineScope()
    val tierById = remember(tiers) { tiers.associateBy { it.id } }
    val soon = remember(pending, tierById, now) { dueSoon(pending, tierById, now) }
    // Whoever is in the carousel is not listed again below it; long-press a card for what a swipe does.
    val rest = remember(pending, soon) { soon.toSet().let { shown -> pending.filter { it !in shown } } }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(state = list, contentPadding = TabPadding) {
        if (soon.isNotEmpty()) {
            item(key = "soonhead") {
                Row(Modifier.padding(start = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Due soon", style = MaterialTheme.typography.titleMediumEmphasized, modifier = Modifier.weight(1f))
                    if (rest.isNotEmpty()) TextButton(shapes = ButtonDefaults.shapes(), onClick = { scope.launch { list.animateScrollToItem(2) } }) { Text("${rest.size} more") }
                }
            }
            item(key = "soon") { DueSoonCarousel(vm, soon, tierById, now) }
        }
        pendingSections(vm, rest, tierById, now, showEmpty = loaded && soon.isEmpty())
    }
    // At the top Log contact is the wide one; scrolled down it shrinks and Remind me widens instead.
    TabPills(list) { scrolled ->
        PillSlot(true) { Pill(Icons.Default.Notifications, "Remind me", { vm.nudgeTarget = dev.pcrm.NudgeTarget(null) }, expanded = scrolled) }
        PillSlot(true) { Pill(Icons.AutoMirrored.Filled.Reply, "I need to reply", { vm.logTarget = LogTarget(null, toReply = true) }) }
        PillSlot(true) { Pill(Icons.Default.DateRange, "Plan a call or hangout", onPlan) }
        PillSlot(true) { Pill(Icons.Default.Edit, "Log contact", { vm.logTarget = LogTarget(null) }, primary = true, expanded = !scrolled) }
    }
    }
}

/** Where every tab's list starts and ends: the same start under the bar, and room at the bottom for the pills. */
private val TabPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 200.dp)

/** Recent: everyone's calls and messages, newest first, a run of messages with someone as one entry. */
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
    val rows = remember(recent, channel) {
        val shown = recent.filter { channel == null || it.channel == channel }
        bursts(shown, { it.at }) { r ->
            if (groupsAsMessages(r.channel, r.source)) Triple(r.personId, if (r.personId == null) r.accountId else null, r.channel) else null
        }
    }
    val groups = remember(rows, now) { rows.groupBy { dayLabel(it.first().at, now) } }
    val tierColor = remember(people, tiers) {
        val byTier = tiers.associate { it.id to it.color }
        people.associate { it.id to it.tierId?.let { t -> byTier[t] } }
    }
    val photos = remember(people) { people.associate { it.id to it.photoUri } }

    var sources by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
    LazyColumn(state = list, contentPadding = TabPadding) {
        if (unmatched > 0) {
            item(key = "unmatched") {
                ActionCard(
                    if (unmatched == 1) "1 account to match" else "$unmatched accounts to match",
                    "Link them to contacts so their messages count", "Match",
                    onClick = { vm.open(Screen.Match) }, modifier = Modifier.animateItem(),
                )
            }
        }
        if (rows.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    Icons.Outlined.History, "Nothing here yet",
                    "Calls and Messages appear once you allow access. WhatsApp and Instagram appear from the moment notification access is on.",
                    shape = MaterialShapes.Cookie9Sided,
                ) { Button(onClick = { vm.open(Screen.Settings) }, shapes = ButtonDefaults.shapes()) { Text("Set up access") } }
            }
        }
        groups.forEach { (day, list) ->
            val fold = "r$day"
            val folded = vm.collapsed[fold] == true
            stickyHeader(key = "h$day") { PinnedHeader(day, list.size, collapsed = folded, onToggle = { vm.collapsed[fold] = !folded }) }
            if (!folded) itemsIndexed(list, key = { _, b -> b.first().id }) { i, b ->
                val r = b.first()
                val name = r.personName ?: r.accountName ?: "Unknown"
                // The arrow and the channel say what happened; words only for what icons cannot.
                val what = when {
                    b.size > 1 -> burstLabel(b.map { it.direction }, "")
                    r.source == Source.TAP -> "Opened chat"
                    r.source == Source.MANUAL && r.direction == Direction.IN -> "To reply"
                    r.source == Source.MANUAL -> "Logged"
                    else -> ""
                }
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
                    supportingLead = { DirectionIcon(r.direction); ChannelIcon(r.channel) },
                    supporting = if (r.personId == null) listOf(what, "not matched").filter { it.isNotEmpty() }.joinToString(" · ") else what,
                    trailing = { Text(clockSpan(b.last().at, r.at), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                )
            }
        }
    }
    // The only button here, so it stays wide while you scroll.
    TabPills(list, open = sources, onClose = { sources = false }) {
        MenuPill(
            Icons.Default.FilterList, if (filter == 0) "All sources" else recentFilters[filter].first,
            recentFilters.mapIndexed { i, (label, ch) ->
                PillChoice(if (i == 0) "All sources" else label) {
                    if (ch != null) ChannelIcon(ch, Modifier.size(22.dp)) else Icon(Icons.Default.AllInclusive, null)
                }
            },
            selected = filter, onSelect = { filter = it }, open = sources, onOpen = { sources = it }, expanded = true, primary = true,
        )
    }
    }
}

/** Ring back a missed call, or open the chat they wrote in; null when neither is possible. */
private fun replyChannel(item: PendingItem, number: String?): Channel? = when {
    item.kind == PendingKind.CALL_BACK && number != null -> Channel.CALL
    item.kind == PendingKind.TEXT_BACK && item.channel == Channel.INSTAGRAM && item.person.igUsernames.isNotEmpty() -> Channel.INSTAGRAM
    item.kind == PendingKind.TEXT_BACK && item.channel in listOf(Channel.SMS, Channel.WHATSAPP) && number != null -> item.channel
    else -> null
}

/** For reaching out or a date: the way you last got in touch, else a call. */
private fun reachChannel(person: Person, number: String?): Channel? = when {
    person.lastChannel == Channel.INSTAGRAM && person.igUsernames.isNotEmpty() -> Channel.INSTAGRAM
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
    val height by animateDpAsState(needs(soon[state.currentItem.coerceIn(0, soon.lastIndex)]), MaterialTheme.motionScheme.fastSpatialSpec(), label = "soon height")
    HorizontalMultiBrowseCarousel(
        state = state, preferredItemWidth = 224.dp, itemSpacing = 8.dp, minSmallItemWidth = 40.dp,
        // One card per swipe, settling with the app's own quick spring rather than the carousel's slower default.
        flingBehavior = androidx.compose.material3.carousel.CarouselDefaults.singleAdvanceFlingBehavior(
            state, snapAnimationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        ),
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
            PendingKind.CALL_BACK, PendingKind.TEXT_BACK -> c.secondaryContainer to c.onSecondaryContainer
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
        var menu by remember { mutableStateOf(false) }
        val haptic = LocalHapticFeedback.current
        Surface(
            color = bg, contentColor = fg,
            modifier = Modifier
                .fillMaxSize()
                .maskClip(RoundedCornerShape(Corner.xl))
                .combinedClickable(
                    onClick = { vm.open(Screen.Contact(item.person.id)) },
                    onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); menu = true },
                ),
        ) {
            CarouselMenu(vm, item, menu) { menu = false }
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
                        // A number cut short keeps its last digits, the part that tells numbers apart.
                        Text(
                            firstName(item.person.name), style = type.titleMediumEmphasized, maxLines = 1,
                            overflow = if (dev.pcrm.data.isNumberName(item.person.name)) TextOverflow.StartEllipsis else TextOverflow.Ellipsis,
                        )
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
    BackHandler(enabled = reordering) { reordering = false }
    val reorderList = rememberLazyListState()
    val motion = MaterialTheme.motionScheme
    val appear = motion.defaultEffectsSpec<Float>()
    val vanish = motion.fastEffectsSpec<Float>()
    val grow = motion.defaultSpatialSpec<Float>()

    Box(Modifier.fillMaxSize()) {
    // The tier cards and the reorder list swap in place: the new one fades in as it settles from slightly smaller.
    AnimatedContent(
        reordering,
        transitionSpec = { (fadeIn(appear) + scaleIn(grow, initialScale = 0.94f)) togetherWith fadeOut(vanish) },
        label = "reorder",
    ) { r ->
        if (r) ReorderTiers(vm, tiers, byTier, reorderList)
        else LazyColumn(state = list, contentPadding = TabPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // First, like Recent's accounts to match: the one thing here that needs doing.
            if (untiered > 0) item(key = "untiered") {
                ActionCard(
                    if (untiered == 1) "1 person without a tier" else "$untiered people without a tier",
                    "Sort them into tiers, one tap each", "Sort",
                    onClick = { vm.open(Screen.Assign) }, modifier = Modifier.animateItem(),
                )
            }
            items(tiers, key = { it.id }) { tier ->
                TierCard(vm, tier, queueOrder(byTier[tier.id].orEmpty(), now), now, Modifier.animateItem())
            }
        }
    }
    // At the top New tier is the wide one; scrolled down Reorder widens instead. While reordering both step
    // aside for a single Done.
    TabPills(if (reordering) reorderList else list) { scrolled ->
        PillSlot(!reordering && tiers.size > 1) { Pill(Icons.Default.Reorder, "Reorder", { reordering = true }, expanded = scrolled) }
        PillSlot(!reordering) { Pill(Icons.Default.Add, "New tier", { vm.newTier() }, primary = true, expanded = !scrolled || tiers.size <= 1) }
        PillSlot(reordering) { Pill(Icons.Default.Check, "Done", { reordering = false }, primary = true, expanded = true) }
    }
    }
}

/** Hold a tier and drag it, or use the arrows. The new order is saved when you let go. */
@Composable
private fun ReorderTiers(vm: AppViewModel, tiers: List<Tier>, byTier: Map<Long?, List<Person>>, state: LazyListState) {
    var order by remember { mutableStateOf(tiers) }
    // Renames or new tiers from sync while this is open: keep the order you made, take the rest as it comes.
    LaunchedEffect(tiers) {
        val byId = tiers.associateBy { it.id }
        order = order.mapNotNull { byId[it.id] } + tiers.filter { t -> order.none { it.id == t.id } }
    }
    var dragKey by remember { mutableStateOf<Long?>(null) }
    var dragDy by remember { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current
    fun move(from: Int, to: Int) {
        if (from == to || to !in order.indices) return
        order = order.toMutableList().apply { add(to, removeAt(from)) }
    }

    LazyColumn(state = state, contentPadding = TabPadding) {
        item(key = "head") {
            Text(
                "Hold and drag, or use the arrows", color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 12.dp),
            )
        }
        itemsIndexed(order, key = { _, t -> t.id }) { i, t ->
            val lifted = dragKey == t.id
            val scale by animateFloatAsState(if (lifted) 1.03f else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "lift")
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
                                    haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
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
                    supporting = "${cadenceLabel(t.cadenceDays)} · ${dev.pcrm.data.peopleCount(n)}",
                    trailing = {
                        TierChip(t.copy(name = "${i + 1}"))
                        IconButton(shapes = IconButtonDefaults.shapes(), enabled = i > 0, onClick = { move(i, i - 1); vm.reorderTiers(order.map { it.id }) }) {
                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move ${t.name} up")
                        }
                        IconButton(shapes = IconButtonDefaults.shapes(), enabled = i < order.lastIndex, onClick = { move(i, i + 1); vm.reorderTiers(order.map { it.id }) }) {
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
                        "${cadenceLabel(tier.cadenceDays)} · ${dev.pcrm.data.peopleCount(queue.size)}",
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
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                        // Nothing for someone not contacted yet: on most cards that is nearly everyone.
                                        p.lastContactAt == null -> ""
                                        else -> age(p.lastContactAt, now)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (late != 0) FontWeight.Bold else FontWeight.Normal,
                                    color = lateTextColor(late, tier.cadenceDays),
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
/** [showEmpty]: say "All caught up" when [pending] is empty; off when the carousel above still has people. */
private fun androidx.compose.foundation.lazy.LazyListScope.pendingSections(vm: AppViewModel, pending: List<PendingItem>, tiers: Map<Long, Tier>, now: Long, showEmpty: Boolean = true) {
    val sections = listOf(
        "Did it happen?" to listOf(PendingKind.PLAN),
        "Call back" to listOf(PendingKind.CALL_BACK),
        "Text back" to listOf(PendingKind.TEXT_BACK),
        "Birthdays and dates" to listOf(PendingKind.BIRTHDAY, PendingKind.DATE),
        "Overdue" to listOf(PendingKind.REACH_OUT),
    )
    val ordered = pendingOrder(pending, tiers, now)
    item(key = "planned") { PlannedSection(vm, now) }
    if (pending.isEmpty() && showEmpty) {
        item(key = "caughtup") {
            val people by vm.people.collectAsState()
            val tiers by vm.tiers.collectAsState()
            val next = remember(people, tiers, now) { nextDue(people, tiers.associateBy { it.id }, now) }
            EmptyState(
                Icons.Default.Check, "All caught up",
                "No calls to return, messages to answer, birthdays or dates coming up, or people overdue." +
                    (next?.let { (p, at) -> "\n\nNext up: ${p.name}, ${dayLabel(at, now).let { d -> if (d == "Today" || d == "Tomorrow") d.lowercase() else "on $d" }}." } ?: ""),
                shape = MaterialShapes.Sunny, modifier = Modifier.animateItem(),
            )
        }
    }
    sections.forEach { (title, kinds) ->
        val kind = kinds.first()
        val list = ordered.filter { it.kind in kinds }
        if (list.isNotEmpty()) {
            val fold = "h$kind"
            val folded = vm.collapsed[fold] == true
            stickyHeader(key = fold) {
                PinnedHeader(title, list.size, urgent = kind == PendingKind.REACH_OUT, collapsed = folded, onToggle = { vm.collapsed[fold] = !folded })
            }
            if (!folded) itemsIndexed(list, key = { _, it -> "${it.kind}${it.person.id}${it.ref}" }) { i, item ->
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
                trailing = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { vm.closePlan(plan, happened = false) }) { Text("Cancel") } },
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
        index = i, count = count, modifier = modifier, distance = vm.settings.swipeDistance.value.fraction,
        start = Swipe("Yes", Icons.Default.Check) { vm.closePlan(plan, happened = true) },
        end = Swipe("No", Icons.Default.Close) { vm.closePlan(plan, happened = false) },
    ) {
        SegRow(
            index = i, count = count, onClick = { vm.open(Screen.Contact(item.person.id)) },
            leading = { Avatar(item.person.name, tier?.color, photo = item.person.photoUri) },
            headline = item.person.name, supporting = pendingDetail(item, tier, now),
            trailing = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = { vm.closePlan(plan, happened = false) }) { Text("No") }
                FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { vm.closePlan(plan, happened = true) }) { Text("Yes") }
            },
        )
    }
    val reach = item.kind == PendingKind.REACH_OUT
    val late = if (reach) daysLate(item.person, tier, now) else 0
    // Done: the avatar turns into a check for a moment, with a firm tap, before the row leaves.
    val done = item.person.id in vm.justDone
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(done) { if (done) haptic.performHapticFeedback(HapticFeedbackType.Confirm) }
    // Calls and messages to return say how they came with icons, as the phone app does: the arrow, then the channel.
    val lead: (@Composable RowScope.() -> Unit)? = when (item.kind) {
        PendingKind.CALL_BACK -> ({ DirectionIcon(Direction.MISSED); ChannelIcon(Channel.CALL) })
        PendingKind.TEXT_BACK -> ({ DirectionIcon(Direction.IN); ChannelIcon(item.channel ?: Channel.SMS) })
        else -> null
    }
    SwipeRow(
        index = i, count = count, modifier = modifier, distance = vm.settings.swipeDistance.value.fraction,
        // What each way does is set in Settings.
        start = swipeFor(vm, vm.settings.swipeRight.value, item),
        end = swipeFor(vm, vm.settings.swipeLeft.value, item),
    ) {
        SegRow(
            index = i, count = count,
            onClick = { expanded = !expanded },
            leading = { DoneAvatar(done) { Avatar(item.person.name, tier?.color, photo = item.person.photoUri) } },
            headline = item.person.name,
            supportingLead = lead,
            supporting = (if (reach) reachOutLine(item, tier) else if (lead != null) ago(item.since, now) else pendingDetail(item, tier, now)) +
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
 * moves; once it has gone [distance] of the row's width it fills with colour and the phone ticks. Only
 * that distance decides: letting go short of it springs back, however fast the flick.
 */
@Composable
private fun SwipeRow(index: Int, count: Int, start: Swipe?, end: Swipe?, modifier: Modifier = Modifier, distance: Float = 0.35f, content: @Composable () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val spatial = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    var width by remember { mutableFloatStateOf(0f) }
    var dx by remember { mutableFloatStateOf(0f) }
    val fromStart = dx > 0f
    val s = if (fromStart) start else if (dx < 0f) end else null
    val armed = s != null && width > 0f && kotlin.math.abs(dx) >= width * distance
    LaunchedEffect(armed) { if (armed) haptic.performHapticFeedback(HapticFeedbackType.VirtualKey) }
    val drag = androidx.compose.foundation.gestures.rememberDraggableState { d ->
        dx = (dx + d).coerceIn(if (end != null) -width else 0f, if (start != null) width else 0f)
    }
    Box(modifier.onSizeChanged { width = it.width.toFloat() }) {
        if (s != null) {
            val c = MaterialTheme.colorScheme
            val bg by androidx.compose.animation.animateColorAsState(
                when {
                    !armed -> c.secondaryContainer
                    fromStart -> c.primary
                    else -> c.tertiary
                }, MaterialTheme.motionScheme.fastEffectsSpec(), label = "swipe",
            )
            val fg = if (!armed) c.onSecondaryContainer else if (fromStart) c.onPrimary else c.onTertiary
            val iconScale by animateFloatAsState(if (armed) 1.15f else 0.9f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "icon")
            val density = androidx.compose.ui.platform.LocalDensity.current
            val pill = with(density) { kotlin.math.abs(dx).toDp() } - 16.dp
            Box(
                Modifier
                    .matchParentSize()
                    .padding(bottom = SegGap)
                    .clip(segShape(index, count))
                    .background(c.surfaceContainerLow)
                    .padding(horizontal = 8.dp),
                contentAlignment = if (fromStart) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                if (pill > 0.dp) {
                    Row(
                        Modifier
                            .width(pill)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(bg),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(s.icon, contentDescription = null, tint = fg, modifier = Modifier.graphicsLayer { scaleX = iconScale; scaleY = iconScale })
                        if (pill > 96.dp) {
                            Spacer(Modifier.width(8.dp))
                            Text(s.label, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                }
            }
        }
        Box(
            Modifier
                .offset { androidx.compose.ui.unit.IntOffset(dx.roundToInt(), 0) }
                .draggable(
                    state = drag,
                    orientation = androidx.compose.foundation.gestures.Orientation.Horizontal,
                    enabled = start != null || end != null,
                    onDragStopped = {
                        val swipe = if (dx > 0f) start else if (dx < 0f) end else null
                        suspend fun move(to: Float) = androidx.compose.animation.core.animate(dx, to, animationSpec = spatial) { v, _ -> dx = v }
                        if (swipe == null || width <= 0f || kotlin.math.abs(dx) < width * distance) {
                            move(0f)
                        } else if (swipe.leaves) {
                            move(if (dx > 0f) width else -width)
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            swipe.action()
                        } else {
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            swipe.action()
                            move(0f)
                        }
                    },
                ),
        ) { content() }
    }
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
        TextButton(shapes = ButtonDefaults.shapes(), onClick = { vm.open(Screen.Contact(item.person.id)) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Open", maxLines = 1) }
        TextButton(shapes = ButtonDefaults.shapes(), onClick = { vm.dismiss(item) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Dismiss", maxLines = 1) }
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
                        val turn by animateFloatAsState(if (menu) 180f else 0f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "turn")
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
        val today = java.time.LocalDate.now()
        DayPickerDialog(
            initial = today.plusDays(1), allowed = { it.isAfter(today) }, confirm = "Snooze", onDismiss = { pickDate = false },
            onPick = { vm.snooze(item, it.atTime(LocalTime.of(9, 0)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()) },
        )
    }
}

// ---- People ----

@Composable
private fun PeopleTab(vm: AppViewModel, q: String, onQ: (String) -> Unit, list: LazyListState) {
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val now by vm.now.collectAsState()
    var filter by rememberSaveable { mutableIntStateOf(0) }
    // Everyone in a tier, one per tier, then "No tier" and "Skipped".
    val labels = listOf("All tiers") + tiers.map { it.name } + listOf("No tier", "Skipped")
    val index = filter.coerceIn(0, labels.lastIndex)
    val shown = remember(people, tiers, q, index) {
        people.filter { p ->
            searchHit(p, q) != null && when {
                // A search looks through everyone; otherwise "All tiers" is only people you put in one.
                index == 0 -> q.isNotBlank() || p.tierId != null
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
    // Long-press a row to start choosing several people; then tapping rows adds or removes them.
    var selected by rememberSaveable { mutableStateOf(listOf<Long>()) }
    val choosing = selected.isNotEmpty()
    var pickTier by remember { mutableStateOf(false) }
    // A set for the checks below; the list is what survives being saved.
    val selectedIds = remember(selected) { selected.toSet() }
    fun toggle(id: Long) { selected = if (id in selectedIds) selected - id else selected + id }
    BackHandler(enabled = choosing) { selected = emptyList() }
    val chosen = remember(people, selectedIds) { people.filter { it.id in selectedIds } }

    // Search grows out of its button into a bar along the bottom; the tier filter grows into its menu.
    var searching by rememberSaveable { mutableStateOf(q.isNotEmpty()) }
    var tierMenu by remember { mutableStateOf(false) }
    fun closeSearch() { onQ(""); searching = false }
    Box(Modifier.fillMaxSize()) {
    // While the keyboard is up, the last results stay above it.
    LazyColumn(state = list, contentPadding = TabPadding, modifier = Modifier.imePadding()) {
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
                val on = p.id in selectedIds
                // When the search matched a note rather than the name, show the part that matched.
                val hit = searchHit(p, q).orEmpty()
                // Rows slide into place as you type, without fading in and out on every keystroke.
                SegRow(
                    index = i, count = group.size,
                    onClick = { if (choosing) toggle(p.id) else vm.open(Screen.Contact(p.id)) },
                    onLongClick = { toggle(p.id) },
                    modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                    color = if (on) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    leading = { DoneAvatar(on, label = "Selected") { Avatar(p.name, tier?.color, photo = p.photoUri) } },
                    headline = p.name,
                    supporting = hit.ifEmpty { listOfNotNull(tier?.name ?: if (p.skipped) "Skipped" else null, if (p.lastContactAt == null) "not contacted yet" else "talked ${lastContacted(p, now)}").joinToString(" · ") },
                    trailing = if (choosing) null else ({ if (late != 0) LateChip(late, cadenceDays(p, tier), tier?.color) }),
                )
            }
        }
    }
    // At the top the tier filter is the wide one; scrolled down Search widens instead.
    TabPills(
        list, visible = !choosing, open = searching || tierMenu, scrim = !searching,
        onClose = { if (searching) closeSearch() else tierMenu = false },
    ) { scrolled ->
        PillSlot(!tierMenu, if (searching) Modifier.weight(1f) else Modifier) {
            SearchMorphPill(
                searching, { if (it) searching = true else closeSearch() }, q, onQ,
                "Search ${people.size} people", expanded = scrolled,
            )
        }
        PillSlot(!searching) {
            MenuPill(
                Icons.Default.FilterList, labels[index],
                labels.mapIndexed { i, label ->
                    val t = tiers.getOrNull(i - 1)
                    PillChoice(label) {
                        when {
                            i == 0 -> Icon(Icons.Default.Layers, null)
                            t != null -> Box(Modifier.size(14.dp).clip(CircleShape).background(tierColors(t.color).second))
                            i == labels.lastIndex -> Icon(Icons.Default.PersonOff, null)
                            else -> Icon(Icons.Outlined.People, null)
                        }
                    }
                },
                selected = index, onSelect = { filter = it }, open = tierMenu, onOpen = { tierMenu = it },
                expanded = !scrolled, primary = true,
            )
        }
    }
    // What to do with everyone chosen, floating above the list.
    androidx.compose.animation.AnimatedVisibility(
        visible = choosing,
        enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) + androidx.compose.animation.slideInVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) { it },
        exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) + androidx.compose.animation.slideOutVertically(MaterialTheme.motionScheme.fastSpatialSpec()) { it },
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 16.dp + LocalNavClearance.current),
    ) {
        HorizontalFloatingToolbar(expanded = true) {
            IconButton(shapes = IconButtonDefaults.shapes(), onClick = { selected = emptyList() }) { Icon(Icons.Default.Close, contentDescription = "Stop choosing") }
            Text("${selected.size}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 4.dp))
            val all = shown.all { it.id in selectedIds }
            IconButton(shapes = IconButtonDefaults.shapes(), onClick = { val ids = shown.map { it.id }; selected = if (all) selected - ids.toSet() else (selectedIds + ids).toList() }) {
                Icon(Icons.Default.SelectAll, contentDescription = if (all) "Unselect everyone shown" else "Select everyone shown")
            }
            val allSkipped = chosen.isNotEmpty() && chosen.all { it.skipped }
            IconButton(shapes = IconButtonDefaults.shapes(), onClick = { vm.skip(chosen, !allSkipped); selected = emptyList() }) {
                Icon(if (allSkipped) Icons.Default.PersonAdd else Icons.Default.PersonOff, contentDescription = if (allSkipped) "Bring back" else "Skip")
            }
            Spacer(Modifier.width(4.dp))
            Button(shapes = ButtonDefaults.shapes(), onClick = { pickTier = true }) { Text("Set tier") }
        }
    }
    }
    if (pickTier) TierPickerDialog(
        tiers, chosen.map { it.tierId }.distinct().singleOrNull(),
        onPick = { t ->
            vm.setTier(chosen, t, tiers.firstOrNull { it.id == t }?.name ?: "No tier")
            pickTier = false
            selected = emptyList()
        },
        onDismiss = { pickTier = false },
    )
}

/** How long going back takes, and so how a back swipe's progress maps onto it. */
internal const val BACK_MS = 400
