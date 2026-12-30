package dev.pcrm

import dev.pcrm.data.igUsernames
import dev.pcrm.data.Settings
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pcrm.data.CalendarEvent
import dev.pcrm.data.Channel
import dev.pcrm.data.Plan
import dev.pcrm.data.PlanKind
import dev.pcrm.data.QuickLog
import dev.pcrm.data.QuickMode
import dev.pcrm.data.Direction
import dev.pcrm.notif.Reminders
import dev.pcrm.data.PendingItem
import dev.pcrm.data.PendingKind
import dev.pcrm.data.Person
import dev.pcrm.data.Repo
import dev.pcrm.data.Source
import dev.pcrm.data.Tier
import dev.pcrm.data.UndoToken
import dev.pcrm.data.exportCsv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

enum class SwipeAction(val label: String, val short: String) {
    DONE("Done: log that you got in touch", "Done"),
    REPLY("Reply: ring back or open their chat", "Reply"),
    CALL("Call them", "Call"),
    TEXT("Text them", "Text"),
    WHATSAPP("Open their WhatsApp chat", "WhatsApp"),
    INSTAGRAM("Open their Instagram chat", "Instagram"),
    // The name is kept so saved swipe settings still match; it used to snooze for 4 hours.
    SNOOZE_LATER("Snooze till a day you pick", "Pick a date"),
    SNOOZE_TOMORROW("Snooze till tomorrow 9:00", "Tomorrow"),
    SNOOZE_WEEK("Snooze for a week", "Next week"),
    DISMISS("Dismiss", "Dismiss"),
    HAPPENED("It happened", "Happened"),
    CANCEL("Cancel it, or it didn't happen", "Cancel"),
    SKIP("Skip them: no tier, no reminders", "Skip"),
    SUGGESTED("Put them in the suggested tier", "Suggested"),
    TIER("Put them in a tier you pick", "Tier"),
    OPEN("Open their page", "Open"),
    OFF("Nothing", "Nothing"),
}

/**
 * Each kind of row that can be swiped, with what it offers and does by default. [keys] are the setting names;
 * call and text back keep the ones Home's single swipe setting used before.
 */
enum class SwipeSpot(val title: String, val actions: List<SwipeAction>, val right: SwipeAction, val left: SwipeAction, val keys: Pair<String, String>) {
    REPLIES("Call and text back", pendingActions(SwipeAction.REPLY), SwipeAction.DONE, SwipeAction.SNOOZE_TOMORROW, "swipeRight" to "swipeLeft"),
    REACH_OUT("Overdue", pendingActions(SwipeAction.CALL, SwipeAction.TEXT), SwipeAction.DONE, SwipeAction.SNOOZE_TOMORROW, "swipeReachR" to "swipeReachL"),
    DATES("Birthdays and dates", pendingActions(SwipeAction.CALL, SwipeAction.TEXT), SwipeAction.DONE, SwipeAction.DISMISS, "swipeDatesR" to "swipeDatesL"),
    ASK("Did it happen?", listOf(SwipeAction.HAPPENED, SwipeAction.CANCEL, SwipeAction.OPEN, SwipeAction.OFF), SwipeAction.HAPPENED, SwipeAction.CANCEL, "swipeAskR" to "swipeAskL"),
    PLANNED("Planned", listOf(SwipeAction.HAPPENED, SwipeAction.CANCEL, SwipeAction.OPEN, SwipeAction.OFF), SwipeAction.HAPPENED, SwipeAction.CANCEL, "swipePlannedR" to "swipePlannedL"),
    SORT("Sort into tiers", listOf(SwipeAction.SUGGESTED, SwipeAction.TIER, SwipeAction.SKIP, SwipeAction.OPEN, SwipeAction.OFF), SwipeAction.SUGGESTED, SwipeAction.SKIP, "swipeSortR" to "swipeSortL"),
    CONTACTS("Contacts", listOf(SwipeAction.DONE, SwipeAction.CALL, SwipeAction.TEXT, SwipeAction.WHATSAPP, SwipeAction.INSTAGRAM, SwipeAction.OPEN, SwipeAction.OFF), SwipeAction.DONE, SwipeAction.CALL, "swipeContactsR" to "swipeContactsL"),
    ;

    companion object {
        fun of(kind: dev.pcrm.data.PendingKind) = when (kind) {
            dev.pcrm.data.PendingKind.CALL_BACK, dev.pcrm.data.PendingKind.TEXT_BACK -> REPLIES
            dev.pcrm.data.PendingKind.REACH_OUT -> REACH_OUT
            dev.pcrm.data.PendingKind.PLAN -> ASK
            else -> DATES
        }
    }
}

private fun pendingActions(vararg reach: SwipeAction) = listOf(SwipeAction.DONE) + reach +
    listOf(SwipeAction.SNOOZE_LATER, SwipeAction.SNOOZE_TOMORROW, SwipeAction.SNOOZE_WEEK, SwipeAction.DISMISS, SwipeAction.OPEN, SwipeAction.OFF)

/** How a Pending row is told apart from the rest, for choosing several on Home. */
fun pendingKey(item: PendingItem) = "${item.kind}:${item.person.id}:${item.ref}"

/** The same for a plan, whether under Planned or asking "Did it happen?". */
fun planKey(plan: dev.pcrm.data.Plan) = "plan:${plan.id}"

/** How much of the row's width a swipe has to cover to count. */
enum class SwipeDistance(val label: String, val fraction: Float) { SHORT("Short", 0.25f), MEDIUM("Medium", 0.35f), LONG("Long", 0.5f) }


const val FILTER_ALL = 0L
const val FILTER_NO_TIER = -1L
const val FILTER_SKIPPED = -2L

sealed interface Screen {
    data object Home : Screen
    /** [from] names the row it was opened from, so that row's avatar can fly into place. */
    data class Contact(val id: Long, val from: String? = null) : Screen
    data object Match : Screen
    data class TierEditor(val tierId: Long) : Screen
    data object Assign : Screen
    data object Settings : Screen
}

/** What the "Remind me" sheet is open for: a person (or null to pick one), or a reminder to change. */
data class NudgeTarget(val personId: Long?, val editing: dev.pcrm.data.Nudge? = null)

/**
 * What the log sheet is open for. A null person means "pick someone first".
 * [done] is a birthday or date reminder to clear once the contact has been logged; [toReply] opens the
 * sheet on "I need to reply" instead of "I contacted them".
 */
data class LogTarget(val personId: Long?, val channel: Channel? = null, val done: PendingItem? = null, val toReply: Boolean = false)

/** A message at the bottom of the screen; [long] keeps it up a little longer, for changes to several people at once. */
class Notice(val message: String, val long: Boolean = false, val undo: (() -> Unit)? = null)

/** How long a row shows its check after Done before it leaves the list. */
const val DONE_CHECK_MS = 450L

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val repo = Repo.get(app)
    val dao = repo.dao

    // Navigation and transient UI state
    val stack = mutableStateListOf<Screen>(Screen.Home)
    var tab by mutableIntStateOf(0)
    /** Which source Recent shows, whether Tiers is being reordered, and which tier People shows: set from the header bar. */
    var recentFilter by mutableIntStateOf(0)
    var tiersReordering by mutableStateOf(false)
    /** A tier's id, or one of the FILTER_ values: an id, so adding or reordering tiers leaves the filter alone. */
    var peopleFilter by mutableLongStateOf(FILTER_ALL)
    /** The group open in Settings, kept here so it is still open after coming back from a screen on top. */
    var settingsPage by mutableStateOf<String?>(null)
    // Scroll positions live here rather than in the screens, which leave composition when you open another
    // one; going back then finds each page where you left it.
    val homeLists = List(4) { androidx.compose.foundation.lazy.LazyListState() }
    private val contactScrolls = HashMap<Long, androidx.compose.foundation.ScrollState>()
    fun contactScroll(id: Long) = contactScrolls.getOrPut(id) { androidx.compose.foundation.ScrollState(0) }
    var logTarget by mutableStateOf<LogTarget?>(null)
    var nudgeTarget by mutableStateOf<NudgeTarget?>(null)
    /** Rows waiting for a day to snooze till; the day picker shows while this is not empty. */
    var snoozePick by mutableStateOf<List<PendingItem>>(emptyList())
    var resumeTick by mutableIntStateOf(0)
    var importStatus by mutableStateOf("")
    var notice by mutableStateOf<Notice?>(null)
    val undo = repo.lastUndo
    val syncStatus = repo.sync.status

    private fun <T> Flow<T>.state(initial: T): StateFlow<T> =
        stateIn(viewModelScope, SharingStarted.Eagerly, initial)

    val people = dao.people().state(emptyList())
    val tiers = dao.tiers().state(emptyList())
    val phones = dao.phones().state(emptyList())
    /** Each person's first number, for rows that ring or text them. */
    val numbers = dao.phones().map { all -> buildMap { all.forEach { putIfAbsent(it.personId, it.number) } } }.state(emptyMap())
    val accounts = dao.accounts().state(emptyList())
    val recent = dao.recent(400).state(emptyList())

    val now = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(60_000)
        }
    }.state(System.currentTimeMillis())

    /** Newest call and message times per person. */
    val latest = repo.latest.state(emptyMap())

    val plans = dao.plans().state(emptyList())
    val nudges = dao.nudges().state(emptyList())


    val settings = Settings.get(app)

    /** Section headers folded away on Home and Recent, by key; kept while the app is open. */
    val collapsed = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()

    /** People just marked done: their row stays a moment showing a check before it leaves the list. */
    val justDone = androidx.compose.runtime.mutableStateListOf<Long>()

    /** Null until the first load from the database is done, so Home never says "All caught up" while it is still reading. */
    // Straight from the database rather than from the lists above, which start out empty: the first value
    // here only comes once everything it needs has been read.
    private val pendingLoad: StateFlow<List<PendingItem>?> = repo.pending(now).state(null)
    val pendingLoaded: StateFlow<Boolean> = pendingLoad.map { it != null }.state(false)
    val pending: StateFlow<List<PendingItem>> = pendingLoad.map { it.orEmpty() }.state(emptyList())

    /** Who is waiting on you, most pressing first, for the person picker. */
    fun waitingIds(): List<Long> =
        dev.pcrm.ui.pendingOrder(pending.value, tiers.value.associateBy { it.id }, now.value).map { it.person.id }.distinct()

    init {
        viewModelScope.launch(Dispatchers.IO) { repo.ensureDefaultTiers() }
    }

    var exportStatus by mutableStateOf("")

    /** Remembers the folder Syncthing shares and keeps the right to use it across restarts. */
    fun setSyncFolder(uri: Uri?) {
        val cr = getApplication<Application>().contentResolver
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (uri != null) runCatching { cr.takePersistableUriPermission(uri, flags) }
        else cr.persistedUriPermissions.forEach { runCatching { cr.releasePersistableUriPermission(it.uri, flags) } }
        repo.sync.setFolder(uri)
        if (uri != null) syncNow()
    }

    var gitHubBusy by mutableStateOf(false)
    var gitHubError by mutableStateOf<String?>(null)

    /** Checks the details against GitHub (a few seconds) and turns that sync on if they work. */
    fun setGitHub(repo: String, token: String, passphrase: String, done: () -> Unit) = viewModelScope.launch(Dispatchers.IO) {
        gitHubBusy = true
        gitHubError = null
        gitHubError = this@AppViewModel.repo.sync.setGitHub(repo, token, passphrase)
        gitHubBusy = false
        if (gitHubError == null) done()
    }

    fun stopGitHub() = viewModelScope.launch(Dispatchers.IO) { repo.sync.clearGitHub() }

    fun syncNow() = viewModelScope.launch(Dispatchers.IO) { runCatching { repo.sync.run() } }

    fun export(uri: Uri) = viewModelScope.launch(Dispatchers.IO) {
        exportStatus = runCatching {
            val csv = dao.exportCsv().toByteArray() // read first: opening the file empties it
            getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(csv) }
            "Spreadsheet saved"
        }.getOrElse { "Export failed: ${it.message}" }
    }

    /** What the last backup or restore did, shown under those rows in Settings. */
    var backupStatus by mutableStateOf("")
    var backupBusy by mutableStateOf(false)

    fun backup(uri: Uri) = viewModelScope.launch(Dispatchers.IO) {
        backupBusy = true
        backupStatus = runCatching {
            val (text, records) = repo.sync.backup()
            getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
            "Backup saved · $records records"
        }.getOrElse { "Backup failed: ${it.message}" }
        backupBusy = false
    }

    fun restore(uri: Uri) = viewModelScope.launch(Dispatchers.IO) {
        backupBusy = true
        backupStatus = runCatching {
            val text = getApplication<Application>().contentResolver.openInputStream(uri)!!.use { it.readBytes() }.toString(Charsets.UTF_8)
            val n = repo.sync.restore(text)
            if (n == 0) "Nothing to restore: everything in that backup is already here" else "Restored · $n records added or updated"
        }.getOrElse { "Restore failed: ${it.message}" }
        backupBusy = false
    }

    fun open(s: Screen) {
        // Settings and a contact's page open at the start, unless they are already underneath.
        if (s == Screen.Settings) settingsPage = null
        if (s is Screen.Contact && stack.none { it is Screen.Contact && it.id == s.id }) contactScrolls.remove(s.id)
        stack.add(s)
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    fun onResume() {
        resumeTick++
        refresh()
    }

    /** True while a refresh you asked for by pulling down is running. */
    var refreshing by mutableStateOf(false)
        private set

    /** Reads new contacts, calls and SMS metadata from the phone. [manual] (pulling down) shows the loading indicator and,
     *  like Settings > Calendar > Refresh, first asks the phone to sync its calendars so fresh edits follow within moments. */
    fun refresh(manual: Boolean = false) = viewModelScope.launch(Dispatchers.IO) {
        if (manual) refreshing = true
        try {
            if (manual) runCatching { repo.calendar.requestSync() }
            readPhone()
        } finally { if (manual) refreshing = false }
    }

    private suspend fun readPhone() {
        val app = getApplication<Application>()
        dev.pcrm.notif.ImportJob.schedule(app) // no-op if already set; needed after permissions are first granted
        runCatching { repo.importAll().also { repo.endedCalls(System.currentTimeMillis()).forEach { c -> Reminders.afterCall(app, c.person) } } }
            .onSuccess { repo.requestSync(); importStatus = "${it.contacts} contacts read; ${it.calls} new calls and ${it.sms} new SMS matched" }
            .onFailure { importStatus = "Import failed: ${it.message}" }
        repo.followCalendar() // after the import, so a planned call just made is not asked about
    }

    fun logContact(
        personId: Long, channel: Channel, at: Long = System.currentTimeMillis(), source: Source = Source.MANUAL,
        direction: Direction = Direction.OUT, done: PendingItem? = null,
        /** The call and text back rows this contact answers, logged at a time before theirs came in. */
        answers: List<dev.pcrm.data.PendingKind> = emptyList(),
    ): kotlinx.coroutines.Job {
        // Done on a pending row: the list keeps the row a moment to show its check (see HomeScreen), but the contact
        // is saved straight away.
        if (direction == Direction.OUT && pending.value.any { it.person.id == personId }) {
            justDone += personId
            viewModelScope.launch {
                delay(DONE_CHECK_MS)
                justDone -= personId
            }
        }
        // Not tied to the screen: the quick log sheet closes as soon as you tap, and the contact must still be saved.
        return viewModelScope.launch(Dispatchers.IO + NonCancellable) { save(personId, channel, at, source, direction, done, answers) }
    }

    private suspend fun save(
        personId: Long, channel: Channel, at: Long, source: Source, direction: Direction, done: PendingItem?, answers: List<dev.pcrm.data.PendingKind>,
    ) {
        repo.logContact(personId, channel, at, source, direction)
        // A birthday or date reminder is cleared only now that the contact is really logged.
        val now = System.currentTimeMillis()
        if (done != null) repo.dismiss(done.person.id, done.kind, done.ref, now)
        answers.forEach { repo.dismiss(personId, it, "", now) }
        Reminders.refreshMorning(getApplication())
    }

    fun performUndo(token: UndoToken) = viewModelScope.launch(Dispatchers.IO) {
        repo.undo(token)
    }

    fun deleteInteraction(id: Long) = viewModelScope.launch(Dispatchers.IO) { repo.deleteInteraction(id) }

    /** Removes entries from Recent; one Undo puts them all back. */
    fun removeEntries(ids: List<Long>) = viewModelScope.launch(Dispatchers.IO + NonCancellable) {
        val gone = repo.deleteInteractions(ids)
        if (gone.isEmpty()) return@launch
        notice = Notice(if (gone.size == 1) "Removed 1 entry" else "Removed ${gone.size} entries", long = true) {
            viewModelScope.launch(Dispatchers.IO) { repo.restoreInteractions(gone) }
        }
    }

    /** Recent entries chosen for removing together, by the id of each row's first entry. */
    val recentChosen = dev.pcrm.ui.Selection<Long>()

    fun clearUndo(token: UndoToken) {
        undo.compareAndSet(token, null)
    }

    fun dismiss(item: PendingItem) = viewModelScope.launch(Dispatchers.IO) {
        val before = repo.dismiss(item.person.id, item.kind, item.ref, System.currentTimeMillis())
        notice = Notice("Dismissed: ${item.person.name}") { restore(before) }
    }

    // ---- Several Pending rows at once, chosen on Home ----

    /** The Pending rows chosen on Home, by [pendingKey]. */
    val homeChosen = dev.pcrm.ui.Selection<String>()

    /** Dismisses each row and cancels each plan; one Undo for all. */
    fun dismissAll(items: List<PendingItem>, plans: List<Plan> = emptyList()) = viewModelScope.launch(Dispatchers.IO + NonCancellable) {
        val before = repo.batch { items.map { repo.dismiss(it.person.id, it.kind, it.ref, System.currentTimeMillis()) } }
        repo.closePlans(plans.map { it.id }, happened = false)
        val people = (items.map { it.person.id } + plans.map { it.personId }).distinct().size
        notice = Notice("Dismissed ${dev.pcrm.data.peopleCount(people)}", long = true) {
            viewModelScope.launch(Dispatchers.IO) { repo.restoreAll(before); plans.forEach { repo.reopenPlan(it.id) } }
        }
    }

    fun snoozeAll(items: List<PendingItem>, until: Long) = viewModelScope.launch(Dispatchers.IO) {
        val before = repo.batch { items.map { repo.snooze(it.person.id, it.kind, it.ref, until) } }
        notice = Notice("Snoozed ${dev.pcrm.data.peopleCount(items.distinctBy { it.person.id }.size)}", long = true) {
            viewModelScope.launch(Dispatchers.IO) { repo.restoreAll(before) }
        }
    }

    /**
     * Logs one contact over [channel] with each person, now, and clears their birthday or date rows; each plan
     * counts as happened, logged at its own time if that has passed. One Undo for all.
     */
    fun logAll(items: List<PendingItem>, channel: Channel, plans: List<Plan> = emptyList()) = viewModelScope.launch(Dispatchers.IO + NonCancellable) {
        val now = System.currentTimeMillis()
        val fromPlans = repo.closePlans(plans.map { it.id }, happened = true, channel)
        val rest = items.map { it.person.id }.distinct() - plans.map { it.personId }.toSet()
        val tokens = fromPlans + rest.mapNotNull { id -> repo.logContact(id, channel, now, Source.MANUAL) }
        val marks = items.filter { it.date != null }.map { repo.dismiss(it.person.id, it.kind, it.ref, now) }
        if (tokens.isNotEmpty()) Reminders.refreshMorning(getApplication())
        tokens.lastOrNull()?.let { clearUndo(it) }
        notice = Notice("Logged ${dev.pcrm.data.peopleCount(tokens.size)} · ${channel.label}", long = true) {
            viewModelScope.launch(Dispatchers.IO) { tokens.forEach { repo.undo(it) }; repo.restoreAll(marks); plans.forEach { repo.reopenPlan(it.id) } }
        }
    }

    fun snooze(item: PendingItem, until: Long) = viewModelScope.launch(Dispatchers.IO) {
        val before = repo.snooze(item.person.id, item.kind, item.ref, until)
        notice = Notice("Snoozed: ${item.person.name}") { restore(before) }
    }

    private fun restore(mark: dev.pcrm.data.PendingMark) {
        viewModelScope.launch(Dispatchers.IO) { repo.restore(mark) }
    }

    // ---- Plans and the calendar ----

    /** Re-read after calendar access or the chosen calendar changes. */
    var calendarTick by mutableIntStateOf(0)

    fun plan(person: Person, kind: PlanKind, at: Long) = viewModelScope.launch(Dispatchers.IO) {
        val made = repo.plan(person.id, kind, at) ?: return@launch
        notice = Notice(
            "Planned: ${made.title}" + when {
                made.eventId != null -> " · added to your calendar"
                !repo.calendar.allowed() -> " · allow calendar access in Settings to add it there"
                else -> ""
            }
        ) { closePlan(made, happened = false, quiet = true) }
    }

    /** "Did it happen?" Yes logs the contact (with its own Undo); No, or cancelling, can be undone here. */
    fun closePlan(plan: Plan, happened: Boolean, quiet: Boolean = false) = viewModelScope.launch(Dispatchers.IO) {
        repo.closePlan(plan.id, happened)
        if (!happened && !quiet) notice = Notice(if (plan.endAt > System.currentTimeMillis()) "Cancelled: ${plan.title}" else "Not counted: ${plan.title}") {
            viewModelScope.launch(Dispatchers.IO) { repo.reopenPlan(plan.id) }
        }
    }

    /**
     * Answers "who was there?" for one event: the plans of people who came count as done (and log the
     * contact), the rest as not happened, and anyone added is logged at the same time. [q] is the question as it
     * was shown: the event may have been moved or deleted since. Not cancelled when the sheet closes.
     */
    fun answerPlans(key: String, q: dev.pcrm.data.EventAsks.Entry?, plans: List<Plan>, came: Set<Long>, added: List<Long>) = viewModelScope.launch(Dispatchers.IO + NonCancellable) {
        // First: closing the plans reads the calendar, which can move the question to another key.
        dev.pcrm.data.EventAsks.answer(getApplication(), key)
        plans.partition { it.personId in came }.let { (yes, no) ->
            repo.closePlans(yes.map { it.id }, happened = true)
            repo.closePlans(no.map { it.id }, happened = false)
        }
        val kind = plans.firstOrNull()?.kind ?: q?.kind ?: dev.pcrm.data.PlanKind.HANGOUT
        val at = plans.firstOrNull()?.at ?: q?.at ?: System.currentTimeMillis()
        val channel = if (kind == dev.pcrm.data.PlanKind.CALL) dev.pcrm.data.Channel.CALL else dev.pcrm.data.Channel.IN_PERSON
        for (id in added.distinct()) if (plans.none { it.personId == id }) {
            repo.logContact(id, channel, minOf(at, System.currentTimeMillis()), dev.pcrm.data.Source.MANUAL, durationSec = q?.durationSec)
        }
    }

    // ---- Reminders you set ----

    fun saveNudge(n: dev.pcrm.data.Nudge, name: String) = viewModelScope.launch(Dispatchers.IO) {
        repo.saveNudge(n)
        notice = Notice("I'll remind you to ${n.kind.label.lowercase()} $name · ${dev.pcrm.ui.planWhen(n.at, System.currentTimeMillis())}" +
            if (!dev.pcrm.notif.Reminders.allowed(getApplication())) " · allow notifications in Settings first" else "")
    }

    fun deleteNudge(n: dev.pcrm.data.Nudge) = viewModelScope.launch(Dispatchers.IO) {
        repo.deleteNudge(n)
        notice = Notice("Reminder removed") { viewModelScope.launch(Dispatchers.IO) { repo.saveNudge(n.copy(id = 0)) } }
    }

    fun linkEvent(person: Person, ev: CalendarEvent) = viewModelScope.launch(Dispatchers.IO) { repo.linkEvent(person.id, ev) }

    /** Settings > Calendar > Refresh: read the phone's calendar now, and ask it to sync with the server first, so edits made elsewhere follow within moments. */
    fun refreshCalendar() {
        viewModelScope.launch(Dispatchers.IO) { repo.calendar.requestSync() }
        calendarChanged()
    }

    fun calendarChanged() {
        calendarTick++
        dev.pcrm.notif.ImportJob.schedule(getApplication(), force = true) // start watching the calendar for changes
        viewModelScope.launch(Dispatchers.IO) { repo.followCalendar() }
    }

    /** Carries out a typed phrase such as "called Hana yesterday" for the person chosen. */
    fun quickLog(q: QuickLog, person: Person) {
        when (q.mode) {
            QuickMode.LOG -> logContact(person.id, q.channel, q.at)
            QuickMode.REPLY -> logContact(person.id, q.channel, q.at, direction = Direction.IN)
            QuickMode.PLAN -> plan(person, q.planKind, q.at)
        }
    }

    /** Puts someone in a tier (or none). Joining a tier restarts the count for someone never contacted. */
    fun setTier(person: Person, tierId: Long?, tierName: String? = null) =
        applyTier(listOf(person), tierId, tierName?.let { "${person.name} → $it" })

    /** Puts several people in one tier (or none) at once, with one Undo for all of them. */
    fun setTier(people: List<Person>, tierId: Long?, tierName: String) =
        applyTier(people, tierId, "${dev.pcrm.data.peopleCount(people.size)} → $tierName")

    /** The tier change with its Undo; no notice without [label]. */
    private fun applyTier(people: List<Person>, tierId: Long?, label: String?) {
        val at = System.currentTimeMillis()
        people.forEach { p -> edit(p.id) { it.copy(tierId = tierId, skipped = false, tieredAt = if (tierId != null) at else 0) } }
        if (label != null) notice = Notice(label, long = people.size > 1) {
            people.forEach { p -> edit(p.id) { it.copy(tierId = p.tierId, skipped = p.skipped, tieredAt = p.tieredAt) } }
        }
    }

    /** Skips several people at once, or brings them back, with one Undo. */
    fun skip(people: List<Person>, skipped: Boolean, label: String? = (if (skipped) "Skipped " else "Brought back ") + dev.pcrm.data.peopleCount(people.size)) {
        people.forEach { p -> edit(p.id) { it.copy(skipped = skipped, tierId = if (skipped) null else it.tierId) } }
        if (label != null) notice = Notice(label, long = people.size > 1) {
            people.forEach { p -> edit(p.id) { it.copy(skipped = p.skipped, tierId = p.tierId) } }
        }
    }


    /** "Not someone I want to keep up with": out of the sorting list and of reminders. */
    fun skip(person: Person, skipped: Boolean = true) =
        skip(listOf(person), skipped, if (skipped) "Skipped ${person.name}" else null)

    /** Which of the app's notifications are on; see [Reminders]. */
    val reminders = androidx.compose.runtime.mutableStateMapOf<String, Boolean>().apply {
        Reminders.defaults.keys.forEach { put(it, Reminders.isOn(app, it)) }
    }

    fun setReminder(key: String, on: Boolean) {
        reminders[key] = on
        Reminders.set(getApplication(), key, on)
    }

    /** Edits run one at a time, so fast typing cannot save an older value after a newer one. */
    private val edits = Dispatchers.IO.limitedParallelism(1)

    /** Reads the stored row first so an edit made from stale UI state cannot overwrite newer fields. */
    fun edit(personId: Long, change: (Person) -> Person) = viewModelScope.launch(edits) {
        dao.personNow(personId)?.let { dao.update(change(it)) }
    }

    fun save(t: Tier) = viewModelScope.launch(edits) { dao.upsert(t) }

    /** Reads the stored tier first, like [edit], so a change made from stale UI state cannot overwrite a newer name, cadence or colour. */
    fun editTier(id: Long, change: (Tier) -> Tier) = viewModelScope.launch(edits) {
        dao.tiersNow().firstOrNull { it.id == id }?.let { dao.upsert(change(it)) }
    }

    /** Puts the tiers in the order of [ids], top first. */
    fun reorderTiers(ids: List<Long>) = viewModelScope.launch(edits) {
        dao.tiersNow().forEach { t ->
            val i = ids.indexOf(t.id)
            if (i >= 0 && t.sort != i) dao.upsert(t.copy(sort = i))
        }
    }

    fun newTier() = viewModelScope.launch(Dispatchers.IO) {
        val id = dao.upsert(Tier(name = "New tier", color = tiers.value.size % 5, sort = (tiers.value.maxOfOrNull { it.sort } ?: -1) + 1))
        launch(Dispatchers.Main) { open(Screen.TierEditor(id)) }
    }

    fun delete(t: Tier) = viewModelScope.launch(Dispatchers.IO) {
        dao.clearTier(t.id)
        dao.delete(t)
    }

    fun link(accountId: Long, personId: Long?, igUsername: String? = null) =
        viewModelScope.launch(Dispatchers.IO) { repo.linkAccount(accountId, personId, igUsername) }

    fun flagAccount(accountId: Long, isGroup: Boolean, ignored: Boolean) =
        viewModelScope.launch(Dispatchers.IO) { repo.setAccountFlags(accountId, isGroup, ignored) }

    /**
     * Opens the dialer, SMS app, WhatsApp chat or Instagram chat for a person.
     * WhatsApp and Instagram cannot report what you send, so opening the chat is logged as contact
     * (with Undo). Calls and SMS are not logged here; they are read from the phone's own logs.
     */
    fun contactVia(ctx: Context, person: Person, channel: Channel, number: String?, ig: String? = null) {
        val uri = when (channel) {
            Channel.CALL -> "tel:" + Uri.encode(number ?: return)
            Channel.SMS -> "smsto:" + Uri.encode(number ?: return)
            Channel.WHATSAPP -> "https://wa.me/" + international(ctx, number ?: return)
            Channel.INSTAGRAM -> "https://ig.me/m/" + Uri.encode(ig ?: person.igUsernames.firstOrNull() ?: return)
            else -> return
        }
        val action = when (channel) {
            Channel.CALL -> Intent.ACTION_DIAL
            Channel.SMS -> Intent.ACTION_SENDTO
            else -> Intent.ACTION_VIEW
        }
        try {
            ctx.startActivity(Intent(action, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(ctx, "No app found to open ${channel.label}", Toast.LENGTH_SHORT).show()
            return
        }
        if (channel == Channel.CALL) Reminders.nextTime(ctx.applicationContext, person)
        if (channel == Channel.WHATSAPP || channel == Channel.INSTAGRAM) {
            logContact(person.id, channel, source = Source.TAP)
        }
    }

    /** wa.me needs the country code; numbers saved in local format get the SIM's country added. */
    private fun international(ctx: Context, number: String): String {
        val tm = ctx.getSystemService(TelephonyManager::class.java)
        val iso = (tm?.networkCountryIso?.takeIf { it.isNotEmpty() } ?: tm?.simCountryIso?.takeIf { it.isNotEmpty() }
            ?: Locale.getDefault().country).uppercase(Locale.US)
        val e164 = runCatching { PhoneNumberUtils.formatNumberToE164(number, iso) }.getOrNull()
        return (e164 ?: number).filter { it.isDigit() }
    }
}
