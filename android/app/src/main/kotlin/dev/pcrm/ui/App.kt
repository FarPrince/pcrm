@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package dev.pcrm.ui

import androidx.activity.compose.BackHandler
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
    BackHandler(enabled = vm.stack.size > 1) { vm.back() }

    Box(Modifier.fillMaxSize()) {
        when (val screen = vm.stack.last()) {
            Screen.Home -> HomeScreen(vm)
            is Screen.Contact -> ContactScreen(vm, screen.id)
            Screen.Match -> MatchScreen(vm)
            is Screen.TierEditor -> TierEditorScreen(vm, screen.tierId)
            Screen.Assign -> AssignScreen(vm)
            Screen.Settings -> SettingsScreen(vm)
        }
        SnackbarHost(
            snackbar,
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 88.dp),
        )
    }
    vm.logTarget?.let { LogSheet(vm, it) }
}

@Composable
private fun HomeScreen(vm: AppViewModel) {
    val pending by vm.pending.collectAsState()
    val titles = listOf("Recent", "Tiers", "Pending", "People")
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(titles[vm.tab], style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { vm.open(Screen.Settings) }) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = vm.tab == 0, onClick = { vm.tab = 0 },
                    icon = { Icon(Icons.Default.Home, contentDescription = null) }, label = { Text("Recent") },
                )
                NavigationBarItem(
                    selected = vm.tab == 1, onClick = { vm.tab = 1 },
                    icon = { Icon(Icons.Default.List, contentDescription = null) }, label = { Text("Tiers") },
                )
                NavigationBarItem(
                    selected = vm.tab == 2, onClick = { vm.tab = 2 },
                    icon = {
                        BadgedBox(badge = { if (pending.isNotEmpty()) Badge { Text(pending.size.toString()) } }) {
                            Icon(Icons.Default.Notifications, contentDescription = null)
                        }
                    },
                    label = { Text("Pending") },
                )
                NavigationBarItem(
                    selected = vm.tab == 3, onClick = { vm.tab = 3 },
                    icon = { Icon(Icons.Default.Person, contentDescription = null) }, label = { Text("People") },
                )
            }
        },
        floatingActionButton = {
            if (vm.tab == 0) {
                ExtendedFloatingActionButton(
                    onClick = { vm.logTarget = LogTarget(null) },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("Log contact") },
                )
            }
        },
    ) { pad ->
        Box(
            Modifier
                .padding(pad)
                .fillMaxSize()
        ) {
            when (vm.tab) {
                0 -> RecentTab(vm)
                1 -> TiersTab(vm)
                2 -> PendingTab(vm, pending)
                else -> PeopleTab(vm)
            }
        }
    }
}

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
private fun RecentTab(vm: AppViewModel) {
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

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp)) {
        item {
            Connected(recentFilters.map { it.first }, filter, { filter = it }, fill = false)
        }
        if (unmatched > 0) {
            item {
                Surface(
                    onClick = { vm.open(Screen.Match) },
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (unmatched == 1) "1 account to match" else "$unmatched accounts to match", style = MaterialTheme.typography.titleMedium)
                            Text("Link them to contacts so their messages count", style = MaterialTheme.typography.bodyMedium)
                        }
                        Text("Match", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        if (rows.isEmpty()) {
            item {
                Column(Modifier.padding(top = 48.dp, start = 8.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Nothing here yet", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Calls and SMS appear once you allow access. WhatsApp and Instagram appear from the moment notification access is on.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = { vm.open(Screen.Settings) }) { Text("Set up access") }
                }
            }
        }
        groups.forEach { (day, list) ->
            item(key = "h$day") { SectionTitle(day) }
            itemsIndexed(list, key = { _, r -> r.id }) { i, r ->
                val name = r.personName ?: r.accountName ?: "Unknown"
                SegRow(
                    index = i, count = list.size,
                    onClick = { if (r.personId != null) vm.open(Screen.Contact(r.personId)) else vm.open(Screen.Match) },
                    leading = { Avatar(name, r.personId?.let { tierColor[it] }, photo = r.personId?.let { photos[it] }) },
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
private fun TiersTab(vm: AppViewModel) {
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val now by vm.now.collectAsState()
    val byTier = remember(people) { people.groupBy { it.tierId } }
    val untiered = people.count { it.tierId == null && !it.skipped }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(tiers, key = { it.id }) { tier ->
            TierCard(vm, tier, queueOrder(byTier[tier.id].orEmpty(), now), now)
        }
        item {
            if (untiered > 0) {
                SegRow(
                    index = 0, count = 2, onClick = { vm.open(Screen.Assign) },
                    headline = if (untiered == 1) "1 person without a tier" else "$untiered people without a tier",
                    supporting = "Sort them into tiers, one tap each",
                )
            }
            SegRow(
                index = if (untiered > 0) 1 else 0, count = if (untiered > 0) 2 else 1, onClick = { vm.newTier() },
                leading = { Icon(Icons.Default.Add, contentDescription = null) },
                headline = "New tier",
            )
        }
    }
}

@Composable
private fun TierCard(vm: AppViewModel, tier: Tier, queue: List<Person>, now: Long) {
    val (bg, fg) = tierColors(tier.color)
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 14.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tier.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${cadenceLabel(tier.cadenceDays)} · ${queue.size} ${if (queue.size == 1) "person" else "people"}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(12.dp)) {
                    IconButton(onClick = { vm.open(Screen.TierEditor(tier.id)) }) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit ${tier.name}")
                    }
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
                        Surface(onClick = { vm.open(Screen.Contact(p.id)) }, color = Color.Transparent, shape = RoundedCornerShape(16.dp)) {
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
private fun PendingTab(vm: AppViewModel, pending: List<PendingItem>) {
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
    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
        if (planned.isNotEmpty()) {
            item(key = "hplanned") { SectionTitle("Planned · ${planned.size}") }
            itemsIndexed(planned, key = { _, it -> "plan${it.id}" }) { i, plan ->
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
        if (pending.isEmpty()) {
            item {
                Column(Modifier.padding(top = 48.dp, start = 8.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("All caught up", style = MaterialTheme.typography.headlineSmall)
                    Text("No calls to return, messages to answer, birthdays or dates coming up, or people overdue.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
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
                item(key = "h$kind") { SectionTitle("$title · ${list.size}") }
                itemsIndexed(list, key = { _, it -> "${it.kind}${it.person.id}${it.ref}" }) { i, item ->
                    val tier = tiers.firstOrNull { it.id == item.person.tierId }
                    val key = MarkKey(item.person.id, item.kind, item.ref)
                    val plan = item.plan
                    if (plan != null) {
                        SegRow(
                            index = i, count = list.size, onClick = { vm.open(Screen.Contact(item.person.id)) },
                            leading = { Avatar(item.person.name, tier?.color, photo = item.person.photoUri) },
                            headline = item.person.name, supporting = pendingDetail(item, tier, now),
                            trailing = {
                                TextButton(onClick = { vm.closePlan(plan, happened = false) }) { Text("No") }
                                FilledTonalButton(onClick = { vm.closePlan(plan, happened = true) }) { Text("Yes") }
                            },
                        )
                    } else SegRow(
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
                            FilledTonalIconButton(onClick = {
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
                    )
                }
            }
        }
    }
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
            shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp, topEnd = 6.dp, bottomEnd = 6.dp),
            contentPadding = pad, modifier = Modifier.weight(1f),
        ) { Text("Open", maxLines = 1) }
        FilledTonalButton(
            onClick = {
                // Logging contact clears the other kinds by itself; a birthday or date is cleared once the contact is logged.
                vm.logTarget = LogTarget(item.person.id, item.channel, done = item.takeIf { it.date != null })
            },
            shape = RoundedCornerShape(6.dp), contentPadding = pad, modifier = Modifier.weight(1f),
        ) { Text("Done", maxLines = 1) }
        Box(Modifier.weight(1f)) {
            FilledTonalButton(
                onClick = { menu = true },
                shape = RoundedCornerShape(6.dp), contentPadding = pad, modifier = Modifier.fillMaxWidth(),
            ) { Text("Snooze", maxLines = 1) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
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
            shape = RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 20.dp, bottomEnd = 20.dp),
            contentPadding = pad, modifier = Modifier.weight(1f),
        ) { Text("Dismiss", maxLines = 1) }
    }
}

// ---- People ----

@Composable
private fun PeopleTab(vm: AppViewModel) {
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

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
        item {
            OutlinedTextField(
                value = q, onValueChange = { q = it }, singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                placeholder = { Text("Search names and notes") }, shape = RoundedCornerShape(28.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
            )
            Connected(labels, index, { filter = it }, fill = false)
            Spacer(Modifier.height(12.dp))
            if (shown.isEmpty()) Text("No one matches.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
        }
        itemsIndexed(shown, key = { _, p -> p.id }) { i, p ->
            val tier = p.tierId?.let { tierById[it] }
            val late = daysLate(p, tier, now)
            // When the search matched a note rather than the name, show the part that matched.
            val hit = searchHit(p, q).orEmpty()
            SegRow(
                index = i, count = shown.size, onClick = { vm.open(Screen.Contact(p.id)) },
                leading = { Avatar(p.name, tier?.color, photo = p.photoUri) },
                headline = p.name,
                supporting = hit.ifEmpty { "Last contacted ${lastContacted(p, now)}" + if (late > 0) " · ${late}d late" else "" },
                supportingColor = if (late > 0 && hit.isEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                trailing = { if (tier != null) TierChip(tier) else if (p.skipped) Text("Skipped", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) },
            )
        }
    }
}
