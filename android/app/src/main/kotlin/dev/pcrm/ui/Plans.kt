@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package dev.pcrm.ui

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pcrm.AppViewModel
import dev.pcrm.data.CalendarEvent
import dev.pcrm.data.DAY_MS
import dev.pcrm.data.Person
import dev.pcrm.data.PlanKind
import dev.pcrm.data.PlanState
import dev.pcrm.data.planTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** "Today 18:00", "Tomorrow 09:30", "Fri 20 Nov 18:00". */
fun planWhen(at: Long, now: Long): String = "${dayLabel(at, now)} ${clock(at)}"

/** On a contact's page: what is planned with them, only when something is. Plan from the row under their name. */
@Composable
fun PlansSection(vm: AppViewModel, person: Person, now: Long) {
    val plans by vm.plans.collectAsState()
    val mine = plans.filter { it.personId == person.id && it.state == PlanState.OPEN }.sortedBy { it.at }
    if (mine.isEmpty()) return

    SectionTitle("Plans")
    mine.forEachIndexed { i, plan ->
        val over = plan.endAt <= now
        SegRow(
            index = i, count = mine.size, headline = plan.title,
            supporting = planWhen(plan.at, now) + when {
                over -> " · did it happen?"
                plan.eventId != null -> " · in your calendar"
                else -> ""
            },
            trailing = {
                if (over) {
                    TextButton(shapes = ButtonDefaults.shapes(), onClick = { vm.closePlan(plan, happened = false) }) { Text("No") }
                    FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { vm.closePlan(plan, happened = true) }) { Text("Yes") }
                } else TextButton(shapes = ButtonDefaults.shapes(), onClick = { vm.closePlan(plan, happened = false) }) { Text(if (plan.ours) "Cancel" else "Not them") }
            },
        )
    }
}

/**
 * Under a contact's name: Plan (a call, a hangout, or an event already in the calendar), Remind me, and
 * Need to reply, as one connected row with each icon above its name, like the ways to get in touch.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ContactPlanRow(vm: AppViewModel, person: Person) {
    var planning by remember { mutableStateOf<PlanKind?>(null) }
    var linking by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        @Composable
        fun RowScope.Action(i: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, open: Boolean = false, extra: @Composable () -> Unit = {}) {
            Box(Modifier.weight(1f)) {
                // While its menu is out the tile squares up like a menu button and its fill turns lighter.
                val c = MaterialTheme.colorScheme
                val fill by androidx.compose.animation.animateColorAsState(
                    if (open) androidx.compose.ui.graphics.lerp(c.secondaryContainer, c.onSecondaryContainer, 0.2f) else c.secondaryContainer,
                    MaterialTheme.motionScheme.fastEffectsSpec(), label = "planFill",
                )
                FilledTonalButton(
                    onClick = onClick, shapes = if (open) menuShapes(true) else connectedShapes(i, 3), contentPadding = PaddingValues(horizontal = 2.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = fill),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                        Text(label, maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                }
                extra()
            }
        }
        Action(0, Icons.Default.DateRange, "Plan", { menu = true }, open = menu) {
            MorphMenu(menu, { menu = false }) {
                MenuItem(text = { Text("Plan a call") }, leadingIcon = { Icon(Icons.Default.Call, null) }, onClick = { menu = false; planning = PlanKind.CALL })
                MenuItem(text = { Text("Plan a hangout") }, leadingIcon = { Icon(Icons.Default.Groups, null) }, onClick = { menu = false; planning = PlanKind.HANGOUT })
                MenuItem(text = { Text("Use an event in my calendar") }, leadingIcon = { Icon(Icons.Default.Event, null) }, onClick = { menu = false; linking = true })
            }
        }
        Action(1, Icons.Default.Notifications, "Remind me", { vm.nudgeTarget = dev.pcrm.NudgeTarget(person.id) })
        Action(2, Icons.AutoMirrored.Filled.Reply, "Need to reply", { vm.logTarget = dev.pcrm.LogTarget(person.id, toReply = true) })
    }
    planning?.let { kind -> PlanDialog(person, kind, onPlan = { k, at -> planning = null; vm.plan(person, k, at) }, onDismiss = { planning = null }, onUseEvent = { planning = null; linking = true }) }
    if (linking) LinkEventDialog(vm, person) { linking = false }
}

/** Kind, day and time for a new plan. */
@Composable
internal fun PlanDialog(person: Person, initial: PlanKind, onPlan: (PlanKind, Long) -> Unit, onDismiss: () -> Unit, onUseEvent: (() -> Unit)? = null) {
    val zone = ZoneId.systemDefault()
    var kind by remember { mutableStateOf(initial) }
    // Today at six in the evening while that is still ahead, otherwise tomorrow.
    var date by remember { mutableStateOf(LocalDate.now().let { if (LocalTime.now().hour < 17) it else it.plusDays(1) }) }
    var time by remember { mutableStateOf(LocalTime.of(18, 0)) }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    val at = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
    val now = System.currentTimeMillis()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(planTitle(kind, person.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Connected(PlanKind.entries.map { it.label }, kind.ordinal, { kind = PlanKind.entries[it] })
                WhenButtons(at, now, onDay = { pickDate = true }, onTime = { pickTime = true })
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Today" to 0L, "Tomorrow" to 1L, "In a week" to 7L).forEach { (label, days) ->
                        AssistChip(onClick = { date = LocalDate.now().plusDays(days) }, label = { Text(label) })
                    }
                }
                Text(
                    if (at <= now) "That time has passed; choose a later one."
                    else "Goes into your calendar as \"${planTitle(kind, person.name)}\", ${if (kind == PlanKind.CALL) "30 minutes" else "2 hours"} long. Change it there if you like; the app follows.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (at <= now) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (onUseEvent != null) OutlinedButton(shapes = ButtonDefaults.shapes(), onClick = onUseEvent, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Event, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Pick an event from my calendar")
                }
            }
        },
        confirmButton = { Button(shapes = ButtonDefaults.shapes(), enabled = at > now, onClick = { onPlan(kind, at) }) { Text("Plan") } },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text("Cancel") } },
    )
    if (pickDate) DayPickerDialog(date, onPick = { date = it }, onDismiss = { pickDate = false }, allowed = { !it.isBefore(LocalDate.now()) })
    if (pickTime) TimePickerDialog(time, onPick = { time = it }, onDismiss = { pickTime = false })
}

/** Events from the phone's calendar that are not a plan with this person yet; tapping one makes it one. */
@Composable
internal fun LinkEventDialog(vm: AppViewModel, person: Person, onDismiss: () -> Unit) {
    val now = remember(vm.resumeTick, vm.calendarTick) { System.currentTimeMillis() }
    val allowed = remember(vm.calendarTick) { vm.repo.calendar.allowed() }
    suspend fun load(wide: Boolean) = withContext(Dispatchers.IO) { runCatching { vm.repo.calendar.linkable(now, person.id, wide) }.getOrDefault(emptyList()) }
    // The next two weeks straight away; the whole year only once you search, as that is a much bigger read.
    var q by remember { mutableStateOf("") }
    val searching = q.isNotBlank()
    val events by produceState<List<Pair<CalendarEvent, dev.pcrm.data.Plan?>>?>(null, allowed, vm.resumeTick, vm.calendarTick) { value = load(wide = false) }
    var everything by remember { mutableStateOf<List<Pair<CalendarEvent, dev.pcrm.data.Plan?>>?>(null) }
    LaunchedEffect(searching, allowed, vm.resumeTick, vm.calendarTick) { if (searching) everything = load(wide = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("With ${firstName(person.name)}") },
        text = {
            val near = events
            val list = if (searching) everything else near
            when {
                !allowed -> Text("Allow calendar access under Settings > Calendar first.")
                near == null -> Text("Reading your calendar…")
                else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Unsearched: yesterday to two weeks ahead. A search looks through the whole year either way,
                    // what is coming first, soonest first, then what has been, latest first.
                    val shown = remember(list, q) {
                        if (list == null) emptyList()
                        else if (!searching) list.sortedBy { it.first.begin }
                        else dev.pcrm.data.EventSearch.matcher(q).let { hit -> list.filter { hit(it.first) } }
                            .sortedWith(compareBy<Pair<CalendarEvent, dev.pcrm.data.Plan?>> { it.first.end <= now }.thenBy { if (it.first.end > now) it.first.begin else -it.first.begin })
                    }
                    // Dialogs sit on surfaceContainerHigh, so the pill takes the next shade up to stand out.
                    SearchPill(q, { q = it }, "Search by name, note or date", Modifier.fillMaxWidth(), container = MaterialTheme.colorScheme.surfaceContainerHighest)
                    if (shown.isEmpty()) Text(when { !searching -> "Nothing from yesterday to two weeks ahead. Search to find older or later events."; list == null -> "Searching the past and coming year…"; else -> "No event matches" }, Modifier.padding(4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(shown, key = { "${it.first.id}:${it.first.begin}" }) { (ev, cancelled) ->
                            Surface(onClick = { vm.linkEvent(person, ev); onDismiss() }, color = Color.Transparent, shape = RoundedCornerShape(Corner.md)) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 52.dp)
                                        .padding(horizontal = 4.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    // A bar in the colour the calendar app gives the event.
                                    Box(
                                        Modifier
                                            .width(4.dp)
                                            .height(40.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(ev.color?.let { Color(it).copy(alpha = 1f) } ?: MaterialTheme.colorScheme.outlineVariant),
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column {
                                        Text(ev.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                                        Text(planWhen(ev.begin, now) + if (cancelled != null) " · cancelled, tap to plan again" else "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * Opened from a "Did it happen?" notification: everyone the calendar event named, ticked, to untick whoever
 * did not come; a question for each name it left unclear (pick who it was, someone else, or nobody); and
 * Add someone for anyone the event left out. Nobody ticked is the same as "It didn't happen".
 */
@Composable
fun PlanCheckSheet(vm: AppViewModel, key: String, planIds: List<Long>, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val all by vm.plans.collectAsState()
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val now by vm.now.collectAsState()
    // The event may change while this is open: whoever was taken off it drops out, and whoever was added is listed too.
    val asked = all.filter { it.id in planIds || (it.state == PlanState.OPEN && dev.pcrm.notif.Reminders.planKey(it) == key) }
    val plans = asked.filter { it.state == PlanState.OPEN }
    val question = remember(key) { dev.pcrm.data.EventAsks.all(ctx)[key] }
    var away by remember { mutableStateOf(emptySet<Long>()) } // unticked
    val added = remember { mutableStateListOf<Long>() }
    // For each unclear name: who you picked (0 = nobody yet).
    val picked = remember { mutableStateMapOf<Int, Long>() }
    var adding by remember { mutableStateOf<Int?>(null) } // -1: Add someone; else the question being answered
    val title = (plans + asked).firstOrNull()?.title ?: question?.title
    val at = (plans + asked).firstOrNull()?.at ?: question?.at
    adding?.let { slot ->
        PersonPickerDialog(
            if (slot < 0) (if (question?.group != null) "Who was on it?" else "Who else was there?") else "Who was ${question!!.asks[slot].name}?", people, tiers,
            onPick = { if (slot < 0) added += it.id else picked[slot] = it.id; adding = null }, onDismiss = { adding = null },
        )
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).then(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (title == null || at == null || (asked.isEmpty() && planIds.isNotEmpty() && question == null)) {
                Text("Already answered.", style = MaterialTheme.typography.titleMedium)
                Button(onClick = onClose, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth()) { Text("Close") }
                return@Column
            }
            if (asked.isNotEmpty() && plans.isEmpty()) LaunchedEffect(Unit) { onClose() }
            Text(title, style = MaterialTheme.typography.headlineSmallEmphasized)
            Text(planWhen(at, now) + if (question?.group != null) " · who was on it?" else " · who was there?", color = MaterialTheme.colorScheme.onSurfaceVariant)
            val rows = plans.map { it.personId } + added.filter { id -> plans.none { it.personId == id } }
            rows.forEachIndexed { i, id ->
                val p = people.firstOrNull { it.id == id } ?: return@forEachIndexed
                val planned = plans.any { it.personId == id }
                SegRow(
                    index = i, count = rows.size, headline = p.name,
                    supporting = if (planned) null else "Added",
                    trailing = {
                        Checkbox(checked = !planned || id !in away, onCheckedChange = { on ->
                            if (planned) away = if (on) away - id else away + id else if (!on) added.remove(id)
                        })
                    },
                )
            }
            question?.asks?.forEachIndexed { slot, ask ->
                val candidates = ask.candidates.mapNotNull { id -> people.firstOrNull { it.id == id } }
                val chosen = picked[slot] ?: 0L
                Text(
                    when (candidates.size) { 0 -> "Who's ${ask.name}?"; 1 -> "Was ${ask.name} there?"; else -> "Which ${ask.name}?" },
                    style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp),
                )
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    candidates.forEach { p ->
                        FilterChip(selected = chosen == p.id, onClick = { picked[slot] = if (chosen == p.id) 0L else p.id }, label = { Text(p.name) })
                    }
                    val other = chosen > 0L && candidates.none { it.id == chosen }
                    FilterChip(
                        selected = other, onClick = { adding = slot },
                        label = { Text(if (other) people.firstOrNull { it.id == chosen }?.name ?: "Someone else" else "Someone else") },
                    )
                    FilterChip(selected = chosen == -1L, onClick = { picked[slot] = -1L }, label = { Text("Not there") })
                }
            }
            // A group call starts with nobody listed: the picker is the main way in.
            if (question?.group != null && rows.isEmpty()) FilledTonalButton(onClick = { adding = -1 }, shapes = ButtonDefaults.shapes()) { Text("Pick who was on it") }
            else TextButton(onClick = { adding = -1 }, shapes = ButtonDefaults.shapes()) { Text("Add someone") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.answerPlans(key, question, plans, emptySet(), emptyList()); onClose() }, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f).height(56.dp)) {
                    Text(if (question?.group != null) "Wasn't on it" else "It didn't happen")
                }
                Button(onClick = {
                    vm.answerPlans(key, question, plans, plans.map { it.personId }.toSet() - away, added.toList() + picked.values.filter { it > 0 })
                    onClose()
                }, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f).height(56.dp)) {
                    Text("Save")
                }
            }
        }
    }
}

/**
 * Opened from the logged-automatically notification: each entry the app logged by itself since you last
 * confirmed, with Remove for a wrong one (a misheard name, a group chat). Done confirms the rest.
 */
@Composable
fun AutoReviewSheet(vm: AppViewModel, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val people by vm.people.collectAsState()
    val now by vm.now.collectAsState()
    var items by remember { mutableStateOf<List<dev.pcrm.data.Interaction>?>(null) }
    LaunchedEffect(Unit) { items = withContext(Dispatchers.IO) { dev.pcrm.notif.Reminders.unconfirmed(ctx) } }
    val upTo = remember(items) { items?.maxOfOrNull { it.id } ?: 0L }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Logged automatically", style = MaterialTheme.typography.headlineSmallEmphasized)
            val list = items ?: return@Column
            if (list.isEmpty()) Text("Nothing new to check.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            // Takes only the room left over, so the button below stays on screen in a short window.
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 480.dp)) {
                items(list.asReversed(), key = { it.id }) { i ->
                    val line = dev.pcrm.notif.Reminders.autoLine(i, people.firstOrNull { it.id == i.personId }?.name ?: "Someone", now)
                    SegRow(
                        index = list.size - 1 - list.indexOf(i), count = list.size,
                        headline = line.substringBefore(" · "), supporting = line.substringAfter(" · "),
                        trailing = {
                            TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                                vm.deleteInteraction(i.id)
                                items = list - i
                            }) { Text("Remove") }
                        },
                    )
                }
            }
            Button(onClick = { dev.pcrm.notif.Reminders.confirmAuto(ctx, upTo); onClose() }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Text(if (list.isEmpty()) "Close" else "The rest are right")
            }
        }
    }
}
