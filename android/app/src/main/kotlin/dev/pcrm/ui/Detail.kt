@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package dev.pcrm.ui


import androidx.compose.animation.togetherWith
import dev.pcrm.data.withIgUsernames
import dev.pcrm.data.igUsernames
import androidx.compose.ui.graphics.Color
import dev.pcrm.data.bursts
import dev.pcrm.data.burstLabel
import dev.pcrm.data.groupsAsMessages
import dev.pcrm.data.igHandles
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import dev.pcrm.data.cadenceDays
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material3.*
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pcrm.AppViewModel
import dev.pcrm.LogTarget
import dev.pcrm.Screen
import dev.pcrm.data.Account
import dev.pcrm.data.CADENCE_AUTO
import dev.pcrm.data.Channel
import dev.pcrm.data.QuickMode
import dev.pcrm.data.autoCadence
import dev.pcrm.data.parseQuickLog
import dev.pcrm.data.DAY_MS
import dev.pcrm.data.Direction
import dev.pcrm.data.Person
import dev.pcrm.data.Source
import dev.pcrm.data.daysLate
import dev.pcrm.data.dateRowText
import dev.pcrm.data.upcomingDates
import dev.pcrm.data.queueOrder
import dev.pcrm.data.suggestTier
import dev.pcrm.data.nameMatches

/**
 * A screen opened from Home: a large title that shrinks into the bar as you scroll. With [small], the bar
 * stays small and [titleAlpha] fades its title in, for a screen whose own header already shows the name.
 */
@Composable
fun SubScreen(
    vm: AppViewModel,
    title: String,
    actions: @Composable RowScope.() -> Unit = {},
    small: Boolean = false,
    titleAlpha: () -> Float = { 1f },
    onBack: (() -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val back: @Composable () -> Unit = {
        IconButton(onClick = { onBack?.invoke() ?: vm.back() }, shapes = IconButtonDefaults.shapes()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
    }
    // Flat when scrolled, as on Home.
    val flatBar = TopAppBarDefaults.topAppBarColors(scrolledContainerColor = MaterialTheme.colorScheme.surface)
    // A short window, as in split screen, has no room for the large title, so it gets the small bar too.
    val compact = small || shortWindow()
    val bar = adaptiveBarScroll(compact)
    Scaffold(
        modifier = Modifier.nestedScroll(bar.nestedScrollConnection),
        topBar = {
            AdaptiveTopAppBar(
                compact,
                title = {
                    if (compact) Text(
                        title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLargeEmphasized,
                        modifier = Modifier.graphicsLayer { alpha = titleAlpha() },
                    ) else Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = back, actions = actions, scrollBehavior = bar, colors = flatBar,
            )
        },
        content = { pad ->
            // The page sits in the same rounded panel as Home, under the bar.
            Box(
                Modifier
                    .padding(pad)
                    .consumeWindowInsets(pad)
                    .fillMaxSize()
                    .panel(),
            ) { content(PaddingValues()) }
        },
    )
}

/** Call, Messages, WhatsApp and Instagram, each with its own icon, and whether it can be used. */
@Composable
private fun channelButtons(person: Person, number: String?): List<Triple<Channel, androidx.compose.ui.graphics.painter.Painter, Boolean>> = listOf(
    Triple(Channel.CALL, channelPainter(Channel.CALL, Icons.Outlined.Call), number != null),
    Triple(Channel.SMS, channelPainter(Channel.SMS), number != null),
    Triple(Channel.WHATSAPP, channelPainter(Channel.WHATSAPP), number != null),
    Triple(Channel.INSTAGRAM, channelPainter(Channel.INSTAGRAM), person.igUsernames.isNotEmpty()),
)

/** Opens a channel; for someone with several Instagram accounts, asks which one first. */
@Composable
private fun rememberIgChooser(person: Person, onGo: (Channel, String?) -> Unit): (Channel) -> Unit {
    var choosing by remember { mutableStateOf(false) }
    val handles = person.igUsernames
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text("Which account?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                handles.forEach { h ->
                    Surface(onClick = { choosing = false; onGo(Channel.INSTAGRAM, h) }, color = Color.Transparent, shape = RoundedCornerShape(Corner.md)) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(androidx.compose.ui.res.painterResource(dev.pcrm.R.drawable.ic_ch_instagram), contentDescription = null)
                            Spacer(Modifier.width(12.dp))
                            Text("@$h", style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { choosing = false }) { Text("Cancel") } },
    )
    return { channel -> if (channel == Channel.INSTAGRAM && handles.size > 1) choosing = true else onGo(channel, null) }
}

/** Call, SMS, WhatsApp and Instagram as one connected group, each with its icon above its name. */
@Composable
fun ContactActions(person: Person, number: String?, height: androidx.compose.ui.unit.Dp = 64.dp, onGo: (Channel, String?) -> Unit) {
    val items = channelButtons(person, number)
    val go = rememberIgChooser(person, onGo)
    Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        items.forEachIndexed { i, (channel, icon, enabled) ->
            val inner: @Composable RowScope.() -> Unit = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                    Text(channel.label, maxLines = 1, style = MaterialTheme.typography.labelMedium)
                }
            }
            val mod = Modifier
                .weight(if (channel == Channel.WHATSAPP || channel == Channel.INSTAGRAM) 1.25f else 1f)
                .height(height)
            val pad = PaddingValues(horizontal = 2.dp)
            if (i == 0) Button(onClick = { go(channel) }, enabled = enabled, shapes = connectedShapes(i, items.size), contentPadding = pad, modifier = mod, content = inner)
            else FilledTonalButton(onClick = { go(channel) }, enabled = enabled, shapes = connectedShapes(i, items.size), contentPadding = pad, modifier = mod, content = inner)
        }
    }
}

/** This person's ways to get in touch, floating at the bottom of their page, with Log contact as its button. */
@Composable
private fun ContactToolbar(
    person: Person, number: String?, scrollBehavior: FloatingToolbarScrollBehavior,
    onGo: (Channel, String?) -> Unit, onLog: () -> Unit, onAddIg: () -> Unit, modifier: Modifier = Modifier,
) {
    // Instagram with no username yet is not greyed out: it asks for one.
    val items = channelButtons(person, number).map { (ch, icon, ok) -> Triple(ch, icon, ok || ch == Channel.INSTAGRAM) }
    val go = rememberIgChooser(person, onGo)
    HorizontalFloatingToolbar(
        expanded = true,
        scrollBehavior = scrollBehavior,
        floatingActionButton = {
            FloatingToolbarDefaults.VibrantFloatingActionButton(onClick = onLog, containerColor = MaterialTheme.colorScheme.primaryContainer) {
                Icon(Icons.Default.Edit, contentDescription = "Log contact")
            }
        },
        colors = FloatingToolbarDefaults.standardFloatingToolbarColors(),
        modifier = modifier,
    ) {
        items.forEachIndexed { i, (channel, icon, enabled) ->
            val noIg = channel == Channel.INSTAGRAM && person.igUsernames.isEmpty()
            val label = if (noIg) "Add ${firstName(person.name)}'s Instagram" else "${channel.label} ${firstName(person.name)}"
            val tap = { if (noIg) onAddIg() else go(channel) }
            if (i == 0) FilledIconButton(onClick = tap, enabled = enabled, shapes = IconButtonDefaults.shapes()) {
                Icon(icon, contentDescription = label)
            } else IconButton(onClick = tap, enabled = enabled, shapes = IconButtonDefaults.shapes()) {
                Icon(icon, contentDescription = label)
            }
        }
    }
}

// ---- Contact detail ----

@Composable
fun ContactScreen(vm: AppViewModel, id: Long, from: String? = null) {
    val ctx = LocalContext.current
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val allPhones by vm.phones.collectAsState()
    val now by vm.now.collectAsState()
    val history by remember(id) { vm.dao.history(id) }.collectAsState(emptyList())
    val person = people.firstOrNull { it.id == id }
    var tierDialog by remember { mutableStateOf(false) }
    var cadenceDialog by remember { mutableStateOf(false) }
    val scroll = vm.contactScroll(id)
    val density = androidx.compose.ui.platform.LocalDensity.current
    // The name moves up into the bar as the big header scrolls away.
    val headerPx = with(density) { 72.dp.toPx() }

    SubScreen(vm, person?.name ?: "Contact", small = true, titleAlpha = { (scroll.value / headerPx).coerceIn(0f, 1f) }, actions = {
        if (person?.lookupKey != null) {
            IconButton(shapes = IconButtonDefaults.shapes(), onClick = {
                val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_LOOKUP_URI, person.lookupKey)
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open in Contacts") }
        }
    }) { pad ->
        if (person == null) {
            Box(Modifier.padding(pad))
            return@SubScreen
        }
        val tier = tiers.firstOrNull { it.id == person.tierId }
        val phones = allPhones.filter { it.personId == id }
        val number = phones.firstOrNull()?.number
        var nextTime by remember(id) { mutableStateOf(person.nextTime) }
        var note by remember(id) { mutableStateOf(person.note) }
        var ig by remember(id) { mutableStateOf("") }
        var addingIg by remember(id) { mutableStateOf(false) }
        val late = daysLate(person, tier, now)

        // Call, SMS, WhatsApp and Instagram float at the bottom with Log contact attached; the bar tucks away
        // while you scroll down the page and comes back when you scroll up.
        val toolbarScroll = FloatingToolbarDefaults.exitAlwaysScrollBehavior(exitDirection = FloatingToolbarExitDirection.Bottom)
        Box(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .nestedScroll(toolbarScroll),
        ) {
        Column(
            Modifier
                .imePadding()
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp)
                .padding(bottom = 96.dp),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(person.name, tier?.color, 104.dp, photo = person.photoUri, modifier = Modifier.sharedAvatar(from))
                Spacer(Modifier.height(10.dp))
                Text(person.name, style = MaterialTheme.typography.headlineMediumEmphasized, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                if (person.nickname.isNotBlank()) Text(
                    "“${person.nickname}”", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(onClick = { tierDialog = true }, shape = RoundedCornerShape(Corner.sm)) { TierChip(tier) }
                    if (late != 0) LateChip(late, cadenceDays(person, tier), tier?.color)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    contactedLine(person, now),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // What you can do for them, right under who they are: plan, a reminder to yourself, or a reply you owe.
            Spacer(Modifier.height(16.dp))
            ContactPlanRow(vm, person)

            PlansSection(vm, person, now)
            NudgesSection(vm, person, now)

            SectionTitle("Next time")
            OutlinedTextField(
                value = nextTime, onValueChange = { v -> nextTime = v; vm.edit(id) { it.copy(nextTime = v) } },
                placeholder = { Text("Something to bring up") }, keyboardOptions = SentenceKeyboard,
                modifier = Modifier.fillMaxWidth().keepAboveKeyboard(), shape = RoundedCornerShape(Corner.lg),
            )
            SectionTitle("Notes")
            // A card with the start of the note; tap it to write in the full field.
            var writing by remember(id) { mutableStateOf(false) }
            if (!writing) SegRow(
                index = 0, count = 1, onClick = { writing = true }, headline = "Private notes",
                supporting = note.ifBlank { "Tap to add a note" }, supportingLines = 3,
                trailing = { Icon(Icons.Default.Edit, contentDescription = "Edit notes") },
            ) else {
                val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                OutlinedTextField(
                    value = note, onValueChange = { v -> note = v; vm.edit(id) { it.copy(note = v) } },
                    placeholder = { Text("Private notes") }, minLines = 2, keyboardOptions = SentenceKeyboard,
                    modifier = Modifier.fillMaxWidth().keepAboveKeyboard().focusRequester(focus), shape = RoundedCornerShape(Corner.lg),
                )
            }

            SectionTitle("Keep in touch")
            val own = person.cadenceDays
            SegRow(
                index = 0, count = 2, onClick = { cadenceDialog = true }, headline = "Contact every",
                supporting = when {
                    own == null -> if (tier != null) "${cadenceLabel(tier.cadenceDays)} · same as ${tier.name}" else "No reminders · not in a tier"
                    own == 0 -> "Never, just for ${firstName(person.name)}"
                    own == CADENCE_AUTO -> person.rhythmDays?.let { "Your usual rhythm · reminds after ${autoCadence(it)} days" }
                        ?: "Your usual rhythm · too little history yet, so ${tier?.let { t -> "same as ${t.name}" } ?: "no reminders"}"
                    else -> "${cadenceLabel(own)} · just for ${firstName(person.name)}"
                } + (person.rhythmDays?.let { "\nYou usually talk every ${if (it == 1) "day" else "$it days"}" } ?: ""),
                trailing = { TextButton(onClick = { cadenceDialog = true }, shapes = ButtonDefaults.shapes()) { Text("Change") } },
            )
            val paused = now < person.pausedUntil
            SegRow(
                index = 1, count = 2, headline = if (paused) "Paused" else "Pause reminders",
                supporting = if (paused) "No reach-out reminder for ${age(now - (person.pausedUntil - now), now)} more" else "For when they are away or you need a break",
                trailing = {
                    if (paused) TextButton(shapes = ButtonDefaults.shapes(), onClick = { vm.edit(id) { it.copy(pausedUntil = 0) } }) { Text("Resume") }
                    else Box {
                        var menu by remember { mutableStateOf(false) }
                        TextButton(shapes = ButtonDefaults.shapes(), onClick = { menu = true }) { Text("Pause") }
                        MorphMenu(menu, { menu = false }) {
                            listOf("1 week" to 7, "1 month" to 30, "3 months" to 90).forEach { (label, days) ->
                                MenuItem(text = { Text(label) }, onClick = {
                                    menu = false
                                    vm.edit(id) { it.copy(pausedUntil = System.currentTimeMillis() + days * DAY_MS) }
                                })
                            }
                        }
                    }
                },
            )

            SectionTitle("Contact details")
            val dates = upcomingDates(person, now)
            val detailRows = phones.size + dates.size + 1
            phones.forEachIndexed { i, ph ->
                SegRow(index = i, count = detailRows, headline = formatPhone(ctx, ph.number), supporting = ph.label.ifBlank { "Phone" })
            }
            dates.forEachIndexed { i, u ->
                SegRow(index = phones.size + i, count = detailRows, headline = birthdayText(u.entry.date), supporting = dateRowText(u))
            }
            // Instagram: one chip per account. Adding one is a button until you tap it, so an empty field takes no room.
            val handles = person.igUsernames
            SegRow(
                index = detailRows - 1, count = detailRows, headline = "Instagram",
                supporting = if (handles.isEmpty()) "Add a username to open the chat from here" else null,
                trailing = if (addingIg) null else ({
                    TextButton(shapes = ButtonDefaults.shapes(), onClick = { addingIg = true }) { Text(if (handles.isEmpty()) "Add" else "Add another") }
                }),
                below = if (handles.isEmpty() && !addingIg) null else ({
                    if (handles.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp),
                    ) {
                        handles.forEach { h ->
                            InputChip(
                                selected = false, onClick = {},
                                label = { Text("@$h") },
                                leadingIcon = { Icon(androidx.compose.ui.res.painterResource(dev.pcrm.R.drawable.ic_ch_instagram), contentDescription = null, modifier = Modifier.size(18.dp)) },
                                trailingIcon = {
                                    IconButton(shapes = IconButtonDefaults.shapes(), onClick = { vm.edit(id) { it.withIgUsernames(it.igUsernames - h) } }, modifier = Modifier.size(24.dp)) {
                                        Icon(Icons.Default.Close, contentDescription = "Remove @$h", modifier = Modifier.size(16.dp))
                                    }
                                },
                            )
                        }
                    }
                    if (addingIg) {
                        val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                        // Also opened from the Instagram button at the bottom: the field follows the keyboard up.
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        fun add() {
                            val new = igHandles(ig)
                            if (new.isNotEmpty()) vm.edit(id) { it.withIgUsernames(it.igUsernames + new) }
                            ig = ""
                            addingIg = false
                        }
                        OutlinedTextField(
                            value = ig, onValueChange = { ig = it.trim().removePrefix("@") },
                            prefix = { Text("@") }, singleLine = true, placeholder = { Text("username") },
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done, autoCorrectEnabled = false),
                            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { add() }),
                            trailingIcon = {
                                Row {
                                    IconButton(shapes = IconButtonDefaults.shapes(), onClick = { ig = ""; addingIg = false }) { Icon(Icons.Default.Close, contentDescription = "Cancel") }
                                    IconButton(shapes = IconButtonDefaults.shapes(), onClick = { add() }, enabled = ig.isNotBlank()) { Icon(Icons.Default.Check, contentDescription = "Add") }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp)
                                .keepAboveKeyboard()
                                .focusRequester(focus),
                        )
                    }
                }),
            )

            SectionTitle("History")
            if (history.isEmpty()) Text("No interactions recorded yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp))
            // The newest few, as on the desktop; the rest fold away behind a button.
            var allHistory by remember(id) { mutableStateOf(false) }
            // A run of messages on one app, each within 30 minutes of the next, is one entry.
            val grouped = remember(history) { bursts(history, { it.at }) { h -> h.channel.takeIf { groupsAsMessages(h.channel, h.source) } } }
            val shownHistory = if (allHistory) grouped else grouped.take(HISTORY_SHOWN)
            shownHistory.forEachIndexed { i, b ->
                val h = b.first()
                val what = when {
                    h.source == Source.TAP -> "Opened chat"
                    h.source == Source.MANUAL && h.direction == Direction.IN -> "To reply, added by you"
                    h.source == Source.MANUAL -> "Logged by you"
                    h.direction == Direction.OUT -> "Outgoing"
                    h.direction == Direction.IN -> "Incoming"
                    else -> "Missed"
                }
                val span = clockSpan(b.last().at, h.at)
                // The channel's mark and the arrow say what it was, as in Recent; the line itself is when.
                SegRow(
                    index = i, count = shownHistory.size,
                    leading = {
                        IconBadge { ChannelIcon(h.channel, Modifier.size(20.dp)) }
                    },
                    headline = "${dayLabel(b.last().at, now)} $span",
                    supportingLead = { DirectionIcon(if (b.any { it.direction == Direction.OUT }) Direction.OUT else h.direction) },
                    supporting = burstLabel(b.map { it.direction }, what),
                    trailing = {
                        // Entries you created (opening a chat, logging by hand) can be removed; phone records cannot.
                        if (h.source == Source.TAP || h.source == Source.MANUAL) {
                            IconButton(onClick = { vm.deleteInteraction(h.id) }, shapes = IconButtonDefaults.shapes()) {
                                Icon(Icons.Default.Close, contentDescription = "Remove this ${h.channel.label} entry")
                            }
                        }
                    },
                )
            }
            if (grouped.size > HISTORY_SHOWN) TextButton(shapes = ButtonDefaults.shapes(), onClick = { allHistory = !allHistory }) {
                Icon(if (allHistory) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(if (allHistory) "Show fewer" else "Show ${grouped.size - HISTORY_SHOWN} older")
            }
        }
            ContactToolbar(
                person, number, scrollBehavior = toolbarScroll,
                onGo = { ch, ig -> vm.contactVia(ctx, person, ch, number, ig) },
                onLog = { vm.logTarget = LogTarget(id) },
                onAddIg = { addingIg = true },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp),
            )
        }
        if (tierDialog) {
            TierPickerDialog(tiers, person.tierId, onPick = { t ->
                tierDialog = false
                vm.setTier(person, t)
            }, onDismiss = { tierDialog = false })
        }
        if (cadenceDialog) {
            val tierText = if (tier != null) "Same as ${tier.name} (${cadenceLabel(tier.cadenceDays).lowercase()})" else "No reminders"
            AlertDialog(
                onDismissRequest = { cadenceDialog = false },
                title = { Text("Contact ${firstName(person.name)} every") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        (listOf<Int?>(null, CADENCE_AUTO) + personCadences).forEach { days ->
                            Surface(onClick = {
                                cadenceDialog = false
                                vm.edit(id) { it.copy(cadenceDays = days) }
                            }, color = androidx.compose.ui.graphics.Color.Transparent, shape = RoundedCornerShape(Corner.md)) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(selected = person.cadenceDays == days, onClick = null)
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        when (days) {
                                            null -> tierText
                                            0 -> "Never remind me about them"
                                            CADENCE_AUTO -> person.rhythmDays?.let { "Our usual rhythm (about every ${if (it == 1) "day" else "$it days"})" }
                                                ?: "Our usual rhythm (once there is enough history)"
                                            else -> cadenceLabel(days)
                                        }
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { cadenceDialog = false }) { Text("Close") } },
            )
        }
    }
}

/** Per-person cadences on offer; 0 is "off". */
private val personCadences = listOf(1, 3, 7, 14, 30, 60, 90, 180, 365, 0)

/** The small sheet a notification opens after a call: what to bring up next time, and notes. */
@Composable
fun NoteSheet(vm: AppViewModel, personId: Long, onClose: () -> Unit) {
    val people by vm.people.collectAsState()
    val person = people.firstOrNull { it.id == personId }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (person == null) return@Column
            var nextTime by remember(personId) { mutableStateOf(person.nextTime) }
            var note by remember(personId) { mutableStateOf(person.note) }
            Text(person.name, style = MaterialTheme.typography.headlineSmallEmphasized)
            OutlinedTextField(
                value = nextTime, onValueChange = { v -> nextTime = v; vm.edit(personId) { it.copy(nextTime = v) } },
                label = { Text("Next time") }, placeholder = { Text("Something to bring up") },
                keyboardOptions = SentenceKeyboard, modifier = Modifier.fillMaxWidth().keepAboveKeyboard(), shape = RoundedCornerShape(Corner.lg),
            )
            OutlinedTextField(
                value = note, onValueChange = { v -> note = v; vm.edit(personId) { it.copy(note = v) } },
                label = { Text("Notes") }, minLines = 3, keyboardOptions = SentenceKeyboard, modifier = Modifier.fillMaxWidth().keepAboveKeyboard(), shape = RoundedCornerShape(Corner.lg),
            )
            Text("Saved as you type.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onClose, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Done") }
        }
    }
}

// ---- Log sheet ----

private val logChannels = listOf(Channel.CALL, Channel.SMS, Channel.WHATSAPP, Channel.INSTAGRAM, Channel.IN_PERSON, Channel.OTHER)

/**
 * The "I contacted someone" sheet. In the app it sits over the current screen; from a widget
 * ([quick]) it opens over the home screen and also offers to start the contact right there.
 */
@Composable
fun LogSheet(vm: AppViewModel, target: LogTarget, quick: Boolean = false, onClose: () -> Unit = { vm.logTarget = null }) {
    val ctx = LocalContext.current
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val allPhones by vm.phones.collectAsState()
    val now by vm.now.collectAsState()
    val undo by vm.undo.collectAsState()
    val latest by vm.latest.collectAsState()
    var personId by remember(target) { mutableStateOf(target.personId) }
    var channel by remember(target) { mutableIntStateOf(logChannels.indexOf(target.channel ?: if (target.toReply) Channel.SMS else Channel.CALL).coerceAtLeast(0)) }
    var whenIdx by remember(target) { mutableIntStateOf(0) }
    var pickedDay by remember(target) { mutableStateOf<java.time.LocalDate?>(null) }
    var pickingDay by remember { mutableStateOf(false) }
    // 0 = "I contacted them", 1 = "I need to reply": they wrote and it is your turn.
    var mode by remember(target) { mutableIntStateOf(if (target.toReply) 1 else 0) }
    var logged by remember { mutableStateOf(false) }
    val person = people.firstOrNull { it.id == personId }

    // From a widget there is no screen behind the sheet to show Undo on, so the sheet shows it itself.
    if (logged) {
        LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(4500)
            onClose()
        }
    }

    // Who: the same picker as Remind me and Plan with. A phrase such as "called Hana yesterday" is offered as one tap.
    if (person == null && !logged) {
        PersonPickerDialog(
            if (mode == 1) "Who do you need to reply to?" else "Who did you contact?", people, tiers,
            onPick = { personId = it.id }, onDismiss = onClose, hint = "Name, or \"called Hana yesterday\"", waiting = vm.waitingIds(),
        ) { q ->
            val phrase = remember(q, people) { parseQuickLog(q, people, System.currentTimeMillis()) }
            phrase?.people?.forEachIndexed { i, p ->
                val what = when (phrase.mode) {
                    QuickMode.LOG -> "Log ${phrase.channel.label.lowercase()} · ${if (now - phrase.at < 60_000) "just now" else planWhen(phrase.at, now)}"
                    QuickMode.REPLY -> "Remind me to reply · ${phrase.channel.label}"
                    QuickMode.PLAN -> "Plan a ${phrase.planKind.label.lowercase()} · ${planWhen(phrase.at, now)}"
                }
                val act = {
                    mode = if (phrase.mode == QuickMode.REPLY) 1 else 0
                    vm.quickLog(phrase, p)
                    if (quick && phrase.mode != QuickMode.PLAN) logged = true else onClose()
                }
                if (i == 0) Button(shapes = ButtonDefaults.shapes(), onClick = act, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(p.name, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(what, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                } else FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = act, modifier = Modifier.fillMaxWidth()) { Text("…or ${p.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            phrase != null && phrase.people.isNotEmpty()
        }
        return
    }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        // How → done: each step slides in over the last and the sheet grows or shrinks to fit.
        val step = if (logged) 2 else 1
        val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.unit.IntSize>()
        val slide = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.unit.IntOffset>()
        val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
        val fadeFast = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
        androidx.compose.animation.AnimatedContent(
            step,
            transitionSpec = {
                val dir = if (targetState > initialState) 1 else -1
                (androidx.compose.animation.slideInHorizontally(slide) { it / 6 * dir } + androidx.compose.animation.fadeIn(fade)) togetherWith
                    (androidx.compose.animation.slideOutHorizontally(slide) { -it / 6 * dir } + androidx.compose.animation.fadeOut(fadeFast)) using
                    androidx.compose.animation.SizeTransform(clip = false) { _, _ -> spatial }
            },
            label = "logStep",
            modifier = Modifier.imePadding(),
        ) { s ->
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (s == 2) {
                val token = undo
                Text(token?.message ?: "Logged", style = MaterialTheme.typography.headlineSmallEmphasized)
                if (token != null) {
                    Text(if (mode == 1) "They are under Text back until you contact them." else "They moved to the end of their queue.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { vm.performUndo(token); onClose() }, modifier = Modifier.weight(1f)) { Text("Undo") }
                        Button(shapes = ButtonDefaults.shapes(), onClick = onClose, modifier = Modifier.weight(1f)) { Text("Close") }
                    }
                }
            } else {
                val person = person ?: return@AnimatedContent
                val tier = tiers.firstOrNull { it.id == person.tierId }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(person.name, tier?.color, 52.dp, photo = person.photoUri)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(person.name, style = MaterialTheme.typography.headlineSmallEmphasized)
                        Text(
                            "${tier?.name ?: "No tier"} · ${contactedLine(person, now, lower = true)}",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (quick) {
                    val number = allPhones.firstOrNull { it.personId == person.id }?.number
                    Text("Contact now", style = MaterialTheme.typography.titleMedium)
                    ContactActions(person, number, height = 56.dp) { ch, ig -> vm.contactVia(ctx, person, ch, number, ig); onClose() }
                    Text(
                        "Opening WhatsApp or Instagram is logged straight away. Calls and Messages are logged once the phone records them.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Connected(listOf("I contacted them", "I need to reply"), mode, { mode = it })
                Text(if (mode == 1) "Where they wrote" else if (quick) "Already contacted? How" else "How", style = MaterialTheme.typography.titleMedium)
                Connected(logChannels.take(3).map { it.label }, if (channel < 3) channel else -1, { channel = it })
                Connected(logChannels.drop(3).map { it.label }, if (channel >= 3) channel - 3 else -1, { channel = it + 3 })
                if (mode == 0) {
                    Text("When", style = MaterialTheme.typography.titleMedium)
                    // A day picked from the calendar is logged at noon that day; today is logged as now.
                    val picked = pickedDay?.let { dayLabel(noon(it), System.currentTimeMillis()) }
                    Connected(listOf("Just now", "Earlier today"), if (whenIdx < 2) whenIdx else -1, { whenIdx = it })
                    Connected(listOf("Yesterday", picked ?: "Pick a date…"), if (whenIdx >= 2) whenIdx - 2 else -1, {
                        if (it == 1) pickingDay = true else whenIdx = 2
                    })
                }
                if (pickingDay) {
                    val today = java.time.LocalDate.now()
                    DayPickerDialog(
                        initial = pickedDay ?: today.minusDays(2), allowed = { !it.isAfter(today) }, title = "When did you contact them?",
                        onPick = { pickedDay = it; whenIdx = 3 }, onDismiss = { pickingDay = false },
                    )
                }
                // Last, once you have said what happened: anything to bring up next time.
                var next by remember(person.id) { mutableStateOf(person.nextTime) }
                OutlinedTextField(
                    value = next, onValueChange = { v -> next = v; vm.edit(person.id) { it.copy(nextTime = v) } },
                    label = { Text("Next time") }, placeholder = { Text("Something to bring up, or a note to yourself") },
                    keyboardOptions = SentenceKeyboard, modifier = Modifier.fillMaxWidth().keepAboveKeyboard(), shape = RoundedCornerShape(Corner.lg), maxLines = 3,
                )
                Button(shapes = ButtonDefaults.shapes(),
                    onClick = {
                        val t = System.currentTimeMillis()
                        val day = pickedDay
                        val guess = when {
                            whenIdx == 0 -> t
                            whenIdx == 1 -> t - 3 * 60 * 60 * 1000
                            whenIdx == 2 -> t - DAY_MS
                            day == null || day == java.time.LocalDate.now() -> t
                            else -> minOf(t, noon(day))
                        }
                        // The time above is only a guess within that day. If they called or wrote later that same day,
                        // you are logging your answer to it, so their call or text back is cleared too.
                        val zone = java.time.ZoneId.systemDefault()
                        val dayOf = java.time.Instant.ofEpochMilli(guess).atZone(zone).toLocalDate()
                        val dayEnd = minOf(t, dayOf.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
                        val l = latest[person.id]
                        fun inDay(at: Long?) = at != null && at in guess until dayEnd
                        val answers = listOfNotNull(
                            dev.pcrm.data.PendingKind.CALL_BACK.takeIf { inDay(l?.lastMissed) },
                            dev.pcrm.data.PendingKind.TEXT_BACK.takeIf { inDay(l?.lastTextIn) },
                        )
                        if (mode == 1) vm.logContact(person.id, logChannels[channel], t, direction = Direction.IN)
                        else vm.logContact(person.id, logChannels[channel], guess, done = target.done, answers = answers)
                        if (quick) logged = true else onClose()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                ) { Text(if (mode == 1) "Remind me to reply" else "Log contact") }
                Row {
                    TextButton(shapes = ButtonDefaults.shapes(), onClick = onClose, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    if (quick) {
                        TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                            ctx.startActivity(
                                dev.pcrm.MainActivity.openIntent(ctx, personId = person.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                            onClose()
                        }, modifier = Modifier.weight(1f)) { Text("Open contact page") }
                    }
                }
            }
        }
        }
    }
}

/** History entries shown on a contact before "Show older"; the desktop shows as many. */
private const val HISTORY_SHOWN = 5

// ---- Match accounts ----

@Composable
fun MatchScreen(vm: AppViewModel) {
    val accounts by vm.accounts.collectAsState()
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val now by vm.now.collectAsState()
    var picking by remember { mutableStateOf<Account?>(null) }
    val names = remember(people) { people.associate { it.id to it.name } }
    val toMatch = accounts.filter { it.personId == null && !it.isGroup && !it.ignored }
    val groups = accounts.filter { it.isGroup }
    val linked = accounts.filter { it.personId != null }
    val ignored = accounts.filter { it.ignored && !it.isGroup && it.personId == null }

    SubScreen(vm, "Match accounts") { pad ->
        LazyColumn(Modifier.padding(pad).consumeWindowInsets(pad).imePadding(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            if (accounts.isEmpty()) {
                item {
                    EmptyState(
                        Icons.Default.Search, "No senders yet",
                        "WhatsApp and Instagram senders appear here once notification access is on and a message arrives.",
                    )
                }
            }
            if (toMatch.isNotEmpty()) item { SectionTitle("To match · ${toMatch.size}") }
            itemsIndexed(toMatch, key = { _, a -> a.id }) { i, a ->
                // Rule-based suggestions: contacts whose name looks like this one ("hana.k" finds Hana Kim).
                val suggestions = remember(a.displayName, people) { nameMatches(a.displayName, people, max = 2) }
                SegRow(
                    index = i, count = toMatch.size, modifier = Modifier.animateItem(),
                    leading = { Avatar(a.displayName, null) },
                    headline = a.displayName,
                    supporting = "${a.channel.label} · ${a.count} ${if (a.count == 1) "message" else "messages"} · ${age(a.lastAt, now)} ago",
                    below = {
                        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            suggestions.forEachIndexed { n, sp ->
                                val label = "Link to ${sp.name}"
                                if (n == 0) Button(shapes = ButtonDefaults.shapes(), onClick = { vm.link(a.id, sp.id) }, modifier = Modifier.fillMaxWidth()) {
                                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                } else FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { vm.link(a.id, sp.id) }, modifier = Modifier.fillMaxWidth()) {
                                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { picking = a }, contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.weight(1.2f)) { Text("Choose person", maxLines = 1) }
                                OutlinedButton(shapes = ButtonDefaults.shapes(), onClick = { vm.flagAccount(a.id, isGroup = true, ignored = false) }, contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.weight(1f)) { Text("It's a group", maxLines = 1) }
                                OutlinedButton(shapes = ButtonDefaults.shapes(), onClick = { vm.flagAccount(a.id, isGroup = false, ignored = true) }, contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.weight(0.8f)) { Text("Ignore", maxLines = 1) }
                            }
                        }
                    },
                )
            }
            if (groups.isNotEmpty()) item { SectionTitle("Group chats · ignored") }
            itemsIndexed(groups, key = { _, a -> a.id }) { i, a ->
                SegRow(
                    index = i, count = groups.size, headline = a.displayName, supporting = "${a.channel.label} group",
                    leading = { IconBadge { ChannelIcon(a.channel, Modifier.size(20.dp)) } },
                    trailing = { TextButton(onClick = { vm.flagAccount(a.id, isGroup = false, ignored = false) }, shapes = ButtonDefaults.shapes()) { Text("Not a group") } },
                )
            }
            if (linked.isNotEmpty()) item { SectionTitle("Linked") }
            itemsIndexed(linked, key = { _, a -> a.id }) { i, a ->
                SegRow(
                    index = i, count = linked.size, headline = a.displayName,
                    supporting = "${a.channel.label} → ${names[a.personId] ?: "?"}",
                    leading = { IconBadge { ChannelIcon(a.channel, Modifier.size(20.dp)) } },
                    trailing = { TextButton(onClick = { vm.link(a.id, null) }, shapes = ButtonDefaults.shapes()) { Text("Unlink") } },
                )
            }
            if (ignored.isNotEmpty()) item { SectionTitle("Ignored") }
            itemsIndexed(ignored, key = { _, a -> a.id }) { i, a ->
                SegRow(
                    index = i, count = ignored.size, headline = a.displayName, supporting = a.channel.label,
                    leading = { IconBadge { ChannelIcon(a.channel, Modifier.size(20.dp)) } },
                    trailing = { TextButton(onClick = { vm.flagAccount(a.id, isGroup = false, ignored = false) }, shapes = ButtonDefaults.shapes()) { Text("Restore") } },
                )
            }
        }
    }
    picking?.let { a ->
        PersonPickerDialog("Link ${a.displayName}", people, tiers, onPick = { p ->
            vm.link(a.id, p.id)
            picking = null
        }, onDismiss = { picking = null })
    }
}

/** Opened from a "Who is this?" notification: pick the contact this WhatsApp or Instagram sender is. */
@Composable
fun MatchAskDialog(vm: AppViewModel, accountId: Long, onClose: () -> Unit) {
    val accounts by vm.accounts.collectAsState()
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val a = accounts.firstOrNull { it.id == accountId } ?: return
    PersonPickerDialog("Who is ${a.displayName}?", people, tiers, waiting = vm.waitingIds(), onPick = { p ->
        vm.link(a.id, p.id)
        onClose()
    }, onDismiss = onClose)
}

// ---- Tier editor ----

/** Tier cadences on offer, in days; 0 is "off". Anything else is set with Custom. */
private val cadences = listOf(1, 2, 3, 7, 14, 30, 60, 90, 180, 365, 0)
private val cadenceShort = listOf("Daily", "2 days", "3 days", "Weekly", "2 weeks", "Monthly", "2 months", "3 months", "6 months", "Yearly", "Off")

/** Chips for the tier cadence, with Custom for any number of days. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CadencePicker(days: Int, onPick: (Int) -> Unit) {
    var custom by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        cadences.forEachIndexed { i, d ->
            FilterChip(
                selected = d == days, onClick = { onPick(d) }, label = { Text(cadenceShort[i]) },
                leadingIcon = if (d == days) ({ Icon(Icons.Default.Check, contentDescription = null, Modifier.size(18.dp)) }) else null,
            )
        }
        val other = days !in cadences
        FilterChip(
            selected = other, onClick = { custom = true },
            label = { Text(if (other) "Every $days days" else "Custom…") },
            leadingIcon = if (other) ({ Icon(Icons.Default.Check, contentDescription = null, Modifier.size(18.dp)) }) else null,
        )
    }
    if (custom) {
        // The current value starts selected, so typing replaces it.
        val start = if (days > 0) days.toString() else ""
        var field by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(start, androidx.compose.ui.text.TextRange(0, start.length))) }
        val text = field.text
        val n = text.toIntOrNull()?.takeIf { it in 1..999 }
        val focus = remember { androidx.compose.ui.focus.FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        AlertDialog(
            onDismissRequest = { custom = false },
            title = { Text("Contact every") },
            text = {
                OutlinedTextField(
                    value = field, onValueChange = { v -> field = v.copy(text = v.text.filter(Char::isDigit).take(3)) },
                    label = { Text("Days") }, singleLine = true, isError = text.isNotEmpty() && n == null,
                    suffix = { Text(if (n == 1) "day" else "days") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    shape = RoundedCornerShape(Corner.lg), modifier = Modifier.focusRequester(focus),
                )
            },
            confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), enabled = n != null, onClick = { custom = false; n?.let(onPick) }) { Text("Set") } },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { custom = false }) { Text("Cancel") } },
        )
    }
}

/** The theme's five colours, twelve more, and Custom for any hue. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TierColorPicker(color: Int, name: String, onPick: (Int) -> Unit) {
    var custom by remember { mutableStateOf(false) }
    val isPreset = color in 0 until TIER_COLOR_COUNT || color in dev.pcrm.data.TIER_PRESETS
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ((0 until TIER_COLOR_COUNT) + dev.pcrm.data.TIER_PRESETS).forEach { c ->
            val (bg, fg) = tierColors(c)
            val picked = color == c
            val corner by androidx.compose.animation.core.animateDpAsState(if (picked) 14.dp else 24.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "corner")
            Surface(
                onClick = { onPick(c) }, color = bg, contentColor = fg,
                shape = RoundedCornerShape(corner), modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (picked) Icon(Icons.Default.Check, contentDescription = "Selected")
                }
            }
        }
        // Custom: a colour wheel, or the colour you picked with a tick.
        val (bg, fg) = tierColors(color)
        Surface(
            onClick = { custom = true }, shape = RoundedCornerShape(if (!isPreset) 14.dp else 24.dp),
            color = if (!isPreset) bg else androidx.compose.ui.graphics.Color.Transparent, contentColor = fg,
            modifier = Modifier.size(48.dp),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .then(if (isPreset) Modifier.background(androidx.compose.ui.graphics.Brush.sweepGradient(hueStops()), CircleShape) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                if (!isPreset) Icon(Icons.Default.Check, contentDescription = "Custom colour, selected")
                else Icon(Icons.Default.Add, contentDescription = "Custom colour", tint = androidx.compose.ui.graphics.Color.White)
            }
        }
    }
    if (custom) {
        val start = if (dev.pcrm.data.isCustomColor(color)) dev.pcrm.data.argbToHsl(color) else Triple(200f, 0.7f, 0.5f)
        var hue by remember { mutableFloatStateOf(start.first) }
        var sat by remember { mutableFloatStateOf(start.second.coerceAtLeast(0.05f)) }
        val value = dev.pcrm.data.hslToArgb(hue, sat, 0.5f)
        val (pbg, pfg) = tierColors(value)
        AlertDialog(
            onDismissRequest = { custom = false },
            title = { Text("Custom colour") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(name, value, 52.dp)
                        Spacer(Modifier.width(12.dp))
                        Surface(color = pbg, contentColor = pfg, shape = RoundedCornerShape(Corner.sm)) {
                            Text(name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                        }
                    }
                    Text("Hue", style = MaterialTheme.typography.labelLarge)
                    // The rainbow is the slider's track, so you see the hue under your thumb.
                    Box(contentAlignment = Alignment.Center) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp)
                                .height(16.dp)
                                .background(androidx.compose.ui.graphics.Brush.horizontalGradient(hueStops()), RoundedCornerShape(Corner.sm))
                        )
                        val clear = androidx.compose.ui.graphics.Color.Transparent
                        Slider(
                            value = hue, onValueChange = { hue = it }, valueRange = 0f..359f,
                            colors = SliderDefaults.colors(
                                activeTrackColor = clear, inactiveTrackColor = clear, activeTickColor = clear, inactiveTickColor = clear,
                                thumbColor = MaterialTheme.colorScheme.onSurface,
                            ),
                        )
                    }
                    Text("Intensity", style = MaterialTheme.typography.labelLarge)
                    Slider(value = sat, onValueChange = { sat = it }, valueRange = 0.05f..1f)
                }
            },
            confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { custom = false; onPick(value) }) { Text("Use colour") } },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { custom = false }) { Text("Cancel") } },
        )
    }
}

private fun hueStops() = (0..6).map { androidx.compose.ui.graphics.Color(dev.pcrm.data.hslToArgb(it * 60f, 0.85f, 0.55f)) }

@Composable
fun TierEditorScreen(vm: AppViewModel, tierId: Long) {
    val tiers by vm.tiers.collectAsState()
    val people by vm.people.collectAsState()
    val now by vm.now.collectAsState()
    val tier = tiers.firstOrNull { it.id == tierId }
    var adding by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // People just added, so their rows can light up once as they slide into the queue.
    val fresh = remember { mutableStateMapOf<Long, Long>() }

    SubScreen(vm, "Edit tier", actions = {
        TextButton(shapes = ButtonDefaults.shapes(), onClick = { confirmDelete = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
    }) { pad ->
        if (tier == null) {
            Box(Modifier.padding(pad))
            return@SubScreen
        }
        var name by remember(tierId) { mutableStateOf(tier.name) }
        val members = queueOrder(people.filter { it.tierId == tierId }, now)
        LazyColumn(Modifier.padding(pad).consumeWindowInsets(pad).imePadding(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            item {
                OutlinedTextField(
                    value = name, onValueChange = { name = it; if (it.isNotBlank()) vm.save(tier.copy(name = it.trim())) },
                    label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Corner.lg),
                )
                SectionTitle("Contact every")
                CadencePicker(tier.cadenceDays) { vm.save(tier.copy(cadenceDays = it)) }
                SectionTitle("Colour")
                TierColorPicker(tier.color, tier.name) { vm.save(tier.copy(color = it)) }
                SectionTitle("Queue · ${members.size}")
                // At the top, so it is one tap away however long the queue is.
                FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { adding = true }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add people")
                }
            }
            itemsIndexed(members, key = { _, p -> p.id }) { i, p ->
                val glow = remember { androidx.compose.animation.core.Animatable(0f) }
                val stamp = fresh[p.id]
                LaunchedEffect(stamp, adding) {
                    // Played once the picker closes, so the flash is seen rather than hidden behind the dialog.
                    if (stamp != null && !adding) {
                        glow.snapTo(1f)
                        glow.animateTo(0f, androidx.compose.animation.core.tween(1400, delayMillis = 250))
                        fresh.remove(p.id)
                    }
                }
                SegRow(
                    index = i, count = members.size,
                    modifier = Modifier.animateItem(),
                    color = androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.primaryContainer, glow.value),
                    onClick = { vm.open(Screen.Contact(p.id)) },
                    leading = { Avatar(p.name, tier.color, photo = p.photoUri) },
                    headline = p.name,
                    supporting = contactedLine(p, now),
                    trailing = {
                        IconButton(shapes = IconButtonDefaults.shapes(), onClick = { vm.setTier(p, null) }) {
                            Icon(Icons.Default.Close, contentDescription = "Remove ${p.name} from tier")
                        }
                    },
                )
            }
        }
        if (adding) {
            PersonPickerDialog("Add to ${tier.name}", people.filter { it.tierId != tierId }, tiers, onPick = { p ->
                fresh[p.id] = System.nanoTime()
                vm.setTier(p, tierId)
            }, onDismiss = { adding = false }, many = true)
        }
        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text("Delete ${tier.name}?") },
                text = { Text("Its ${members.size} people stay in the app without a tier.") },
                confirmButton = {
                    TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                        confirmDelete = false
                        vm.back()
                        vm.delete(tier)
                    }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { confirmDelete = false }) { Text("Cancel") } },
            )
        }
    }
}

// ---- People without a tier ----

/** Sorting people into tiers: one tap on a tier, or Skip for someone you do not want to keep up with. */
@Composable
fun AssignScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val people by vm.people.collectAsState()
    val tiers by vm.tiers.collectAsState()
    val latest by vm.latest.collectAsState()
    val now by vm.now.collectAsState()
    var q by remember { mutableStateOf("") }
    var showSkipped by remember { mutableStateOf(false) }
    // Whoever you were in touch with most recently comes first: they are the ones worth sorting.
    fun activity(p: Person): Long = latest[p.id]?.let { maxOf(it.lastOut ?: 0, it.lastAnsweredCall ?: 0, it.lastMissed ?: 0, it.lastTextIn ?: 0) } ?: 0
    val matches = people.filter { it.tierId == null && dev.pcrm.data.nameHit(it, q) }
    val shown = remember(matches, latest) { matches.filter { !it.skipped }.sortedWith(compareByDescending<Person> { activity(it) }.thenBy { it.name.lowercase() }) }
    val skipped = matches.filter { it.skipped }
    // How often you are in touch with each person, worked out again whenever new calls or messages arrive.
    val gaps by produceState(emptyMap<Long, Int>(), latest) { value = runCatching { vm.repo.touchGaps() }.getOrDefault(emptyMap()) }

    SubScreen(vm, "Sort into tiers") { pad ->
        LazyColumn(Modifier.padding(pad).consumeWindowInsets(pad).imePadding(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            item {
                SearchPill(q, { q = it }, "Search people", Modifier.fillMaxWidth().padding(bottom = 12.dp))
                if (shown.isEmpty()) EmptyState(
                    if (q.isBlank()) Icons.Default.Check else Icons.Default.Search,
                    if (q.isBlank()) "Everyone is sorted" else "No one matches",
                    if (q.isBlank()) "Everyone has a tier or has been skipped." else "Try part of a name or a nickname.",
                    shape = if (q.isBlank()) MaterialShapes.Sunny else MaterialShapes.Clover4Leaf,
                )
            }
            itemsIndexed(shown, key = { _, p -> p.id }) { i, p ->
                val last = activity(p)
                val gap = gaps[p.id]
                val suggested = suggestTier(gap, tiers)
                // What swiping each way does is set in Settings: by default right takes the suggested tier, left skips.
                fun swipe(a: dev.pcrm.SwipeAction, tierUid: String): Swipe? {
                    val picked = tiers.firstOrNull { it.uid == tierUid }
                    val t = when (a) { dev.pcrm.SwipeAction.SUGGESTED -> suggested; dev.pcrm.SwipeAction.TIER -> picked; else -> null }
                    return swipeOn(vm, ctx, a, SwipeTarget(p.id, p, sorting = true, suggested = suggested, picked = picked), label = t?.name ?: a.short)
                }
                val (r, l) = vm.swipes(dev.pcrm.SwipeSpot.SORT)
                SwipeRow(i, shown.size, start = swipe(r, vm.settings.sortTier.first.value), end = swipe(l, vm.settings.sortTier.second.value), modifier = Modifier.animateItem(), distance = vm.settings.swipeDistance.value.fraction, id = p.id) { SegRow(
                    index = i, count = shown.size, onClick = { vm.open(Screen.Contact(p.id)) },
                    leading = { Avatar(p.name, null, photo = p.photoUri) }, headline = p.name,
                    supporting = (if (last > 0) "In touch ${age(last, now)} ago" else "No calls or messages seen") +
                        (if (gap != null) " · about every ${if (gap == 1) "day" else "$gap days"}" else "") + (suggested?.let { " · suggests ${it.name}" } ?: ""),
                    below = {
                        // The pills run edge to edge of the card and fade out where more are hidden, instead of
                        // being cut off by the row's padding.
                        val scroll = rememberScrollState()
                        Row(
                            Modifier
                                .padding(top = 6.dp)
                                .bleed(14.dp)
                                .edgeFade(scroll, 24.dp)
                                .horizontalScroll(scroll)
                                .padding(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            // Tiers stay in the same order on every row; the suggested one is ticked and outlined in place.
                            tiers.forEach { t ->
                                val (bg, fg) = tierColors(t.color)
                                val isSuggested = t.id == suggested?.id
                                Button(shapes = ButtonDefaults.shapes(),
                                    onClick = { vm.setTier(p, t.id, t.name) },
                                    colors = ButtonDefaults.buttonColors(containerColor = bg, contentColor = fg),
                                    border = if (isSuggested) androidx.compose.foundation.BorderStroke(2.dp, fg) else null,
                                    contentPadding = PaddingValues(horizontal = 14.dp),
                                ) {
                                    if (isSuggested) {
                                        Icon(Icons.Default.Check, contentDescription = "Suggested", modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    Text(t.name, maxLines = 1)
                                }
                            }
                        }
                    },
                ) }
            }
            if (skipped.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(12.dp))
                    SegRow(
                        index = 0, count = if (showSkipped) skipped.size + 1 else 1, onClick = { showSkipped = !showSkipped },
                        headline = "Skipped · ${skipped.size}", supporting = "Not in a tier, no reminders",
                        trailing = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { showSkipped = !showSkipped }) { Text(if (showSkipped) "Hide" else "Show") } },
                    )
                }
                if (showSkipped) itemsIndexed(skipped, key = { _, p -> "s${p.id}" }) { i, p ->
                    SegRow(
                        index = i + 1, count = skipped.size + 1, headline = p.name,
                        trailing = { TextButton(onClick = { vm.skip(p, false) }, shapes = ButtonDefaults.shapes()) { Text("Restore") } },
                    )
                }
            }
        }
    }
}

/** Noon on [day], as the time a contact on that day is logged at. */
private fun noon(day: java.time.LocalDate): Long =
    day.atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

/** Widens this element by [by] on each side, so it can reach past its parent's padding to the card edge. */
private fun Modifier.bleed(by: Dp) = layout { m, c ->
    val extra = (by * 2).roundToPx()
    val p = m.measure(c.copy(minWidth = c.minWidth + extra, maxWidth = c.maxWidth + extra))
    layout(p.width - extra, p.height) { p.place(-extra / 2, 0) }
}

/** Fades the start or end out while there is more to scroll that way. */
private fun Modifier.edgeFade(scroll: ScrollState, width: Dp) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val w = width.toPx()
        if (scroll.value > 0) drawRect(
            Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = w),
            size = Size(w, size.height), blendMode = BlendMode.DstIn,
        )
        if (scroll.value < scroll.maxValue) drawRect(
            Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - w, endX = size.width),
            topLeft = Offset(size.width - w, 0f), size = Size(w, size.height), blendMode = BlendMode.DstIn,
        )
    }
