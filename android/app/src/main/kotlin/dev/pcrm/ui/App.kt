@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class, androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package dev.pcrm.ui

import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material.icons.filled.Delete
import dev.pcrm.pendingKey
import dev.pcrm.planKey
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Reorder
import dev.pcrm.data.igUsernames
import androidx.compose.material.icons.filled.PersonOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.runtime.CompositionLocalProvider
import dev.pcrm.data.PlanKind
import dev.pcrm.data.Plan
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
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.platform.LocalDensity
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
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.LocalContentColor
import androidx.compose.material.icons.filled.Forum
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pcrm.AppViewModel
import dev.pcrm.FILTER_ALL
import dev.pcrm.FILTER_NO_TIER
import dev.pcrm.FILTER_SKIPPED
import dev.pcrm.LogTarget
import dev.pcrm.Screen
import dev.pcrm.SwipeAction
import dev.pcrm.data.Channel
import dev.pcrm.data.DAY_MS
import dev.pcrm.data.snoozeAt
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
                // The 70dp tab bar and a little air, and on Home and People the row of buttons above it.
                Screen.Home -> if (vm.tab == 0 || vm.tab == 3) 146.dp else 78.dp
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
    if (vm.snoozePick.isNotEmpty()) {
        val today = java.time.LocalDate.now()
        val items = vm.snoozePick
        DayPickerDialog(
            initial = today.plusDays(1), allowed = { it.isAfter(today) }, confirm = "Snooze", onDismiss = { vm.snoozePick = emptyList() },
            title = "Snooze till",
            onPick = {
                val until = snoozeAt(it)
                if (items.size == 1) vm.snooze(items[0], until) else vm.snoozeAll(items, until)
            },
        )
    }
}

private class Dest(val title: String, val selected: ImageVector, val unselected: ImageVector)

/** In the order of MainActivity.TAB_*, which widgets and notifications use to open a tab. */
private val dests = listOf(
    Dest("Home", Icons.Filled.Home, Icons.Outlined.Home),
    Dest("Recent", Icons.Filled.History, Icons.Outlined.History),
    Dest("Tiers", Icons.Filled.Layers, Icons.Outlined.Layers),
    Dest("People", Icons.Filled.People, Icons.Outlined.People),
)

/**
 * The tabs as a bar docked at the bottom, as in the Claude app: icons only, the tab you are on in a rounded chip.
 * Tap a tab, or drag a finger along the bar to move between them.
 */
@Composable
private fun DockedTabs(tab: Int, badge: Int, go: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val density = LocalDensity.current
    var width by remember { mutableStateOf(1) }
    val current by rememberUpdatedState(tab)
    val goTo by rememberUpdatedState(go)
    // Where each tab sits (left edge and width, in pixels). One chip follows the tab you are on, so it glides from tab
    // to tab, stretching as it goes, instead of one chip fading out and another fading in.
    val bounds = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val target = bounds[tab]
    val chipLeft = remember { androidx.compose.animation.core.Animatable(0f) }
    val chipWidth = remember { androidx.compose.animation.core.Animatable(0f) }
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(target) {
        val (x, w) = target ?: return@LaunchedEffect
        if (!placed) {
            chipLeft.snapTo(x); chipWidth.snapTo(w); placed = true
        } else {
            launch { chipLeft.animateTo(x, motion.fastSpatialSpec()) }
            launch { chipWidth.animateTo(w, motion.fastSpatialSpec()) }
        }
    }
    Box(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .height(70.dp)
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .onSizeChanged { width = maxOf(it.width, 1) }
            .pointerInput(Unit) {
                // Followed here, not from `tab`: two moves can arrive before it updates, and the second would count
                // as tapping the tab you are on, which scrolls it to the top.
                var at = 0
                detectDragGestures(onDragStart = { at = current }) { change, _ ->
                    val i = (change.position.x / width * dests.size).toInt().coerceIn(0, dests.size - 1)
                    if (i != at) { at = i; goTo(i) }
                }
            },
    ) {
        if (placed) Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset(chipLeft.value.roundToInt(), 0) }
                .width(with(density) { chipWidth.value.toDp() })
                .height(50.dp)
                .clip(CircleShape)
                .background(c.surfaceContainerHigh),
        )
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
            dests.forEachIndexed { i, d ->
                val selected = tab == i
                // The icon pops and tilts a little when its tab is chosen, and its name shows in a bubble above it
                // for a moment, since the bar has icons only.
                val pop = remember { androidx.compose.animation.core.Animatable(1f) }
                val tilt = remember { androidx.compose.animation.core.Animatable(0f) }
                val bubble = remember { androidx.compose.animation.core.MutableTransitionState(false) }
                var first by remember { mutableStateOf(true) }
                LaunchedEffect(selected) {
                    if (first) { first = false; return@LaunchedEffect }
                    if (selected) {
                        val bounce = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.4f, stiffness = androidx.compose.animation.core.Spring.StiffnessMedium)
                        launch { tilt.snapTo(-14f); tilt.animateTo(0f, bounce) }
                        launch { bubble.targetState = true; kotlinx.coroutines.delay(750); bubble.targetState = false }
                        pop.snapTo(0.7f)
                        pop.animateTo(1f, bounce)
                    } else {
                        bubble.targetState = false
                    }
                }
                Box(
                    Modifier
                        .weight(1f)
                        .widthIn(max = 80.dp)
                        .height(50.dp)
                        .onGloballyPositioned { bounds[i] = it.positionInParent().x to it.size.width.toFloat() }
                        .clip(CircleShape)
                        .clickable(role = Role.Tab) { go(i) }
                        .semantics { this.selected = selected },
                    contentAlignment = Alignment.Center,
                ) {
                    Box {
                        Icon(
                            if (selected) d.selected else d.unselected, contentDescription = d.title,
                            tint = if (selected) c.onSurface else c.onSurfaceVariant,
                            modifier = Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value; rotationZ = tilt.value },
                        )
                        if (i == 0 && badge > 0) Badge(Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-4).dp)) {
                            Text(if (badge > 99) "99+" else badge.toString())
                        }
                    }
                    if (bubble.currentState || bubble.targetState) androidx.compose.ui.window.Popup(
                        alignment = Alignment.TopCenter,
                        offset = IntOffset(0, with(density) { -46.dp.roundToPx() }),
                        properties = androidx.compose.ui.window.PopupProperties(focusable = false),
                    ) {
                        androidx.compose.animation.AnimatedVisibility(
                            visibleState = bubble,
                            enter = androidx.compose.animation.fadeIn(motion.fastEffectsSpec()) +
                                androidx.compose.animation.scaleIn(motion.fastSpatialSpec(), initialScale = 0.6f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)),
                            exit = androidx.compose.animation.fadeOut(motion.fastEffectsSpec()) +
                                androidx.compose.animation.scaleOut(motion.fastSpatialSpec(), targetScale = 0.6f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)),
                        ) {
                            Surface(shape = CircleShape, color = c.inverseSurface, contentColor = c.inverseOnSurface) {
                                Text(d.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeScreen(vm: AppViewModel) {
    val pending by vm.pending.collectAsState()
    val loaded by vm.pendingLoaded.collectAsState()
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    // One scroll position per tab, kept while you are on another tab; tapping the tab you are on scrolls to the top.
    val lists = vm.homeLists
    val scope = rememberCoroutineScope()
    // In a short window, as in split screen, the bar stays one small row so the tab keeps the room.
    val short = shortWindow()
    // There the tabs and buttons floating over the list would cover most of it, so they tuck away as you scroll down
    // and come back as you scroll up. Not while the keyboard is open, since you are typing into one of them.
    var scrolledDown by remember { mutableStateOf(false) }
    val tuck = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -4f) scrolledDown = true else if (available.y > 4f) scrolledDown = false
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(vm.tab) {
        scrolledDown = false
        if (vm.tab != 2) vm.tiersReordering = false
    }
    val tucked = short && scrolledDown && !WindowInsets.isImeVisible
    var q by rememberSaveable { mutableStateOf("") }
    var planPick by remember { mutableStateOf(false) }
    var planFor by remember { mutableStateOf<Person?>(null) }
    var linkFor by remember { mutableStateOf<Person?>(null) }
    val haptic = LocalHapticFeedback.current
    fun go(i: Int) {
        haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
        if (vm.tab == i) scope.launch { lists[i].animateScrollToItem(0) }
        else vm.tab = i
    }
    Scaffold(
        topBar = {
            // The same bar on every tab, so each one starts at the same place and Settings never moves.
            AdaptiveTopAppBar(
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
                    when (vm.tab) {
                        1 -> HeaderMenu(
                            Icons.Default.FilterList, "Source: ${recentFilters[vm.recentFilter.coerceIn(0, recentFilters.lastIndex)].first}",
                            recentFilters.mapIndexed { i, (label, ch) ->
                                PillChoice(if (i == 0) "All sources" else label) {
                                    if (ch != null) ChannelIcon(ch, Modifier.size(22.dp)) else Icon(Icons.Default.AllInclusive, null)
                                }
                            },
                            vm.recentFilter, { vm.recentFilter = it },
                        )
                        2 -> if (vm.tiersReordering) {
                            BarButton(onClick = { vm.tiersReordering = false }) { Icon(Icons.Default.Check, contentDescription = "Done") }
                        } else {
                            if (tiers.size > 1) BarButton(onClick = { vm.tiersReordering = true }) { Icon(Icons.Default.Reorder, contentDescription = "Reorder") }
                            BarButton(onClick = { vm.newTier() }) { Icon(Icons.Default.Add, contentDescription = "New tier") }
                        }
                        3 -> {
                            val filters = peopleFilters(tiers)
                            val labels = listOf("All tiers") + tiers.map { it.name } + listOf("No tier", "Skipped")
                            val index = filters.indexOf(vm.peopleFilter).coerceAtLeast(0)
                            HeaderMenu(
                                Icons.Default.FilterList, "Tier: ${labels[index]}",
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
                                index, { vm.peopleFilter = filters[it] },
                            )
                        }
                    }
                    BarButton(onClick = { vm.open(Screen.Settings) }) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
        bottomBar = { DockedTabs(vm.tab, pending.size, ::go) },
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
                .fillMaxSize()
                .panel()
                .then(if (short) Modifier.nestedScroll(tuck) else Modifier),
        ) {
          CompositionLocalProvider(LocalTucked provides tucked) {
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
        }
    }
    if (planPick) PersonPickerDialog("Plan with", people, tiers, waiting = vm.waitingIds(), onPick = { planFor = it; planPick = false }, onDismiss = { planPick = false })
    planFor?.let { p ->
        PlanDialog(p, PlanKind.CALL, onPlan = { k, at -> planFor = null; vm.plan(p, k, at) }, onDismiss = { planFor = null }, onUseEvent = { planFor = null; linkFor = p })
    }
    linkFor?.let { p -> LinkEventDialog(vm, p) { linkFor = null } }
}

/** The People filters in menu order, as values of `vm.peopleFilter`: all, one per tier, then no tier and skipped. */
private fun peopleFilters(tiers: List<Tier>): List<Long> = listOf(FILTER_ALL) + tiers.map { it.id } + listOf(FILTER_NO_TIER, FILTER_SKIPPED)

/** A header button that opens a menu of [choices], the one in use marked. */
@Composable
private fun HeaderMenu(icon: ImageVector, description: String, choices: List<PillChoice>, selected: Int, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        BarButton(onClick = { open = true }, checked = open) { Icon(icon, contentDescription = description) }
        MorphMenu(open, { open = false }) {
            choices.forEachIndexed { i, ch ->
                MenuItem(
                    text = { Text(ch.label) },
                    leadingIcon = ch.icon?.let { icon -> { Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { icon() } } },
                    selected = i == selected,
                    onClick = { open = false; onSelect(i) },
                )
            }
        }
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
    // Matched by row identity, not equality: a row whose data changed meanwhile (a newer "since") is the same row,
    // and keeping both would show it twice under one key.
    val shown = if (leaving.isEmpty()) pending
    else pending.map(::pendingKey).toSet().let { now -> pending + last.filter { it.person.id in leaving && pendingKey(it) !in now } }
    SideEffect { last = shown }
    return shown
}

/** Entries this app made, which Recent can remove; the phone's own call and SMS records cannot be. */
private val removableSources = setOf(Source.MANUAL, Source.TAP, Source.NOTIFICATION)

private val recentFilters = listOf<Pair<String, Channel?>>(
    "All" to null, "Calls" to Channel.CALL, "Messages" to Channel.SMS,
    "WhatsApp" to Channel.WHATSAPP, "Instagram" to Channel.INSTAGRAM,
)

/** What a swipe on a Pending row offers, from a long-press on a Due soon card. */
@Composable
private fun DueSoonMenu(vm: AppViewModel, item: PendingItem, open: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    MorphMenu(open, onClose) {
        listOf(SwipeAction.DONE, SwipeAction.SNOOZE_LATER, SwipeAction.SNOOZE_TOMORROW, SwipeAction.SNOOZE_WEEK, SwipeAction.DISMISS).forEach { a ->
            val s = swipeFor(vm, ctx, a, item, null) ?: return@forEach
            MenuItem(text = { Text(a.label) }, leadingIcon = { SwipeIcon(s) }, onClick = { onClose(); s.action() })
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
    val tierById = remember(tiers) { tiers.associateBy { it.id } }
    val soon = remember(pending, tierById, now) { dueSoon(pending, tierById, now) }
    // The carousel is a shortcut: everyone in it is still in their section below. Long-press a card for what a swipe does.

    Box(Modifier.fillMaxSize()) {
    LazyColumn(state = list, contentPadding = TopPillTabPadding) {
        if (soon.isNotEmpty()) {
            item(key = "soonhead") {
                Text("Due soon", style = MaterialTheme.typography.titleMediumEmphasized, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
            }
            item(key = "soon") { DueSoonRow(vm, soon, tierById, now) }
        }
        pendingSections(vm, pending, tierById, now, showEmpty = loaded)
    }
    // At the top Log contact is the wide one; scrolled down it shrinks and Remind me widens instead, except in a short
    // window, where the ↑ joins the row and there is only room for them all as round buttons.
    val choosing = vm.homeChosen.active
    val short = shortWindow()
    TabPills(list, visible = !choosing) { scrolled ->
        PillSlot(true) { Pill(Icons.Default.Notifications, "Remind me", { vm.nudgeTarget = dev.pcrm.NudgeTarget(null) }, expanded = scrolled && !short) }
        PillSlot(true) { Pill(Icons.AutoMirrored.Filled.Reply, "I need to reply", { vm.logTarget = LogTarget(null, toReply = true) }) }
        PillSlot(true) { Pill(Icons.Default.DateRange, "Plan a call or hangout", onPlan) }
        PillSlot(true) { Pill(Icons.Default.Edit, "Log", { vm.logTarget = LogTarget(null) }, primary = true, expanded = !scrolled) }
    }
    HomeChoosing(vm, pending, Modifier.align(Alignment.BottomCenter))
    }
}

/** What to do with every Pending row chosen on Home, floating above the list. */
@Composable
private fun HomeChoosing(vm: AppViewModel, pending: List<PendingItem>, modifier: Modifier) {
    val choosing = vm.homeChosen.active
    val allPlans by vm.plans.collectAsState()
    val now by vm.now.collectAsState()
    // Plans come in two places: under Planned, and asking "Did it happen?" once they are over.
    val choosable = remember(pending) { pending.filter { it.kind != PendingKind.PLAN } }
    val plans = remember(pending, allPlans, now) { (upcomingPlans(allPlans, now) + pending.mapNotNull { it.plan }).distinctBy { it.id } }
    val keys = remember(choosable, plans) { choosable.map(::pendingKey) + plans.map(::planKey) }
    // Rows that have left the list (done elsewhere, or snoozed by a notification) stop being chosen.
    LaunchedEffect(keys) { vm.homeChosen.retain(keys) }
    BackHandler(enabled = choosing) { vm.homeChosen.clear() }
    val chosenKeys = vm.homeChosen.keys
    val chosen = choosable.filter { pendingKey(it) in chosenKeys }
    val chosenPlans = plans.filter { planKey(it) in chosenKeys }
    fun finish(run: (List<PendingItem>, List<Plan>) -> Unit) { run(chosen, chosenPlans); vm.homeChosen.clear() }
    var snoozeMenu by remember { mutableStateOf(false) }
    var logMenu by remember { mutableStateOf(false) }
    val all = chosen.size + chosenPlans.size == keys.size
    ChoosingToolbar(
        choosing, chosen.size + chosenPlans.size, all, modifier,
        onClear = { vm.homeChosen.clear() },
        onToggleAll = { if (all) vm.homeChosen.clear() else vm.homeChosen.setAll(keys) },
    ) {
        Box {
            // Plans have a time of their own, so only the other rows snooze.
            IconToggleButton(checked = snoozeMenu, onCheckedChange = { snoozeMenu = it }, enabled = chosen.isNotEmpty(), modifier = Modifier.semantics { role = Role.Button; stateDescription = if (snoozeMenu) "Menu open" else "Menu closed" }, shapes = IconButtonDefaults.toggleableShapes(), colors = IconButtonDefaults.iconToggleButtonColors(checkedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest, checkedContentColor = MaterialTheme.colorScheme.onSurface)) { Icon(Icons.Default.Snooze, contentDescription = "Snooze") }
            MorphMenu(snoozeMenu, { snoozeMenu = false }, above = true) {
                snoozeOptions(System.currentTimeMillis()).forEach { (label, until) ->
                    MenuItem(text = { Text(label) }, onClick = { snoozeMenu = false; finish { items, _ -> vm.snoozeAll(items, until) } })
                }
                MenuItem(text = { Text("Pick a date") }, onClick = { snoozeMenu = false; finish { items, _ -> vm.snoozePick = items } })
            }
        }
        IconButton(shapes = IconButtonDefaults.shapes(), onClick = { finish { items, ps -> vm.dismissAll(items, ps) } }) {
            Icon(Icons.Default.Delete, contentDescription = if (chosenPlans.isEmpty()) "Dismiss" else "Dismiss, and cancel plans")
        }
        Spacer(Modifier.width(4.dp))
        Box {
            Button(shapes = menuShapes(logMenu), onClick = { logMenu = true }) { Text("Log contact") }
            MorphMenu(logMenu, { logMenu = false }, above = true) {
                Text(
                    "Contacted them all just now, by", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
                listOf(Channel.CALL, Channel.SMS, Channel.WHATSAPP, Channel.INSTAGRAM, Channel.IN_PERSON, Channel.OTHER).forEach { ch ->
                    MenuItem(text = { Text(ch.label) }, leadingIcon = { ChannelIcon(ch) }, onClick = { logMenu = false; finish { items, ps -> vm.logAll(items, ch, ps) } })
                }
            }
        }
    }
}

/** The bar that floats above a list while rows are being chosen: stop, how many, all or none, then [actions]. */
@Composable
private fun ChoosingToolbar(
    visible: Boolean, count: Int, all: Boolean, modifier: Modifier, everyone: String = "all",
    onClear: () -> Unit, onToggleAll: () -> Unit, actions: @Composable RowScope.() -> Unit,
) {
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter = floatUpIn(),
        exit = sinkDownOut(),
        modifier = modifier.padding(bottom = 16.dp),
    ) {
        HorizontalFloatingToolbar(expanded = true) {
            IconButton(shapes = IconButtonDefaults.shapes(), onClick = onClear) { Icon(Icons.Default.Close, contentDescription = "Stop choosing") }
            Text("$count", style = MaterialTheme.typography.titleMedium, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 4.dp))
            IconButton(shapes = IconButtonDefaults.shapes(), onClick = onToggleAll) {
                Icon(Icons.Default.SelectAll, contentDescription = if (all) "Unselect $everyone" else "Select $everyone")
            }
            actions()
        }
    }
}

/** Where every tab's list starts and ends: the same start under the bar, and room at the bottom for the pills. */
private val TabPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = ListEnd)

/** For lists that start with an item rather than a pinned header, so they sit as far from the bar as the A under People. */
private val TopTabPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = ListEnd)

/** For the tabs with buttons floating over the bottom (Home, People): room for one row of them. */
private val PillTabPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp)
private val TopPillTabPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp)

/** Recent: everyone's calls and messages, newest first, a run of messages with someone as one entry. */
@Composable
private fun RecentTab(vm: AppViewModel, list: LazyListState) {
    val recent by vm.recent.collectAsState()
    val accounts by vm.accounts.collectAsState()
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val now by vm.now.collectAsState()
    val filter = vm.recentFilter.coerceIn(0, recentFilters.lastIndex)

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
    // What each row can take away: entries this app made (a log, an opened chat, a notification). Calls and texts
    // from the phone's own records would only come back at the next read, so those stay.
    val removable = remember(rows) {
        rows.associate { b -> b.first().id to b.filter { it.source in removableSources }.map { it.id } }.filterValues { it.isNotEmpty() }
    }
    // Long-press a row to start choosing several; then a tap adds or removes one.
    val choosing = vm.recentChosen.active
    LaunchedEffect(removable) { vm.recentChosen.retain(removable.keys) }
    BackHandler(enabled = choosing) { vm.recentChosen.clear() }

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
                val ids = removable[r.id]
                val pick = vm.recentChosen.pick(r.id, can = ids != null)
                SwipeRow(
                    index = i, count = list.size, modifier = Modifier.animateItem(), distance = vm.settings.swipeDistance.value.fraction,
                    start = null,
                    end = if (pick.choosing || ids == null) null else Swipe("Remove", Icons.Default.Delete, leaves = true, tone = SwipeTone.REMOVE) { vm.removeEntries(ids) },
                ) { SegRow(
                    index = i, count = list.size,
                    onClick = { if (r.personId != null) vm.open(Screen.Contact(r.personId, from = "r${r.id}")) else vm.open(Screen.Match) },
                    pick = pick,
                    leading = {
                        Avatar(
                            name, r.personId?.let { tierColor[it] }, photo = r.personId?.let { photos[it] },
                            modifier = Modifier.sharedAvatar(r.personId?.let { "r${r.id}" }),
                        )
                    },
                    headline = name,
                    supportingLead = { DirectionIcon(r.direction); ChannelIcon(r.channel) },
                    supporting = if (r.personId == null) listOf(what, "not matched").filter { it.isNotEmpty() }.joinToString(" · ") else what,
                    trailing = {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(clockSpan(b.last().at, r.at), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            // What the time alone doesn't say: how long a call lasted, or how many messages a run was.
                            val detail = when {
                                b.size > 1 -> "${b.size} messages"
                                r.channel == Channel.CALL && (r.durationSec ?: 0) > 0 -> callLength(r.durationSec!!)
                                else -> null
                            }
                            if (detail != null) Text(detail, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        // Not matched yet: the tap goes to Match, so say so.
                        if (r.personId == null) { Spacer(Modifier.width(8.dp)); AssistChip(onClick = { if (pick.choosing) pick.toggle?.invoke() else vm.open(Screen.Match) }, label = { Text("Match") }) }
                    },
                ) }
            }
        }
    }
    RecentChoosing(vm, removable, Modifier.align(Alignment.BottomCenter))
    }
}

/** Removing the Recent entries chosen; its own function, so only it redraws as you choose. */
@Composable
private fun RecentChoosing(vm: AppViewModel, removable: Map<Long, List<Long>>, modifier: Modifier) {
    val chosen = vm.recentChosen
    val all = chosen.size == removable.size
    ChoosingToolbar(
        chosen.active, chosen.size, all, modifier,
        onClear = { chosen.clear() },
        onToggleAll = { if (all) chosen.clear() else chosen.setAll(removable.keys) },
    ) {
        Spacer(Modifier.width(4.dp))
        Button(shapes = ButtonDefaults.shapes(), onClick = {
            vm.removeEntries(chosen.keys.flatMap { removable[it].orEmpty() })
            chosen.clear()
        }) { Icon(Icons.Default.Delete, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Remove") }
    }
}

/** A call's length as people say it: "45 sec", "12 min", "1 h 5 min". */
private fun callLength(sec: Long): String = when {
    sec < 60 -> "$sec sec"
    sec < 3600 -> "${sec / 60} min"
    else -> "${sec / 3600} h ${sec % 3600 / 60} min"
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
 * The three people most worth getting in touch with now, side by side, each card led by a big round face as
 * Google Messages shows favourites. The call or message button sits on the face; under it the name, what
 * happened and when, the tier and the "Next time" note. Tap for their page, long-press for Done, snooze or
 * dismiss. Everyone here is still in their section below.
 */
@Composable
private fun DueSoonRow(vm: AppViewModel, soon: List<PendingItem>, tiers: Map<Long, Tier>, now: Long) {
    val ctx = LocalContext.current
    val numbers by vm.numbers.collectAsState()
    val c = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Keyed by row, so a card's own state (its open menu) goes with the person when the cards change places.
        soon.forEach { item -> key(pendingKey(item)) {
            val tier = tiers[item.person.tierId ?: -1]
            val cadence = cadenceDays(item.person, tier)
            val late = daysLate(item.person, tier, now)
            val (bg, fg) = when (item.kind) {
                PendingKind.REACH_OUT -> lateColors(late, cadence, tier?.color)
                PendingKind.CALL_BACK, PendingKind.TEXT_BACK -> c.secondaryContainer to c.onSecondaryContainer
                else -> c.primaryContainer to c.onPrimaryContainer
            }
            val words = when (item.kind) {
                PendingKind.CALL_BACK -> "Missed call · ${age(item.since, now)}"
                PendingKind.TEXT_BACK -> "Reply · ${age(item.since, now)}"
                PendingKind.REACH_OUT -> lateWords(late)
                else -> item.date?.let { dateLine(it).replaceFirstChar { ch -> ch.uppercase() } } ?: "Date"
            }
            val number = numbers[item.person.id]
            val direct = when (item.kind) {
                PendingKind.CALL_BACK, PendingKind.TEXT_BACK -> replyChannel(item, number)
                PendingKind.REACH_OUT, PendingKind.BIRTHDAY, PendingKind.DATE -> reachChannel(item.person, number)
                else -> null
            }
            var menu by remember { mutableStateOf(false) }
            val haptic = LocalHapticFeedback.current
            Surface(
                color = bg, contentColor = fg, shape = RoundedCornerShape(Corner.xl),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(Corner.xl))
                    .combinedClickable(
                        onClick = { vm.open(Screen.Contact(item.person.id)) },
                        onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); menu = true },
                    ),
            ) {
                DueSoonMenu(vm, item, menu) { menu = false }
                Column(Modifier.padding(horizontal = 8.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box {
                        Avatar(item.person.name, tier?.color, 72.dp, photo = item.person.photoUri, round = true)
                        // The quickest answer, on the face: ring back, or open the chat.
                        if (direct != null) FilledIconButton(
                            onClick = { vm.contactVia(ctx, item.person, direct, number) },
                            shapes = IconButtonDefaults.shapes(),
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = fg, contentColor = bg),
                            modifier = Modifier.align(Alignment.BottomEnd).offset(x = 10.dp, y = 6.dp).size(32.dp).border(3.dp, bg, CircleShape),
                        ) {
                            if (direct == Channel.CALL) Icon(Icons.Default.Call, contentDescription = "Call ${item.person.name}", modifier = Modifier.size(18.dp))
                            else Icon(Icons.Default.Email, contentDescription = "Message ${item.person.name} on ${direct.label}", modifier = Modifier.size(18.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    // A number cut short keeps its last digits, the part that tells numbers apart.
                    Text(
                        item.person.name, style = type.titleSmall, maxLines = 1,
                        overflow = if (dev.pcrm.data.isNumberName(item.person.name)) TextOverflow.StartEllipsis else TextOverflow.Ellipsis,
                    )
                    Text(words, style = type.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (tier != null) Surface(color = fg.copy(alpha = 0.12f), contentColor = fg, shape = CircleShape, modifier = Modifier.padding(top = 6.dp)) {
                        Text(tier.name, style = type.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                    if (item.person.nextTime.isNotBlank()) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Outlined.Edit, contentDescription = "Next time", modifier = Modifier.padding(top = 1.dp).size(12.dp))
                        Spacer(Modifier.width(3.dp))
                        Text(item.person.nextTime, style = type.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }}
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
    val reordering = vm.tiersReordering
    BackHandler(enabled = reordering) { vm.tiersReordering = false }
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
        else LazyColumn(state = list, contentPadding = TopTabPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    leading = {
                        // The tier's own colour, so the order reads at a glance; the handle sits on it.
                        val (dotBg, dotFg) = tierColors(t.color)
                        Box(Modifier.size(40.dp).clip(CircleShape).background(dotBg), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Menu, contentDescription = null, tint = dotFg)
                        }
                    },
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
    val edit: () -> Unit = { vm.open(Screen.TierEditor(tier.id)) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(Corner.xl), modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 14.dp)) {
            // The whole heading opens the editor, as the pencil does.
            Row(Modifier.clickable(onClickLabel = "Edit ${tier.name}", onClick = edit).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tier.name, style = MaterialTheme.typography.titleLargeEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${cadenceLabel(tier.cadenceDays)} · ${dev.pcrm.data.peopleCount(queue.size)}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalIconButton(
                    onClick = edit,
                    shapes = IconButtonDefaults.shapes(),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = bg, contentColor = fg),
                ) {
                    Icon(Icons.Outlined.Edit, contentDescription = "Edit ${tier.name}")
                }
                Spacer(Modifier.width(8.dp))
            }
            Spacer(Modifier.height(10.dp))
            if (queue.isEmpty()) {
                TextButton(onClick = edit, shapes = ButtonDefaults.shapes(), modifier = Modifier.padding(horizontal = 8.dp)) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("No one in this tier yet. Add people")
                }
            } else {
                LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(queue.take(TIER_PEOPLE_SHOWN), key = { _, p -> p.id }) { i, p ->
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
                    // The rest are in the editor: say how many, and open it.
                    if (queue.size > TIER_PEOPLE_SHOWN) item(key = "more") {
                        Column(
                            Modifier.width(72.dp).clip(RoundedCornerShape(Corner.lg)).clickable(onClickLabel = "Show everyone in ${tier.name}", onClick = edit).padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.size(48.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
                                Text("+${queue.size - TIER_PEOPLE_SHOWN}", style = MaterialTheme.typography.labelLarge, color = fg)
                            }
                            Text("more", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/** People a tier's card lists before "+N more". */
private const val TIER_PEOPLE_SHOWN = 8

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
    fun at9(days: Long) = snoozeAt(today.plusDays(days), zone)
    return listOf("Later today" to now + DAY_MS / 6, "Tomorrow" to at9(1), "Next week" to at9(7))
}

/** The Pending sections, each under a header that stays pinned while you scroll through it. */
/** [showEmpty]: say "All caught up" when [pending] is empty. */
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
    item(key = "reminders") { RemindersSection(vm, now) }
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
            if (!folded) itemsIndexed(list, key = { _, it -> pendingKey(it) }) { i, item ->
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
    val ctx = LocalContext.current
    val planned = remember(plans, now) { upcomingPlans(plans, now) }
    if (planned.isEmpty()) return
    val byId = remember(people) { people.associateBy { it.id } }
    val folded = vm.collapsed["planned"] == true
    Column {
        PinnedHeader("Planned", planned.size, collapsed = folded, onToggle = { vm.collapsed["planned"] = !folded })
        if (!folded) planned.forEachIndexed { i, plan -> key(planKey(plan)) {
            val p = byId[plan.personId]
            // What each way does is set in Settings: by default right says it happened, left cancels it.
            val (r, l) = vm.swipes(dev.pcrm.SwipeSpot.PLANNED)
            val pick = vm.homeChosen.pick(planKey(plan))
            SwipeRow(
                index = i, count = planned.size, distance = vm.settings.swipeDistance.value.fraction,
                start = if (pick.choosing) null else planSwipe(vm, ctx, r, plan, ask = false), end = if (pick.choosing) null else planSwipe(vm, ctx, l, plan, ask = false),
            ) { SegRow(
                index = i, count = planned.size, onClick = { vm.open(Screen.Contact(plan.personId)) }, pick = pick,
                leading = { Avatar(p?.name ?: "?", tiers.firstOrNull { it.id == p?.tierId }?.color, photo = p?.photoUri) },
                headline = p?.name ?: plan.title,
                supporting = "${plan.title} · ${planWhen(plan.at, now)}" + if (p == null || p.nextTime.isBlank()) "" else "\nNext time: ${p.nextTime}",
            ) }
        } }
    }
}

/** Reminders you set with "Remind me", still ahead, soonest first. Tap one to change it. */
@Composable
private fun RemindersSection(vm: AppViewModel, now: Long) {
    val nudges by vm.nudges.collectAsState()
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val ahead = remember(nudges) { nudges.filter { !it.done }.sortedBy { it.at } }
    if (ahead.isEmpty()) return
    val byId = remember(people) { people.associateBy { it.id } }
    val folded = vm.collapsed["reminders"] == true
    Column {
        PinnedHeader("Reminders", ahead.size, collapsed = folded, onToggle = { vm.collapsed["reminders"] = !folded })
        if (!folded) ahead.forEachIndexed { i, n ->
            val p = byId[n.personId]
            SegRow(
                index = i, count = ahead.size, onClick = { vm.nudgeTarget = dev.pcrm.NudgeTarget(n.personId, n) },
                leading = { Avatar(p?.name ?: "?", tiers.firstOrNull { it.id == p?.tierId }?.color, photo = p?.photoUri) },
                headline = p?.name ?: n.kind.label,
                supporting = "${n.kind.label} · ${planWhen(n.at, now)}" + if (n.note.isBlank()) "" else "\n${n.note}",
                trailing = { RemoveNudgeButton(vm, n) },
            )
        }
    }
}

@Composable
private fun PendingRow(vm: AppViewModel, item: PendingItem, i: Int, count: Int, now: Long, modifier: Modifier) {
    val ctx = LocalContext.current
    val numbers by vm.numbers.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val tier = tiers.firstOrNull { it.id == item.person.tierId }
    var expanded by rememberSaveable(item.person.id, item.kind, item.ref) { mutableStateOf(false) }
    val plan = item.plan
    // Long-press starts choosing several rows; while choosing, a tap adds or removes one and swipes are off.
    val pick = vm.homeChosen.pick(if (plan != null) planKey(plan) else pendingKey(item))
    val choosing = pick.choosing
    if (plan != null) {
        val (askR, askL) = vm.swipes(dev.pcrm.SwipeSpot.ASK)
        return SwipeRow(
        index = i, count = count, modifier = modifier, distance = vm.settings.swipeDistance.value.fraction,
        start = if (choosing) null else planSwipe(vm, ctx, askR, plan, ask = true),
        end = if (choosing) null else planSwipe(vm, ctx, askL, plan, ask = true),
    ) {
        SegRow(
            index = i, count = count, onClick = { vm.open(Screen.Contact(item.person.id)) }, pick = pick,
            leading = { Avatar(item.person.name, tier?.color, photo = item.person.photoUri) },
            headline = item.person.name, supporting = pendingDetail(item, tier, now),
            trailing = {
                if (!choosing) TextButton(shapes = ButtonDefaults.shapes(), onClick = { vm.closePlan(plan, happened = false) }) { Text("No") }
                if (!choosing) Button(shapes = ButtonDefaults.shapes(), onClick = { vm.closePlan(plan, happened = true) }) { Text("Yes") }
            },
        )
    }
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
    val number = numbers[item.person.id]
    val (r, l) = vm.swipes(dev.pcrm.SwipeSpot.of(item.kind))
    SwipeRow(
        index = i, count = count, modifier = modifier, distance = vm.settings.swipeDistance.value.fraction,
        // What each way does is set in Settings, for each kind of row.
        start = if (choosing) null else swipeFor(vm, ctx, r, item, number),
        end = if (choosing) null else swipeFor(vm, ctx, l, item, number),
    ) {
        SegRow(
            index = i, count = count,
            onClick = { expanded = !expanded }, opens = true, pick = pick,
            leading = {
                // Tapping the row opens it; tapping the face goes to the person.
                DoneAvatar(done, label = "Done") {
                    Box(
                        if (choosing) Modifier else Modifier.clip(CircleShape).clickable(onClickLabel = "Open ${item.person.name}") { vm.open(Screen.Contact(item.person.id)) },
                    ) { Avatar(item.person.name, tier?.color, photo = item.person.photoUri) }
                }
            },
            headline = item.person.name,
            supportingLead = lead,
            supporting = (if (reach) reachOutLine(item, tier) else if (lead != null) ago(item.since, now) else pendingDetail(item, tier, now)) +
                if (item.person.nextTime.isBlank()) "" else "\nNext time: ${item.person.nextTime}",
            trailing = {
                if (reach) LateChip(late, cadenceDays(item.person, tier), tier?.color)
                else if (!choosing) {
                    // The usual answer in one tap: ring back, or open the chat they wrote in.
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
            below = if (expanded && !choosing) {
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
/** [mark] is a drawable used instead of [icon], for an app's own logo. */
/** [tone] colours the pill by what the swipe means, whichever way it goes. */
internal class Swipe(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val leaves: Boolean = false, val mark: Int? = null, val tone: SwipeTone = SwipeTone.OPEN, val action: () -> Unit)

/**
 * What a swipe means, for its colour: the main colour says yes, red takes something away, the accent puts it off,
 * and so on. The colours come from the theme.
 */
internal enum class SwipeTone {
    YES, CALL, MESSAGE, WHATSAPP, INSTAGRAM, LATER, REMOVE, SKIP, OPEN,
}

/** How each action looks and behaves on a row, all in one place, so a new action can't be missed in one of them. */
private class SwipeLook(val icon: androidx.compose.ui.graphics.vector.ImageVector, val tone: SwipeTone, val leaves: Boolean = false, val mark: Int? = null)

private fun SwipeAction.look(): SwipeLook = when (this) {
    SwipeAction.DONE -> SwipeLook(Icons.Default.Check, SwipeTone.YES)
    SwipeAction.HAPPENED, SwipeAction.SUGGESTED -> SwipeLook(Icons.Default.Check, SwipeTone.YES, leaves = true)
    SwipeAction.TIER -> SwipeLook(Icons.Default.Layers, SwipeTone.YES, leaves = true)
    SwipeAction.REPLY -> SwipeLook(Icons.AutoMirrored.Filled.Reply, SwipeTone.MESSAGE)
    SwipeAction.CALL -> SwipeLook(Icons.Default.Call, SwipeTone.CALL)
    SwipeAction.TEXT -> SwipeLook(Icons.Default.Email, SwipeTone.MESSAGE)
    SwipeAction.WHATSAPP -> SwipeLook(Icons.Default.Forum, SwipeTone.WHATSAPP, mark = dev.pcrm.R.drawable.ic_ch_whatsapp)
    SwipeAction.INSTAGRAM -> SwipeLook(Icons.Default.Forum, SwipeTone.INSTAGRAM, mark = dev.pcrm.R.drawable.ic_ch_instagram)
    SwipeAction.SNOOZE_LATER -> SwipeLook(Icons.Default.DateRange, SwipeTone.LATER)
    SwipeAction.SNOOZE_TOMORROW, SwipeAction.SNOOZE_WEEK -> SwipeLook(Icons.Default.DateRange, SwipeTone.LATER, leaves = true)
    SwipeAction.DISMISS, SwipeAction.CANCEL -> SwipeLook(Icons.Default.Close, SwipeTone.REMOVE, leaves = true)
    SwipeAction.SKIP -> SwipeLook(Icons.Default.PersonOff, SwipeTone.SKIP, leaves = true)
    SwipeAction.OPEN -> SwipeLook(Icons.Default.Person, SwipeTone.OPEN)
    SwipeAction.OFF -> SwipeLook(Icons.Default.Close, SwipeTone.OPEN)
}

/**
 * The pill's colours for [tone]: a light tint while dragging, then solid once letting go would do it. Background to
 * content. The tints come from the tone's one colour the same way custom tier colours do.
 */
@Composable
private fun swipeColors(tone: SwipeTone, armed: Boolean): Pair<Color, Color> {
    val c = MaterialTheme.colorScheme
    // Every tone comes from the theme, so they follow dark mode and the app's colours.
    return when (tone) {
        SwipeTone.YES, SwipeTone.CALL, SwipeTone.OPEN ->
            if (armed) c.primary to c.onPrimary else c.primaryContainer to c.onPrimaryContainer
        SwipeTone.MESSAGE, SwipeTone.WHATSAPP ->
            if (armed) c.secondary to c.onSecondary else c.secondaryContainer to c.onSecondaryContainer
        SwipeTone.INSTAGRAM, SwipeTone.LATER ->
            if (armed) c.tertiary to c.onTertiary else c.tertiaryContainer to c.onTertiaryContainer
        SwipeTone.REMOVE -> if (armed) c.error to c.onError else c.errorContainer to c.onErrorContainer
        SwipeTone.SKIP -> if (armed) c.outline to c.surface else c.surfaceContainerHighest to c.onSurfaceVariant
    }
}

/**
 * What a swipe acts on. Each list fills in what it has: a Pending row its [item], a plan row its [plan], Sort into
 * tiers the tiers on offer ([sorting]).
 */
internal class SwipeTarget(
    val personId: Long,
    val person: Person? = null,
    val number: String? = null,
    val item: PendingItem? = null,
    val plan: Plan? = null,
    val sorting: Boolean = false,
    val suggested: Tier? = null,
    val picked: Tier? = null,
)

/**
 * The one place a swipe setting turns into what it does, for every list. Null when the action makes no sense for
 * this row (a snooze on a person, a call with no number); the compiler checks every action is covered.
 */
private fun swipeAct(vm: AppViewModel, ctx: android.content.Context, a: SwipeAction, t: SwipeTarget): (() -> Unit)? {
    val p = t.person
    val item = t.item
    val n = t.number
    fun snooze(i: Int) = item?.let { fun() { vm.snooze(it, snoozeOptions(System.currentTimeMillis())[i].second) } }
    fun tier(to: Tier?) = if (p == null || to == null) null else fun() { vm.setTier(p, to.id, to.name) }
    return when (a) {
        SwipeAction.DONE -> if (t.plan != null || t.sorting) null else fun() { vm.logTarget = LogTarget(t.personId, item?.channel, done = item?.takeIf { it.date != null }) }
        SwipeAction.REPLY -> item?.let {
            fun() {
                val direct = replyChannel(it, n)
                if (direct != null) vm.contactVia(ctx, it.person, direct, n) else vm.logTarget = LogTarget(it.person.id, it.channel)
            }
        }
        SwipeAction.CALL -> if (p == null || n == null) null else fun() { vm.contactVia(ctx, p, Channel.CALL, n) }
        SwipeAction.TEXT -> if (p == null || n == null) null else fun() { vm.contactVia(ctx, p, Channel.SMS, n) }
        SwipeAction.WHATSAPP -> if (p == null || n == null) null else fun() { vm.contactVia(ctx, p, Channel.WHATSAPP, n) }
        SwipeAction.INSTAGRAM -> if (p == null || p.igUsernames.isEmpty()) null else fun() { vm.contactVia(ctx, p, Channel.INSTAGRAM, n) }
        SwipeAction.SNOOZE_LATER -> item?.let { fun() { vm.snoozePick = listOf(it) } }
        SwipeAction.SNOOZE_TOMORROW -> snooze(1)
        SwipeAction.SNOOZE_WEEK -> snooze(2)
        SwipeAction.DISMISS -> item?.let { fun() { vm.dismiss(it) } }
        SwipeAction.HAPPENED -> t.plan?.let { fun() { vm.closePlan(it, happened = true) } }
        SwipeAction.CANCEL -> t.plan?.let { fun() { vm.closePlan(it, happened = false) } }
        SwipeAction.SKIP -> if (t.sorting && p != null) fun() { vm.skip(p) } else null
        SwipeAction.SUGGESTED -> if (t.sorting) tier(t.suggested) else null
        SwipeAction.TIER -> if (t.sorting) tier(t.picked) else null
        SwipeAction.OPEN -> fun() { vm.open(Screen.Contact(t.personId)) }
        SwipeAction.OFF -> null
    }
}

/** The swipe [a] on a row showing [t], or none when the setting is Nothing or it cannot be done here. */
internal fun swipeOn(vm: AppViewModel, ctx: android.content.Context, a: SwipeAction, t: SwipeTarget, label: String = a.short): Swipe? =
    swipeAct(vm, ctx, a, t)?.let { act -> a.look().let { Swipe(label, it.icon, it.leaves, it.mark, it.tone, act) } }

/** The swipe for a pending row's setting. */
private fun swipeFor(vm: AppViewModel, ctx: android.content.Context, a: SwipeAction, item: PendingItem, number: String?): Swipe? =
    swipeOn(vm, ctx, a, SwipeTarget(item.person.id, item.person, number, item = item))

/** The swipe for a plan row: [ask] for "Did it happen?", where the two answers read Yes and No. */
private fun planSwipe(vm: AppViewModel, ctx: android.content.Context, a: SwipeAction, plan: Plan, ask: Boolean): Swipe? = swipeOn(
    vm, ctx, a, SwipeTarget(plan.personId, plan = plan),
    label = when (a) { SwipeAction.HAPPENED -> if (ask) "Yes" else a.short; SwipeAction.CANCEL -> if (ask) "No" else a.short; else -> a.short },
)

/** What swiping [spot] right and left is set to. */
internal fun AppViewModel.swipes(spot: dev.pcrm.SwipeSpot): Pair<SwipeAction, SwipeAction> =
    settings.swipes.getValue(spot).let { (r, l) -> r.value to l.value }

@Composable
private fun SwipeIcon(s: Swipe, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) =
    if (s.mark != null) Icon(androidx.compose.ui.res.painterResource(s.mark), contentDescription = null, tint = tint, modifier = modifier)
    else Icon(s.icon, contentDescription = null, tint = tint, modifier = modifier)

/**
 * A pending row you can swipe right ([start]) or left ([end]). A pill grows out from the edge as the row
 * moves; once it has gone [distance] of the row's width it fills with colour and the phone ticks. Only
 * that distance decides: letting go short of it springs back, however fast the flick.
 */
@Composable
internal fun SwipeRow(index: Int, count: Int, start: Swipe?, end: Swipe?, modifier: Modifier = Modifier, distance: Float = 0.35f, content: @Composable () -> Unit) {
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
            val (tint, onTint) = swipeColors(s.tone, armed = false)
            val (solid, onSolid) = swipeColors(s.tone, armed = true)
            // Once letting go would do it, the solid colour spreads out from the icon across the pill, and back when you pull back.
            val fill by animateFloatAsState(if (armed) 1f else 0f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "fill")
            val fg = androidx.compose.ui.graphics.lerp(onTint, onSolid, fill.coerceIn(0f, 1f))
            val iconScale by animateFloatAsState(if (armed) 1.15f else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "icon")
            val density = LocalDensity.current
            // The gap the row has opened, less the margin around the pill. The pill never gets thinner than a circle:
            // it comes out from under the row as one, scaling up, then stretches with the finger.
            val gap = with(density) { kotlin.math.abs(dx).toDp() } - 12.dp
            val grow = (gap / PillHeight).coerceIn(0f, 1f)
            val labelled = gap >= PillHeight + 64.dp
            Box(
                Modifier
                    .matchParentSize()
                    .padding(bottom = SegGap)
                    .clip(segShape(index, count))
                    .background(c.surfaceContainerLow)
                    .padding(horizontal = 12.dp),
                contentAlignment = if (fromStart) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Row(
                    Modifier
                        .width(gap.coerceAtLeast(PillHeight))
                        .height(PillHeight)
                        .graphicsLayer {
                            alpha = grow
                            scaleX = 0.5f + grow / 2; scaleY = scaleX
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (fromStart) 0f else 1f, 0.5f)
                        }
                        .clip(CircleShape)
                        .background(tint)
                        .drawBehind {
                            val f = fill.coerceIn(0f, 1f)
                            if (f > 0f) {
                                val w = size.height + (size.width - size.height) * f
                                drawRoundRect(
                                    solid, alpha = (f * 4f).coerceAtMost(1f),
                                    topLeft = androidx.compose.ui.geometry.Offset(if (fromStart) 0f else size.width - w, 0f),
                                    size = androidx.compose.ui.geometry.Size(w, size.height),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2),
                                )
                            }
                        }
                        .padding(horizontal = (PillHeight - 24.dp) / 2),
                    // The icon stays put at the edge it came from; the label follows it inwards.
                    horizontalArrangement = if (fromStart) Arrangement.Start else Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val label: @Composable () -> Unit = {
                        androidx.compose.animation.AnimatedVisibility(
                            labelled,
                            enter = androidx.compose.animation.fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) +
                                androidx.compose.animation.expandHorizontally(MaterialTheme.motionScheme.fastSpatialSpec(), expandFrom = if (fromStart) Alignment.Start else Alignment.End),
                            exit = androidx.compose.animation.fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
                                androidx.compose.animation.shrinkHorizontally(MaterialTheme.motionScheme.fastSpatialSpec(), shrinkTowards = if (fromStart) Alignment.Start else Alignment.End),
                        ) {
                            Text(
                                s.label, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false,
                                modifier = Modifier.padding(start = if (fromStart) 10.dp else 0.dp, end = if (fromStart) 0.dp else 10.dp),
                            )
                        }
                    }
                    val icon: @Composable () -> Unit = {
                        SwipeIcon(s, tint = fg, modifier = Modifier.size(24.dp).graphicsLayer { scaleX = iconScale; scaleY = iconScale })
                    }
                    if (fromStart) { icon(); label() } else { label(); icon() }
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
                            // If the row is still here a moment later it did not leave after all; bring it back
                            // rather than leave it hidden off to the side.
                            kotlinx.coroutines.delay(1000)
                            move(0f)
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

/** How tall a swipe pill is; also its smallest width, as a circle. */
private val PillHeight = 48.dp

/** Open and Dismiss, then Done with the snooze choices in one split button. */
@Composable
private fun PendingActions(vm: AppViewModel, item: PendingItem, now: Long) {
    var menu by remember { mutableStateOf(false) }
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
            MorphMenu(menu, { menu = false }) {
                snoozeOptions(now).forEach { (label, until) ->
                    MenuItem(
                        text = { Text("Snooze · $label") }, leadingIcon = { Icon(Icons.Default.DateRange, contentDescription = null) },
                        onClick = { menu = false; vm.snooze(item, until) },
                    )
                }
                MenuItem(
                    text = { Text("Pick a date") }, leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                    onClick = { menu = false; vm.snoozePick = listOf(item) },
                )
            }
        }
    }
}

// ---- People ----

@Composable
private fun PeopleTab(vm: AppViewModel, q: String, onQ: (String) -> Unit, list: LazyListState) {
    val ctx = LocalContext.current
    val numbers by vm.numbers.collectAsState()
    val (swipeR, swipeL) = vm.swipes(dev.pcrm.SwipeSpot.CONTACTS)
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val now by vm.now.collectAsState()
    // A filter on a tier since deleted shows everyone in a tier again.
    val filter = vm.peopleFilter.takeIf { it in peopleFilters(tiers) } ?: FILTER_ALL
    // Reminder notes are searched too.
    val nudges by vm.nudges.collectAsState()
    val remindersOf = remember(nudges) { nudges.filter { !it.done && it.note.isNotBlank() }.groupBy({ it.personId }, { it.note }) }
    val shown = remember(people, q, filter, remindersOf) {
        people.filter { p ->
            searchHit(p, q, remindersOf[p.id].orEmpty()) != null && when {
                // A search looks through everyone; otherwise "All tiers" is only people you put in one.
                filter == FILTER_ALL -> q.isNotBlank() || p.tierId != null
                filter == FILTER_NO_TIER -> p.tierId == null && !p.skipped
                filter == FILTER_SKIPPED -> p.skipped
                else -> p.tierId == filter
            }
        }
    }
    // Under a letter for each first letter; anything that does not start with a letter goes under #.
    val byLetter = remember(shown) {
        shown.groupBy { p -> p.name.firstOrNull()?.uppercaseChar()?.takeIf { it.isLetter() }?.toString() ?: "#" }
    }
    val tierById = remember(tiers) { tiers.associateBy { it.id } }
    // Long-press a row to start choosing several people; then tapping rows adds or removes them.
    val selection = rememberSelection<Long>()
    val choosing = selection.active
    BackHandler(enabled = choosing) { selection.clear() }

    // Search grows out of its button into a bar along the bottom; the tier filter grows into its menu.
    var searching by rememberSaveable { mutableStateOf(q.isNotEmpty()) }
    fun closeSearch() { onQ(""); searching = false }
    Box(Modifier.fillMaxSize()) {
    // While the keyboard is up, the last results stay above it.
    LazyColumn(state = list, contentPadding = PillTabPadding, modifier = Modifier.imePadding()) {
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
                val pick = selection.pick(p.id)
                // When the search matched a note rather than the name, show the part that matched.
                val hit = searchHit(p, q, remindersOf[p.id].orEmpty()).orEmpty()
                // Swipes are set in Settings; off while choosing several people.
                fun swipe(a: SwipeAction): Swipe? = if (choosing) null else swipeOn(vm, ctx, a, SwipeTarget(p.id, p, numbers[p.id]))
                // Rows slide into place as you type, without fading in and out on every keystroke.
                SwipeRow(
                    i, group.size, start = swipe(swipeR), end = swipe(swipeL), distance = vm.settings.swipeDistance.value.fraction,
                    modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                ) { SegRow(
                    index = i, count = group.size,
                    onClick = { vm.open(Screen.Contact(p.id)) }, pick = pick,
                    leading = { Avatar(p.name, tier?.color, photo = p.photoUri) },
                    headline = p.name,
                    supporting = hit.ifEmpty { personSummary(p, tier, now).joinToString(" · ") },
                    highlight = if (hit.isEmpty()) "" else q,
                    trailing = if (choosing) null else ({ if (late != 0) LateChip(late, cadenceDays(p, tier), tier?.color) }),
                ) }
            }
        }
    }
    // The first letters down the edge, to jump along a long list. Not while searching, when the list is short.
    if (!choosing && !searching && q.isBlank() && byLetter.size > 3) {
        val scope = rememberCoroutineScope()
        val starts = remember(byLetter) {
            var at = 0
            byLetter.entries.associate { (letter, group) -> letter to at.also { at += 1 + group.size } }
        }
        LetterIndex(byLetter.keys.toList(), Modifier.align(Alignment.CenterEnd)) { letter -> starts[letter]?.let { scope.launch { list.scrollToItem(it) } } }
    }
    // At the top the tier filter is the wide one; scrolled down Search widens instead.
    TabPills(
        list, visible = !choosing, open = searching,
        onClose = { closeSearch() },
    ) { scrolled ->
        PillSlot(true, if (searching) Modifier.weight(1f) else Modifier) {
            SearchMorphPill(
                searching, { if (it) searching = true else closeSearch() }, q, onQ,
                "Search ${people.size} people", expanded = !scrolled,
            )
        }
    }
    PeopleChoosing(vm, selection, people, shown, tiers, Modifier.align(Alignment.BottomCenter))
    }
}

/** What to do with everyone chosen on People, floating above the list. Its own function, so only it redraws as you choose. */
@Composable
private fun PeopleChoosing(vm: AppViewModel, selection: Selection<Long>, people: List<Person>, shown: List<Person>, tiers: List<Tier>, modifier: Modifier) {
    var pickTier by remember { mutableStateOf(false) }
    val ids = selection.keys
    val chosen = remember(people, ids.toSet()) { people.filter { it.id in ids } }
    val all = shown.all { it.id in ids }
    ChoosingToolbar(
        selection.active, selection.size, all, modifier, everyone = "everyone shown",
        onClear = { selection.clear() },
        onToggleAll = { val mine = shown.map { it.id }; selection.setAll(if (all) ids - mine.toSet() else ids + mine) },
    ) {
        val allSkipped = chosen.isNotEmpty() && chosen.all { it.skipped }
        IconButton(shapes = IconButtonDefaults.shapes(), onClick = { vm.skip(chosen, !allSkipped); selection.clear() }) {
            Icon(if (allSkipped) Icons.Default.PersonAdd else Icons.Default.PersonOff, contentDescription = if (allSkipped) "Bring back" else "Skip")
        }
        Spacer(Modifier.width(4.dp))
        Button(shapes = ButtonDefaults.shapes(), onClick = { pickTier = true }) { Text("Set tier") }
    }
    if (pickTier) TierPickerDialog(
        tiers, chosen.map { it.tierId }.distinct().singleOrNull(),
        onPick = { t ->
            vm.setTier(chosen, t, tiers.firstOrNull { it.id == t }?.name ?: "No tier")
            pickTier = false
            selection.clear()
        },
        onDismiss = { pickTier = false },
    )
}

/** How long going back takes, and so how a back swipe's progress maps onto it. */
internal const val BACK_MS = 400
