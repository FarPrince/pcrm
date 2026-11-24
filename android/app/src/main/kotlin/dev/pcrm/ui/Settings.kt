@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package dev.pcrm.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.pcrm.AppViewModel
import dev.pcrm.Screen
import dev.pcrm.notif.Reminders

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val people by vm.people.collectAsState()
    val sync by vm.syncStatus.collectAsState()
    val now by vm.now.collectAsState()
    val tick = vm.resumeTick // re-read permission state after returning from system screens
    var asked by remember { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked++
        vm.refresh()
    }
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked++
        vm.calendarChanged()
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.setSyncFolder(uri)
    }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.backup(uri)
    }
    // Restoring asks once more after the file is chosen, as it cannot be undone.
    var restoreFrom by remember { mutableStateOf<android.net.Uri?>(null) }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> restoreFrom = uri }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.export(uri)
    }
    restoreFrom?.let { uri ->
        AlertDialog(
            onDismissRequest = { restoreFrom = null },
            title = { Text("Restore this backup?") },
            text = {
                Text(
                    "Its people, tiers, history, plans and settings are merged into what is here. Where both changed the same thing, " +
                        "the later change wins, and nothing is duplicated. If sync is on, your other devices get the restored data too. This cannot be undone."
                )
            },
            confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { restoreFrom = null; vm.restore(uri) }) { Text("Restore") } },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { restoreFrom = null }) { Text("Cancel") } },
        )
    }
    fun granted(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    val perms = listOf(
        Triple("Contacts", "Names, numbers, photos, birthdays and dates", Manifest.permission.READ_CONTACTS),
        Triple("Call log", "Who called whom and when", Manifest.permission.READ_CALL_LOG),
        Triple("SMS", "Who and when only; message text is never read", Manifest.permission.READ_SMS),
    )
    val extra = listOf(
        Triple("Notifications", "The app's own quiet reminders", Manifest.permission.POST_NOTIFICATIONS),
        Triple("Phone", "Know when someone rings and when a call ends", Manifest.permission.READ_PHONE_STATE),
    )
    val listenerOn = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners")?.contains(ctx.packageName) == true

    SubScreen(vm, "Settings") { pad ->
        Column(
            Modifier
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            key(tick, asked) {
                // Once everything is allowed there is nothing to do here, so it folds into one line.
                val rows = perms.map { (title, why, perm) -> Triple(title, why, granted(perm)) } +
                    Triple("Notification access", "Incoming WhatsApp and Instagram", listenerOn) +
                    extra.map { (title, why, perm) -> Triple(title, why, granted(perm)) }
                val allOk = rows.all { it.third }
                var showAccess by rememberSaveable { mutableStateOf(false) }
                SectionTitle("Access")
                if (allOk && !showAccess) {
                    SegRow(
                        index = 0, count = 1, onClick = { showAccess = true },
                        headline = "All access allowed", supporting = rows.joinToString(", ") { it.first },
                        trailing = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { showAccess = true }) { Text("Show") } },
                    )
                } else rows.forEachIndexed { i, (title, why, ok) ->
                    val listener = title == "Notification access"
                    val perm = (perms + extra).firstOrNull { it.first == title }?.third
                    SegRow(supportingLines = Int.MAX_VALUE,
                        index = i, count = rows.size, headline = title, supporting = why,
                        trailing = {
                            if (ok) Text(if (listener) "On" else "Allowed", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                            else if (listener) FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("Turn on") }
                            else FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { launcher.launch(arrayOf(perm!!)) }) { Text("Allow") }
                        },
                    )
                }
                if (perms.any { !granted(it.third) }) {
                    Spacer(Modifier.height(8.dp))
                    Button(shapes = ButtonDefaults.shapes(), onClick = { launcher.launch(perms.map { it.third }.toTypedArray()) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Allow contacts, calls and SMS")
                    }
                }
                Footnote(
                    "Calls and Messages are read from the phone's logs, and WhatsApp and Instagram from their notifications. " +
                        "Opening a WhatsApp or Instagram chat from a contact's page also counts as contact. " +
                        "If Android no longer shows the Allow dialog, allow it under the phone's Settings > Apps > PCRM > Permissions.",
                )
            }

            SectionTitle("Detection")
            SegRow(supportingLines = Int.MAX_VALUE,
                index = 0, count = 1, headline = "Detect messages",
                supporting = if (vm.settings.detectMessages.value) "SMS, WhatsApp and Instagram messages are logged by themselves"
                else "Off: only calls are logged by themselves, from the phone, WhatsApp and Instagram",
                trailing = { HapticSwitch(checked = vm.settings.detectMessages.value, onCheckedChange = { vm.settings.detectMessages.value = it }) },
            )

            SectionTitle("Home")
            SegRow(supportingLines = Int.MAX_VALUE, 
                index = 0, count = 1, headline = "Only people in a tier",
                supporting = "Others show up only when you add \"I need to reply\" or a plan",
                trailing = { HapticSwitch(checked = vm.settings.tieredOnly.value, onCheckedChange = { vm.settings.tieredOnly.value = it }) },
            )

            SectionTitle("Swipes")
            dev.pcrm.SwipeSpot.entries.forEachIndexed { i, spot -> SwipeSetting(vm, spot, i, dev.pcrm.SwipeSpot.entries.size + 1) }
            SegRow(supportingLines = Int.MAX_VALUE,
                index = dev.pcrm.SwipeSpot.entries.size, count = dev.pcrm.SwipeSpot.entries.size + 1, headline = "How far to swipe",
                supporting = "For every row above, and the Due soon cards",
                below = {
                    Spacer(Modifier.height(8.dp))
                    Connected(dev.pcrm.SwipeDistance.entries.map { it.label }, vm.settings.swipeDistance.value.ordinal, { vm.settings.swipeDistance.value = dev.pcrm.SwipeDistance.entries[it] })
                },
            )

            key(tick, asked) {
                SectionTitle("Reminders")
                val canNotify = granted(Manifest.permission.POST_NOTIFICATIONS)
                listOf(
                    Triple(Reminders.AFTER_CALL, "After a call", "Offer to add a note when a call with someone in a tier ends"),
                    Triple(Reminders.INCOMING, "When they call", "Show your \"next time\" line while they ring; needs Phone"),
                    Triple(Reminders.DATES, "Birthdays and dates", "On the day, for people in a tier, with Call and Message"),
                    Triple(Reminders.DIGEST, "Morning summary", "One line at 8 with who is waiting on you"),
                    Triple(Reminders.OVERDUE, "Overdue people", "Each morning, grouped, with Open, Done and Snooze; names only"),
                    Triple(Reminders.AUTO, "Check what was logged", "After a call, SMS or message is logged by itself: Looks right, or Review to remove a wrong one"),
                    Triple(Reminders.PLANS, "Did it happen?", "After a plan or a calendar event with your people ends: Yes, No, or who came"),
                    Triple(Reminders.MATCH, "Who is this?", "When someone not matched yet messages or calls you on WhatsApp or Instagram: pick the contact they are"),
                ).let { rows -> rows.forEachIndexed { i, (key, title, why) ->
                    SegRow(supportingLines = Int.MAX_VALUE, 
                        index = i, count = rows.size, headline = title, supporting = why,
                        trailing = { HapticSwitch(checked = canNotify && vm.reminders[key] == true, enabled = canNotify, onCheckedChange = { vm.setReminder(key, it) }) },
                    )
                } }
                Footnote("All reminders are silent.")
            }

            SectionTitle("Appearance")
            SegRow(supportingLines = Int.MAX_VALUE, 
                index = 0, count = 1, headline = "Pure black in dark mode",
                supporting = "For black themes and OLED screens",
                trailing = { HapticSwitch(checked = vm.settings.pureBlack.value, onCheckedChange = { vm.settings.pureBlack.value = it }) },
            )

            SectionTitle("Protection")
            SegRow(supportingLines = Int.MAX_VALUE, 
                index = 0, count = 1, headline = "Lock the app",
                supporting = "Fingerprint, face or screen lock when you open it",
                trailing = { HapticSwitch(checked = vm.settings.lock.value, onCheckedChange = { vm.settings.lock.value = it }) },
            )

            key(tick, asked, vm.calendarTick) {
                SectionTitle("Calendar")
                val cal = vm.repo.calendar
                val on = cal.allowed()
                val calendars = remember(on, vm.calendarTick) { cal.calendars() }
                val target = remember(calendars, vm.calendarTick) { cal.target() }
                var menu by remember { mutableStateOf(false) }
                SegRow(supportingLines = Int.MAX_VALUE, 
                    index = 0, count = if (on) 3 else 1, headline = "Calendar access",
                    supporting = "Planned calls and hangouts go into your calendar, and events you add there show up here",
                    trailing = {
                        if (on) Text("Allowed", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                        else FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { askCalendar.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)) }) { Text("Allow") }
                    },
                )
                if (on) {
                    SegRow(supportingLines = Int.MAX_VALUE, 
                        index = 1, count = 3, headline = "Add plans to",
                        supporting = target?.let { "${it.name}${if (it.account.isBlank() || it.account == it.name) "" else " · ${it.account}"}" } ?: "No calendar on this phone can be written to",
                        trailing = {
                            Box {
                                TextButton(shapes = ButtonDefaults.shapes(), enabled = calendars.size > 1, onClick = { menu = true }) { Text("Change") }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = androidx.compose.foundation.shape.RoundedCornerShape(Corner.lg)) {
                                    calendars.forEach { c ->
                                        DropdownMenuItem(text = { Text(if (c.account.isBlank() || c.account == c.name) c.name else "${c.name} · ${c.account}") }, onClick = {
                                            menu = false
                                            cal.choose(c.id)
                                            vm.calendarChanged()
                                        })
                                    }
                                }
                            }
                        },
                    )
                    SegRow(supportingLines = Int.MAX_VALUE, 
                        index = 2, count = 3, headline = "Pick up my own events",
                        supporting = "\"Call Hana\", \"Hang w/ Hana\", a full name in the title, or a single guest in a tier",
                        trailing = { HapticSwitch(checked = cal.pickUp, onCheckedChange = { cal.pickUp = it; vm.calendarChanged() }) },
                    )
                }
                Footnote(
                    "The app reads and writes the calendar stored on this phone, the one your calendar app shows. It does not contact Google or anyone else itself. " +
                        "Only events from two days back to two weeks ahead are looked at, and only their title, time and guests' email addresses.",
                )
            }

            SectionTitle("Data")
            SegRow(supportingLines = Int.MAX_VALUE, 
                index = 0, count = 2, headline = "${people.size} people",
                supporting = vm.importStatus.ifBlank { "Read when calls or SMS change, and each time the app opens" },
                trailing = { FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { vm.refresh() }) { Text("Read now") } },
            )
            SegRow(supportingLines = Int.MAX_VALUE, 
                index = 1, count = 2, onClick = { vm.open(Screen.Match) },
                leading = { Icon(Icons.Default.Person, contentDescription = null) },
                headline = "Match accounts", supporting = "WhatsApp and Instagram senders",
            )

            SectionTitle("Sync with your computer")
            if (sync.folder == null) {
                SegRow(supportingLines = Int.MAX_VALUE, 
                    index = 0, count = 1, headline = "Not set up",
                    supporting = "Choose the folder Syncthing shares",
                    trailing = { FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { pickFolder.launch(null) }) { Text("Choose") } },
                )
                Footnote(
                    "Syncthing is a separate app. Share one folder between this phone and your computer in Syncthing, then choose that folder here. " +
                        "This app writes its changes into the folder and reads the computer's; nothing goes to a server.",
                )
            } else {
                val state = when {
                    sync.error != null -> sync.error!!
                    sync.lastAt == 0L -> "Not synced yet"
                    else -> "Last synced ${if (now - sync.lastAt < 60_000) "just now" else age(sync.lastAt, now) + " ago"}"
                }
                SegRow(supportingLines = Int.MAX_VALUE, 
                    index = 0, count = 3, headline = sync.folder!!, supporting = state,
                    supportingColor = if (sync.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    trailing = { FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { vm.syncNow() }) { Text("Sync now") } },
                )
                SegRow(supportingLines = Int.MAX_VALUE, 
                    index = 1, count = 3,
                    headline = if (sync.otherDevices.isEmpty()) "No other device seen yet" else "Also in this folder: ${sync.otherDevices.joinToString()}",
                    supporting = "This phone writes changes-${vm.repo.sync.device}.jsonl",
                )
                SegRow(supportingLines = Int.MAX_VALUE, 
                    index = 2, count = 3, headline = "Folder",
                    trailing = {
                        TextButton(shapes = ButtonDefaults.shapes(), onClick = { pickFolder.launch(null) }) { Text("Change") }
                        TextButton(shapes = ButtonDefaults.shapes(), onClick = { vm.setSyncFolder(null) }) { Text("Stop") }
                    },
                )
            }

            SectionTitle("Sync through GitHub")
            val gh = sync.github
            var setup by remember { mutableStateOf(false) }
            if (gh.repo == null) {
                SegRow(supportingLines = Int.MAX_VALUE, 
                    index = 0, count = 1, headline = "Not set up",
                    supporting = "A private repository of yours, encrypted",
                    trailing = { FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { vm.gitHubError = null; setup = true }) { Text("Set up") } },
                )
                Footnote(
                    "Works without Syncthing and away from home. Changes are encrypted on this phone with your passphrase before they are uploaded, " +
                        "so GitHub stores files it cannot read. Use the same passphrase on your computer. If you forget it, the files on GitHub cannot be opened.",
                )
            } else {
                val state = when {
                    gh.error != null -> gh.error
                    gh.lastAt == 0L -> "Not synced yet"
                    else -> "Last synced ${if (now - gh.lastAt < 60_000) "just now" else age(gh.lastAt, now) + " ago"}" +
                        if (gh.waiting > 0) " · ${gh.waiting} changes waiting" else ""
                }
                SegRow(supportingLines = Int.MAX_VALUE, 
                    index = 0, count = 2, headline = gh.repo, supporting = state,
                    supportingColor = if (gh.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    trailing = { FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { vm.syncNow() }) { Text("Sync now") } },
                )
                SegRow(supportingLines = Int.MAX_VALUE, 
                    index = 1, count = 2, headline = "Encrypted with your passphrase",
                    trailing = {
                        TextButton(shapes = ButtonDefaults.shapes(), onClick = { vm.gitHubError = null; setup = true }) { Text("Change") }
                        TextButton(shapes = ButtonDefaults.shapes(), onClick = { vm.stopGitHub() }) { Text("Stop") }
                    },
                )
            }
            if (setup) GitHubDialog(vm, gh.repo.orEmpty()) { setup = false }

            SectionTitle("Backup")
            SegRow(supportingLines = Int.MAX_VALUE, 
                index = 0, count = 3, headline = "Back up everything",
                supporting = "People, tiers, all history, plans, reminders and settings in one file. " +
                    "It is not encrypted, so keep it somewhere private. The GitHub token and passphrase are left out.",
                trailing = {
                    FilledTonalButton(onClick = { saveBackup.launch("pcrm-backup-${java.time.LocalDate.now()}.json") }, enabled = !vm.backupBusy, shapes = ButtonDefaults.shapes()) {
                        Text("Back up")
                    }
                },
            )
            SegRow(supportingLines = Int.MAX_VALUE, 
                index = 1, count = 3, headline = "Restore from a backup",
                supporting = vm.backupStatus.ifBlank { "A backup from this phone, another phone or the computer. It merges, so nothing is duplicated." },
                supportingColor = if (vm.backupStatus.startsWith("Restore failed") || vm.backupStatus.startsWith("Backup failed")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                trailing = {
                    if (vm.backupBusy) LoadingIndicator(Modifier.size(40.dp))
                    else FilledTonalButton(onClick = { openBackup.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }, shapes = ButtonDefaults.shapes()) {
                        Text("Restore")
                    }
                },
            )
            SegRow(supportingLines = Int.MAX_VALUE, 
                index = 2, count = 3, headline = "Export people",
                supporting = if (vm.exportStatus.isBlank()) "A spreadsheet with one row per person, for other apps. Not a backup." else vm.exportStatus,
                trailing = { FilledTonalButton(onClick = { saveCsv.launch("pcrm-people.csv") }, shapes = ButtonDefaults.shapes()) { Text("CSV") } },
            )

            FeatureCheck()

            SectionTitle("Privacy")
            Footnote(
                "Only who, when and which channel are stored. Message text is never read or saved. " +
                    "The data stays on this phone, in an encrypted database, and in your sync folder if you set one up. " +
                    "Backups, exports and the sync folder are plain files. The app only connects to the internet for GitHub sync, if you turn that on, and what it uploads is encrypted.",
            )
        }
    }
}

@Composable
private fun GitHubDialog(vm: AppViewModel, current: String, close: () -> Unit) {
    var repo by remember { mutableStateOf(current) }
    var token by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    val hidden = androidx.compose.ui.text.input.PasswordVisualTransformation()
    val secret = androidx.compose.foundation.text.KeyboardOptions(
        keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false,
    )
    AlertDialog(
        onDismissRequest = { if (!vm.gitHubBusy) close() },
        title = { Text("Sync through GitHub") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(repo, { repo = it }, label = { Text("Repository (owner/name)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    token, { token = it }, label = { Text("Access token") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    visualTransformation = hidden, keyboardOptions = secret,
                    supportingText = { Text("Fine-grained, this repository only, Contents: read and write") },
                )
                OutlinedTextField(
                    pass, { pass = it }, label = { Text("Passphrase") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    visualTransformation = hidden, keyboardOptions = secret,
                    supportingText = { Text("The same one on every device. It cannot be recovered.") },
                )
                vm.gitHubError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (vm.gitHubBusy) Text("Checking with GitHub…", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(shapes = ButtonDefaults.shapes(), enabled = !vm.gitHubBusy, onClick = { vm.setGitHub(repo, token, pass, close) }) { Text("Turn on") } },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), enabled = !vm.gitHubBusy, onClick = close) { Text("Cancel") } },
    )
}

/** One kind of row: what swiping it each way does. Tap to open the choices for both ways. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SwipeSetting(vm: dev.pcrm.AppViewModel, spot: dev.pcrm.SwipeSpot, index: Int, count: Int) {
    var open by rememberSaveable(spot) { mutableStateOf(false) }
    val tiers by vm.tiers.collectAsState()
    val (right, left) = vm.settings.swipes.getValue(spot)
    val (tierR, tierL) = vm.settings.sortTier
    fun name(a: dev.pcrm.SwipeAction, tier: String) = when (a) {
        dev.pcrm.SwipeAction.OFF -> "nothing"
        dev.pcrm.SwipeAction.SUGGESTED -> "suggested tier"
        dev.pcrm.SwipeAction.TIER -> tiers.firstOrNull { it.uid == tier }?.name ?: "a tier (pick one)"
        else -> a.short
    }
    SegRow(
        index = index, count = count, headline = spot.title, onClick = { open = !open }, supportingLines = 2, opens = true,
        supporting = "Right: ${name(right.value, tierR.value)} · Left: ${name(left.value, tierL.value)}",
        trailing = {
            val turn by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "turn")
            Icon(androidx.compose.material.icons.Icons.Default.ExpandMore, contentDescription = if (open) "Close" else "Change", modifier = Modifier.graphicsLayer { rotationZ = turn })
        },
        below = if (open) {
            {
                listOf(Triple("Swipe right", right, tierR), Triple("Swipe left", left, tierL)).forEachIndexed { n, (title, pref, tier) ->
                    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = if (n == 0) 0.dp else 10.dp, bottom = 2.dp))
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        spot.actions.forEach { a ->
                            FilterChip(
                                selected = pref.value == a, onClick = { pref.value = a; if (a == dev.pcrm.SwipeAction.TIER && tiers.none { it.uid == tier.value }) tiers.firstOrNull()?.let { tier.value = it.uid } },
                                label = { Text(when (a) { dev.pcrm.SwipeAction.SUGGESTED -> "Suggested tier"; dev.pcrm.SwipeAction.TIER -> "A tier…"; else -> a.short }) },
                            )
                        }
                    }
                    // "A tier": which one.
                    if (pref.value == dev.pcrm.SwipeAction.TIER) androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        tiers.forEach { t ->
                            val (bg, fg) = tierColors(t.color)
                            FilterChip(
                                selected = tier.value == t.uid, onClick = { tier.value = t.uid }, label = { Text(t.name) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = bg, selectedLabelColor = fg),
                            )
                        }
                    }
                }
            }
        } else null,
    )
}

/** A note under a group of settings: small, quiet and set in a little from the rows. */
@Composable
private fun Footnote(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
    )
}

/**
 * TESTING ONLY: each thing the app does by itself, with what the log last saw of it. Tick one once you have seen it
 * work; with all ticked, Remove logs deletes the log and this section goes away.
 */
@Composable
private fun FeatureCheck() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val log = dev.pcrm.data.FeatureLog
    val version by log.version.collectAsState()
    if (!remember(version) { log.active(ctx) }) return
    val entries = remember(version) { log.entries(ctx) }
    val confirmed = remember(version) { log.confirmed(ctx) }
    val latest = remember(entries) { entries.groupBy { it.feature } }
    val now = System.currentTimeMillis()
    var showAll by remember { mutableStateOf(false) }
    val features = dev.pcrm.data.FeatureLog.Feature.entries

    SectionTitle("Feature check · ${confirmed.size} of ${features.size}")
    features.forEachIndexed { i, f ->
        val seen = latest[f].orEmpty()
        SegRow(
            supportingLines = Int.MAX_VALUE,
            index = i, count = features.size, headline = f.title,
            supporting = seen.firstOrNull()?.let { e ->
                "${planWhen(e.at, now)} · ${e.text}" + if (seen.size > 1) " · seen ${seen.size}×" else ""
            } ?: "Not seen yet. ${f.how}.",
            onClick = { log.confirm(ctx, f, f !in confirmed) },
            leading = { Checkbox(checked = f in confirmed, onCheckedChange = { log.confirm(ctx, f, it) }) },
        )
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { showAll = true }, modifier = Modifier.weight(1f)) { Text("Full log (${entries.size})") }
        Button(
            shapes = ButtonDefaults.shapes(), enabled = confirmed.size == features.size,
            onClick = { log.remove(ctx) }, modifier = Modifier.weight(1f),
        ) { Text("Remove logs") }
    }
    Footnote("For testing. Tick each one once you have seen it work; Remove logs unlocks when all are ticked, deletes the log and hides this section. The log stays on this phone and holds names and times, never message text.")

    if (showAll) AlertDialog(
        onDismissRequest = { showAll = false },
        title = { Text("Feature log") },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 480.dp)) {
                items(entries.size) { k ->
                    val e = entries[k]
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Text("${planWhen(e.at, now)} · ${e.feature.title}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(e.text, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { showAll = false }) { Text("Close") } },
        dismissButton = {
            TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                val text = entries.joinToString("\n") { "${java.time.Instant.ofEpochMilli(it.at)} ${it.feature.name} ${it.text}" }
                ctx.getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("PCRM feature log", text))
            }) { Text("Copy") }
        },
    )
}
