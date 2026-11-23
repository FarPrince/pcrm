@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package dev.pcrm.ui

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pcrm.AppViewModel
import dev.pcrm.data.CalendarEvent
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

/** On a contact's page: what is planned with them, and the buttons to plan something. */
@Composable
fun PlansSection(vm: AppViewModel, person: Person, now: Long) {
    val plans by vm.plans.collectAsState()
    val mine = plans.filter { it.personId == person.id && it.state == PlanState.OPEN }.sortedBy { it.at }
    var planning by remember { mutableStateOf<PlanKind?>(null) }
    var linking by remember { mutableStateOf(false) }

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
    Row(Modifier.padding(top = if (mine.isEmpty()) 0.dp else 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { planning = PlanKind.CALL }, modifier = Modifier.weight(1f)) { Text("Plan a call", maxLines = 1) }
        FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { planning = PlanKind.HANGOUT }, modifier = Modifier.weight(1f)) { Text("Plan a hangout", maxLines = 1) }
    }
    TextButton(shapes = ButtonDefaults.shapes(), onClick = { linking = true }) { Text("Use an event already in my calendar") }

    planning?.let { kind -> PlanDialog(person, kind, onPlan = { k, at -> planning = null; vm.plan(person, k, at) }, onDismiss = { planning = null }) }
    if (linking) LinkEventDialog(vm, person) { linking = false }
}

/** Kind, day and time for a new plan. */
@Composable
internal fun PlanDialog(person: Person, initial: PlanKind, onPlan: (PlanKind, Long) -> Unit, onDismiss: () -> Unit) {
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
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
            }
        },
        confirmButton = { Button(shapes = ButtonDefaults.shapes(), enabled = at > now, onClick = { onPlan(kind, at) }) { Text("Plan") } },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text("Cancel") } },
    )
    if (pickDate) DayPickerDialog(date, onPick = { date = it }, onDismiss = { pickDate = false }, allowed = { !it.isBefore(LocalDate.now()) })
    if (pickTime) TimePickerDialog(time, onPick = { time = it }, onDismiss = { pickTime = false })
}

/** Events from the phone's calendar that are not a plan yet; tapping one makes it a plan with this person. */
@Composable
private fun LinkEventDialog(vm: AppViewModel, person: Person, onDismiss: () -> Unit) {
    val now = remember { System.currentTimeMillis() }
    val allowed = remember(vm.calendarTick) { vm.repo.calendar.allowed() }
    val events by produceState<List<CalendarEvent>?>(null, allowed) {
        value = withContext(Dispatchers.IO) { runCatching { vm.repo.calendar.unlinked(now) }.getOrDefault(emptyList()) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("With ${firstName(person.name)}") },
        text = {
            val list = events
            when {
                !allowed -> Text("Allow calendar access under Settings > Calendar first.")
                list == null -> Text("Reading your calendar…")
                list.isEmpty() -> Text("No other events from yesterday to two weeks ahead.")
                else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    var q by remember { mutableStateOf("") }
                    val shown = remember(list, q) { list.filter { q.isBlank() || it.title.contains(q.trim(), ignoreCase = true) } }
                    // Dialogs sit on surfaceContainerHigh, so the pill takes the next shade up to stand out.
                    SearchPill(q, { q = it }, "Search ${list.size} events", Modifier.fillMaxWidth(), container = MaterialTheme.colorScheme.surfaceContainerHighest)
                    if (shown.isEmpty()) Text("No event matches", Modifier.padding(4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(shown, key = { "${it.id}:${it.begin}" }) { ev ->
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
                                        Text(planWhen(ev.begin, now), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
