package dev.pcrm.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.pcrm.AppViewModel
import dev.pcrm.NudgeTarget
import dev.pcrm.data.Nudge
import dev.pcrm.data.NudgeKind
import dev.pcrm.data.Person
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** On a contact's page: reminders you set to call or message them, still to come. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun NudgesSection(vm: AppViewModel, person: Person, now: Long) {
    val nudges by vm.nudges.collectAsState()
    val mine = nudges.filter { it.personId == person.id && !it.done }
    if (mine.isEmpty()) return
    SectionTitle("Reminders you set")
    mine.forEachIndexed { i, n ->
        SegRow(
            index = i, count = mine.size,
            headline = "${n.kind.label} · ${planWhen(n.at, now)}",
            supporting = n.note.ifBlank { null },
            onClick = { vm.nudgeTarget = NudgeTarget(person.id, n) },
            trailing = { RemoveNudgeButton(vm, n) },
        )
    }
}

/** The ✕ at the end of a reminder's row. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RemoveNudgeButton(vm: AppViewModel, n: Nudge) {
    IconButton(onClick = { vm.deleteNudge(n) }, shapes = IconButtonDefaults.shapes()) {
        Icon(Icons.Default.Close, contentDescription = "Remove this reminder")
    }
}

/**
 * "Remind me": call or message, a day and time, and a note to yourself. At that time the phone shows a
 * notification with the note and a button to call or message them.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun NudgeSheet(vm: AppViewModel, target: NudgeTarget, onClose: () -> Unit = { vm.nudgeTarget = null }) {
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    var personId by remember(target) { mutableStateOf(target.personId) }
    val person = people.firstOrNull { it.id == personId }
    if (person == null) {
        PersonPickerDialog("Remind me about", people, tiers, waiting = vm.waitingIds(), onPick = { personId = it.id }, onDismiss = onClose)
        return
    }
    val zone = ZoneId.systemDefault()
    val old = target.editing
    val start = remember(target) {
        old?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it.at), zone) } ?: defaultTime()
    }
    var kind by remember(target) { mutableStateOf(old?.kind ?: if (person.lastChannel == dev.pcrm.data.Channel.CALL) NudgeKind.CALL else NudgeKind.MESSAGE) }
    var date by remember(target) { mutableStateOf(start.toLocalDate()) }
    var time by remember(target) { mutableStateOf(start.toLocalTime()) }
    var note by remember(target) { mutableStateOf(old?.note ?: "") }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    val now by vm.now.collectAsState()
    val at = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
    val ok = at > System.currentTimeMillis()

    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (old == null) "Remind me to ${kind.label.lowercase()} ${firstName(person.name)}" else "Change reminder",
                style = MaterialTheme.typography.headlineSmallEmphasized,
            )
            Connected(NudgeKind.entries.map { it.label }, kind.ordinal, { kind = NudgeKind.entries[it] })
            Text("When", style = MaterialTheme.typography.titleMedium)
            // Any day and time: tap either to change it. The chips below are only shortcuts.
            WhenButtons(at, now, onDay = { pickDate = true }, onTime = { pickTime = true })
            Text("Tap the day or time to choose any other, or use a shortcut:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                fun set(t: LocalDateTime) {
                    date = t.toLocalDate()
                    time = t.toLocalTime()
                }
                AssistChip(onClick = { set(LocalDateTime.now().plusHours(1).withSecond(0).withNano(0)) }, label = { Text("In 1 hour") })
                if (LocalTime.now().hour < 18) AssistChip(onClick = { set(LocalDate.now().atTime(19, 0)) }, label = { Text("This evening") })
                AssistChip(onClick = { set(LocalDate.now().plusDays(1).atTime(9, 0)) }, label = { Text("Tomorrow") })
            }
            OutlinedTextField(
                value = note, onValueChange = { note = it },
                label = { Text("Note to yourself") }, placeholder = { Text("e.g. ask how the interview went") },
                keyboardOptions = SentenceKeyboard,
                modifier = Modifier.fillMaxWidth().keepAboveKeyboard(), shape = RoundedCornerShape(Corner.lg), maxLines = 4,
            )
            if (!ok) Text("That time has passed; choose a later one.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            Button(shapes = ButtonDefaults.shapes(), 
                enabled = ok,
                onClick = {
                    val n = (old ?: Nudge(personId = person.id, kind = kind, at = at)).copy(personId = person.id, kind = kind, at = at, note = note.trim())
                    vm.saveNudge(n, firstName(person.name))
                    onClose()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            ) { Text(if (old == null) "Remind me" else "Save") }
            Text(
                "You get a notification at that time with your note and a button to ${kind.label.lowercase()} them.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (pickDate) {
        val today = LocalDate.now()
        DayPickerDialog(date, onPick = { date = it }, onDismiss = { pickDate = false }, allowed = { !it.isBefore(today) })
    }
    if (pickTime) TimePickerDialog(time, onPick = { time = it }, onDismiss = { pickTime = false })
}

/** This evening at seven while that is still a while off, otherwise tomorrow at nine. */
private fun defaultTime(): LocalDateTime {
    val now = LocalDateTime.now()
    val evening = now.toLocalDate().atTime(19, 0)
    return if (now.isBefore(evening.minusHours(1))) evening else now.toLocalDate().plusDays(1).atTime(9, 0)
}
