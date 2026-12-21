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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.*
import androidx.compose.animation.togetherWith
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
                        "the later change wins, and nothing is duplicated. If sync is on, your other devices get the restored data too. This cannot be undone.",
                    Modifier.verticalScroll(rememberScrollState()),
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

    // Settings is a short list of groups; each opens its own page, and back returns to the list.
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    androidx.activity.compose.BackHandler(enabled = page != null) { page = null }
    LaunchedEffect(page) { vm.settingsScroll.scrollTo(0) }
    SubScreen(vm, settingsPages.firstOrNull { it.id == page }?.title ?: "Settings", onBack = if (page != null) ({ page = null }) else null) { pad ->
        val motion = MaterialTheme.motionScheme
        // A page slides in from the right over the list, and back out to the right going back.
        androidx.compose.animation.AnimatedContent(
            targetState = page,
            transitionSpec = {
                val forward = targetState != null
                val dir = if (forward) 1 else -1
                (androidx.compose.animation.slideInHorizontally(motion.defaultSpatialSpec()) { dir * it / 4 } + androidx.compose.animation.fadeIn(motion.defaultEffectsSpec())) togetherWith
                    (androidx.compose.animation.slideOutHorizontally(motion.defaultSpatialSpec()) { -dir * it / 4 } + androidx.compose.animation.fadeOut(motion.fastEffectsSpec()))
            },
            label = "settingsPage",
        ) { shownPage ->
        Column(
            Modifier
                .padding(pad)
                .verticalScroll(vm.settingsScroll)
                .padding(horizontal = 16.dp)
                .padding(top = 16.dp, bottom = 24.dp),
        ) {
            if (shownPage == null) {
                settingsPages.forEachIndexed { i, pg ->
                    SegRow(
                        index = i, count = settingsPages.size, onClick = { page = pg.id },
                        leading = { Icon(pg.icon, contentDescription = null) },
                        headline = pg.title, supporting = pg.about, supportingLines = 2,
                        trailing = { Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                    )
                }
            }
            if (shownPage == "access") key(tick, asked) {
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
                    SegRow(supportingLines = 2,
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

            if (shownPage == "alerts") {
            SectionTitle("Detection")
            SegRow(supportingLines = 2,
                index = 0, count = 1, headline = "Detect messages",
                supporting = if (vm.settings.detectMessages.value) "Messages are logged by themselves"
                else "Off: only calls are logged by themselves, from the phone, WhatsApp and Instagram",
                trailing = { HapticSwitch(checked = vm.settings.detectMessages.value, onCheckedChange = { vm.settings.detectMessages.value = it }) },
            )

            }
            if (shownPage == "home") {
            SectionTitle("Home")
            SegRow(supportingLines = 2, 
                index = 0, count = 1, headline = "Only people in a tier",
                supporting = "Others show up only when you add \"I need to reply\" or a plan",
                trailing = { HapticSwitch(checked = vm.settings.tieredOnly.value, onCheckedChange = { vm.settings.tieredOnly.value = it }) },
            )

            SectionTitle("Swipes")
            dev.pcrm.SwipeSpot.entries.forEachIndexed { i, spot -> SwipeSetting(vm, spot, i, dev.pcrm.SwipeSpot.entries.size + 1) }
            SegRow(supportingLines = 2,
                index = dev.pcrm.SwipeSpot.entries.size, count = dev.pcrm.SwipeSpot.entries.size + 1, headline = "How far to swipe",
                supporting = "For every row above, and the Due soon cards",
                below = {
                    Spacer(Modifier.height(8.dp))
                    Connected(dev.pcrm.SwipeDistance.entries.map { it.label }, vm.settings.swipeDistance.value.ordinal, { vm.settings.swipeDistance.value = dev.pcrm.SwipeDistance.entries[it] })
                },
            )

            }
            if (shownPage == "alerts") {
            key(tick, asked) {
                SectionTitle("Reminders")
                val canNotify = granted(Manifest.permission.POST_NOTIFICATIONS)
                @Composable
                fun group(rows: List<Triple<String, String, String>>) = rows.forEachIndexed { i, (key, title, why) ->
                    SegRow(supportingLines = 2,
                        index = i, count = rows.size, headline = title, supporting = why,
                        trailing = { HapticSwitch(checked = canNotify && vm.reminders[key] == true, enabled = canNotify, onCheckedChange = { vm.setReminder(key, it) }) },
                    )
                }
                group(listOf(
                    Triple(Reminders.AFTER_CALL, "After a call", "Offer to add a note when a call with someone in a tier ends"),
                    Triple(Reminders.INCOMING, "When they call", "Show your \"next time\" line while they ring; needs Phone"),
                    Triple(Reminders.AUTO, "Check what was logged", "After a call, SMS or message is logged by itself: Looks right, or Review to remove a wrong one"),
                    Triple(Reminders.PLANS, "Did it happen?", "After a plan or a calendar event with your people ends: Yes, No, or who came"),
                    Triple(Reminders.MATCH, "Who is this?", "When someone not matched yet messages or calls you on WhatsApp or Instagram: pick the contact they are"),
                ))
                Footnote("All reminders are silent.")

                SectionTitle("Morning notification")
                group(listOf(
                    Triple(Reminders.DATES, "Birthdays and dates", "Who has a birthday or date today, with Call"),
                    Triple(Reminders.DIGEST, "Morning summary", "Who to call or text back, and plans to confirm"),
                    Triple(Reminders.OVERDUE, "Overdue people", "Who in a tier is most overdue, with Snooze"),
                ))
                Footnote("One notification at 8 with each part that is on. Turn all three off for none.")
            }

            }
            if (shownPage == "look") {
            SectionTitle("Appearance")
            SegRow(supportingLines = 2, 
                index = 0, count = 1, headline = "Pure black in dark mode",
                supporting = "For black themes and OLED screens",
                trailing = { HapticSwitch(checked = vm.settings.pureBlack.value, onCheckedChange = { vm.settings.pureBlack.value = it }) },
            )

            }
            if (shownPage == "access") {
            SectionTitle("Protection")
            SegRow(supportingLines = 2, 
                index = 0, count = 1, headline = "Lock the app",
                supporting = "Fingerprint, face or screen lock when you open it",
                trailing = { HapticSwitch(checked = vm.settings.lock.value, onCheckedChange = { vm.settings.lock.value = it }) },
            )

            }
            if (shownPage == "calendar") {
            key(tick, asked, vm.calendarTick) {
                SectionTitle("Calendar")
                val cal = vm.repo.calendar
                val on = cal.allowed()
                val calendars = remember(on, vm.calendarTick) { cal.calendars() }
                val target = remember(calendars, vm.calendarTick) { cal.target() }
                var menu by remember { mutableStateOf(false) }
                SegRow(supportingLines = 2, 
                    index = 0, count = if (on) 3 else 1, headline = "Calendar access",
                    supporting = "Plans go to your calendar; its events show up here",
                    trailing = {
                        if (on) Text("Allowed", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                        else FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { askCalendar.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)) }) { Text("Allow") }
                    },
                )
                if (on) {
                    SegRow(supportingLines = 2, 
                        index = 1, count = 3, headline = "Add plans to",
                        supporting = target?.let { "${it.name}${if (it.account.isBlank() || it.account == it.name) "" else " · ${it.account}"}" } ?: "No calendar on this phone can be written to",
                        trailing = {
                            Box {
                                TextButton(shapes = ButtonDefaults.shapes(), enabled = calendars.size > 1, onClick = { menu = true }) { Text("Change") }
                                MorphMenu(menu, { menu = false }) {
                                    calendars.forEach { c ->
                                        MenuItem(text = { Text(if (c.account.isBlank() || c.account == c.name) c.name else "${c.name} · ${c.account}") }, onClick = {
                                            menu = false
                                            cal.choose(c.id)
                                            vm.calendarChanged()
                                        })
                                    }
                                }
                            }
                        },
                    )
                    SegRow(supportingLines = 2, 
                        index = 2, count = 3, headline = "Pick up my own events",
                        supporting = "A name in the title, or one guest in a tier",
                        trailing = { HapticSwitch(checked = cal.pickUp, onCheckedChange = { cal.pickUp = it; vm.calendarChanged() }) },
                    )
                }
                Footnote(
                    "The app reads and writes the calendar stored on this phone, the one your calendar app shows. It does not contact Google or anyone else itself. " +
                        "Only events from two days back to two weeks ahead are looked at, and only their title, time and guests' email addresses.",
                )
            }

            }
            if (shownPage == "data") {
            SectionTitle("Data")
            SegRow(supportingLines = Int.MAX_VALUE, 
                index = 0, count = 2, headline = "${people.size} people",
                supporting = vm.importStatus.ifBlank { "Read when calls or SMS change, and each time the app opens" },
                trailing = { FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { vm.refresh() }) { Text("Read now") } },
            )
            SegRow(supportingLines = 2, 
                index = 1, count = 2, onClick = { vm.open(Screen.Match) },
                leading = { Icon(Icons.Default.Person, contentDescription = null) },
                headline = "Match accounts", supporting = "WhatsApp and Instagram senders",
            )

            }
            if (shownPage == "sync") {
            SectionTitle("Sync with your computer")
            if (sync.folder == null) {
                SegRow(supportingLines = 2, 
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
                SegRow(supportingLines = 2, 
                    index = 1, count = 3,
                    headline = if (sync.otherDevices.isEmpty()) "No other device seen yet" else "Also in this folder: ${sync.otherDevices.joinToString()}",
                    supporting = "This phone writes changes-${vm.repo.sync.device}.jsonl",
                )
                SegRow(supportingLines = 2, 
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
                SegRow(supportingLines = 2, 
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
                SegRow(supportingLines = 2, 
                    index = 1, count = 2, headline = "Encrypted with your passphrase",
                    trailing = {
                        TextButton(shapes = ButtonDefaults.shapes(), onClick = { vm.gitHubError = null; setup = true }) { Text("Change") }
                        TextButton(shapes = ButtonDefaults.shapes(), onClick = { vm.stopGitHub() }) { Text("Stop") }
                    },
                )
            }
            if (setup) GitHubDialog(vm, gh.repo.orEmpty()) { setup = false }

            }
            if (shownPage == "data") {
            SectionTitle("Backup")
            SegRow(supportingLines = 2, 
                index = 0, count = 3, headline = "Back up everything",
                supporting = "Everything in one file. Not encrypted, so keep it private.",
                trailing = {
                    FilledTonalButton(onClick = { saveBackup.launch("pcrm-backup-${java.time.LocalDate.now()}.json") }, enabled = !vm.backupBusy, shapes = ButtonDefaults.shapes()) {
                        Text("Back up")
                    }
                },
            )
            SegRow(supportingLines = Int.MAX_VALUE, 
                index = 1, count = 3, headline = "Restore from a backup",
                supporting = vm.backupStatus.ifBlank { "From any phone or computer. It merges, so nothing doubles." },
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
                supporting = if (vm.exportStatus.isBlank()) "One row per person, for other apps" else vm.exportStatus,
                trailing = { FilledTonalButton(onClick = { saveCsv.launch("pcrm-people.csv") }, shapes = ButtonDefaults.shapes()) { Text("CSV") } },
            )

            }
            if (shownPage == "access") {
            SectionTitle("Privacy")
            Footnote(
                "Only who, when and which channel are stored. Message text is never read or saved. " +
                    "The data stays on this phone, in an encrypted database, and in your sync folder if you set one up. " +
                    "Backups, exports and the sync folder are plain files. The app only connects to the internet for GitHub sync, if you turn that on, and what it uploads is encrypted.",
            )
            }
        }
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
            // Scrolls, so whichever field you are typing in can sit above the keyboard.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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


private class SettingsPage(val id: String, val title: String, val about: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

/** The groups Settings opens into, in the order they are listed. */
private val settingsPages = listOf(
    SettingsPage("access", "Access and privacy", "What the app may read, the lock, and what it stores", androidx.compose.material.icons.Icons.Default.Lock),
    SettingsPage("alerts", "Detection and reminders", "What is logged by itself, and the quiet reminders", androidx.compose.material.icons.Icons.Default.Notifications),
    SettingsPage("home", "Home and swipes", "Who shows on Home, what each swipe does", androidx.compose.material.icons.Icons.Default.Home),
    SettingsPage("look", "Appearance", "Dark mode and black themes", androidx.compose.material.icons.Icons.Default.Palette),
    SettingsPage("calendar", "Calendar", "Plans in your calendar, and events picked up", androidx.compose.material.icons.Icons.Default.DateRange),
    SettingsPage("sync", "Sync", "Syncthing and GitHub", androidx.compose.material.icons.Icons.Default.Sync),
    SettingsPage("data", "Data and backup", "Read the phone's logs, match accounts, back up and export", androidx.compose.material.icons.Icons.Default.Storage),
)
