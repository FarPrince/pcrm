package dev.pcrm.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel as Signal
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What to restore if a logged contact is undone. */
data class UndoToken(val interactionId: Long, val personId: Long, val message: String, val at: Long = System.currentTimeMillis())

data class ImportResult(val contacts: Int, val calls: Int, val sms: Int)

/** A call that has just ended, for the "add a note" reminder. */
data class EndedCall(val person: Person, val at: Long)

class Repo private constructor(private val ctx: Context) {
    private val db = PcrmDb.get(ctx)
    val dao = db.dao()
    private val prefs = ctx.getSharedPreferences("pcrm", Context.MODE_PRIVATE)
    private val importLock = Mutex()
    val sync = Sync(ctx, db, prefs)
    val calendar = CalendarSync(ctx, db, prefs)

    /** The most recent logged contact that can still be undone, wherever it was logged from. */
    val lastUndo = MutableStateFlow<UndoToken?>(null)

    /** Called shortly after any stored data changes; used to refresh the home screen widgets. */
    @Volatile
    var onDataChanged: (suspend () -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val changed = Signal<Unit>(Signal.CONFLATED)

    init {
        scope.launch {
            db.invalidationTracker.createFlow("Person", "Phone", "Tier", "Interaction", "Account", "PendingMark", "Plan", "Nudge", emitInitialState = false)
                .collect { changed.trySend(Unit) }
        }
        // Reminder alarms follow the reminders themselves, straight away, whether changed here or by a sync.
        scope.launch {
            db.invalidationTracker.createFlow("Nudge").collect { runCatching { dev.pcrm.notif.Nudges.schedule(ctx) } }
        }
        scope.launch {
            for (signal in changed) {
                delay(1500) // let a burst of changes settle
                runCatching { recomputeRhythms() }
                runCatching { calendar.run() }
                runCatching { onDataChanged?.invoke() }
                sync.run()
            }
        }
    }

    fun requestSync() {
        scope.launch { sync.run() }
    }

    private fun has(permission: String) =
        ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    suspend fun ensureDefaultTiers() {
        if (dao.tierCount() > 0) return
        dao.upsert(Tier(name = "Inner circle", cadenceDays = 7, color = 0, sort = 0))
        // Colours from the wallpaper's main hue (primary, secondary, neutral), not its tertiary, which is often a
        // purple or pink unrelated to the rest of the theme.
        dao.upsert(Tier(name = "Friends", cadenceDays = 14, color = 2, sort = 1))
        dao.upsert(Tier(name = "Family", cadenceDays = 30, color = 3, sort = 2))
        dao.upsert(Tier(name = "Colleagues", cadenceDays = 0, color = 3, sort = 3))
    }

    // ---- Contact logging and queue rotation ----

    /**
     * Records that you contacted someone and moves them to the end of their tier's queue.
     * With [direction] IN it records instead that they wrote to you and you still have to answer,
     * which puts them under "Text back" until you contact them.
     */
    suspend fun logContact(personId: Long, channel: Channel, at: Long, source: Source, direction: Direction = Direction.OUT, durationSec: Long? = null): UndoToken? =
        db.withTransaction {
            val p = dao.personNow(personId) ?: return@withTransaction null
            val id = dao.insert(Interaction(personId = personId, channel = channel, direction = direction, at = at, source = source, durationSec = durationSec))
            dao.recomputeLast(personId)
            UndoToken(id, personId, if (direction == Direction.OUT) "Logged: ${p.name} · ${channel.label}" else "To reply: ${p.name} · ${channel.label}")
        }.also { lastUndo.value = it }

    suspend fun undo(token: UndoToken) {
        deleteInteraction(token.interactionId)
        lastUndo.compareAndSet(token, null)
    }

    /** Removes one history entry; the person's place in the queue follows what is left. */
    suspend fun deleteInteraction(id: Long) { deleteInteractions(listOf(id)) }

    /** Removes several history entries and hands them back, so Undo can put them in again as they were. */
    suspend fun deleteInteractions(ids: List<Long>): List<Interaction> = db.withTransaction {
        val rows = ids.mapNotNull { dao.interactionNow(it) }
        rows.forEach { dao.deleteInteraction(it.id) }
        rows.mapNotNull { it.personId }.distinct().forEach { dao.recomputeLast(it) }
        rows
    }

    /** Puts back what [deleteInteractions] removed. Each comes back under a new sync id: sync may already have sent
     *  the old ones' deletion, and a deleted record is never sent again. */
    suspend fun restoreInteractions(rows: List<Interaction>) = db.withTransaction {
        rows.forEach { dao.insert(it.copy(uid = newUid())) }
        rows.mapNotNull { it.personId }.distinct().forEach { dao.recomputeLast(it) }
    }

    // ---- Plans ----

    /** Plans a call or hangout; the calendar event is written a moment later, if calendar access is on. */
    suspend fun plan(personId: Long, kind: PlanKind, at: Long): Plan? {
        val p = dao.personNow(personId) ?: return null
        val id = dao.insert(Plan(personId = personId, kind = kind, at = at, endAt = at + planLength(kind), title = planTitle(kind, p.name)))
        runCatching { calendar.run() }
        return dao.planNow(id)
    }

    /**
     * Answers "did it happen?" or cancels. Yes logs the contact at the planned time, once per person, over [channel]
     * or else the way the plan says (a call, or in person), and hands back the Undo for each. No, for a plan still
     * ahead that this app wrote into the calendar, also removes that event.
     */
    suspend fun closePlan(planId: Long, happened: Boolean) = closePlans(listOf(planId), happened)

    /** [closePlan] for several at once, going through the calendar once at the end. */
    suspend fun closePlans(ids: List<Long>, happened: Boolean, channel: Channel? = null): List<UndoToken> {
        val plans = db.withTransaction {
            ids.mapNotNull { dao.planNow(it) }.onEach { dao.update(it.copy(state = if (happened) PlanState.DONE else PlanState.NO)) }
        }
        if (plans.isEmpty()) return emptyList()
        if (!happened) {
            runCatching { calendar.run() }
            return emptyList()
        }
        val now = System.currentTimeMillis()
        return plans.distinctBy { it.personId }.mapNotNull {
            logContact(it.personId, channel ?: if (it.kind == PlanKind.CALL) Channel.CALL else Channel.IN_PERSON, minOf(it.at, now), Source.MANUAL)
        }
    }

    /** Puts a plan back as it was, for Undo. */
    suspend fun reopenPlan(planId: Long) {
        dao.planNow(planId)?.let { dao.update(it.copy(state = PlanState.OPEN)) }
    }

    /** Sets or changes a reminder to call or message someone; the Nudge table watcher sets its alarm. */
    suspend fun saveNudge(n: Nudge) {
        dao.upsert(n.copy(done = false))
    }

    suspend fun deleteNudge(n: Nudge) {
        dao.delete(n)
        dev.pcrm.notif.Nudges.cancel(ctx, n.id)
    }

    /** Links an event already in the calendar to a person, as a plan; a plan for it you cancelled is opened again. */
    suspend fun linkEvent(personId: Long, ev: CalendarEvent) {
        val cancelled = dao.plansNow().firstOrNull { it.personId == personId && it.state == PlanState.NO && it.isFor(ev) }
        if (cancelled != null) {
            dao.update(cancelled.copy(state = PlanState.OPEN, at = ev.begin, endAt = ev.end, eventId = ev.id))
            return
        }
        val kind = if (Regex("""\b(call|phone|ring)\b""").containsMatchIn(ev.title.lowercase())) PlanKind.CALL else PlanKind.HANGOUT
        dao.insert(Plan(personId = personId, kind = kind, at = ev.begin, endAt = ev.end, title = ev.title, ours = false, eventId = ev.id))
    }

    /** Works out again how often you talk to each person; stores only what changed. */
    suspend fun recomputeRhythms(now: Long = System.currentTimeMillis()) {
        val times = dao.talkTimes(now - 365 * DAY_MS).groupBy({ it.personId }, { it.at })
        for (p in dao.peopleNow()) {
            val r = times[p.id]?.let { rhythmDays(it, now) }
            if (r != p.rhythmDays) dao.setRhythm(p.id, r)
        }
    }

    /** For people without a tier: how often you are in touch with them, in days. */
    suspend fun touchGaps(now: Long = System.currentTimeMillis()): Map<Long, Int> {
        val rows = dao.untieredTouchTimes(now - 365 * DAY_MS)
        return withContext(Dispatchers.Default) {
            rows.groupBy({ it.personId }, { it.at }).mapNotNull { (id, times) -> touchGap(times, now)?.let { id to it } }.toMap()
        }
    }

    // ---- Pending ----

    /** Runs several writes as one, so lists watching the database refresh once rather than after each. */
    suspend fun <T> batch(block: suspend () -> T): T = db.withTransaction(block)

    suspend fun restoreAll(marks: List<PendingMark>) = batch { marks.forEach { restore(it) } }

    /** Both return the mark as it was before, to put back with [restore] on Undo. */
    suspend fun dismiss(personId: Long, kind: PendingKind, ref: String, now: Long): PendingMark {
        val m = dao.mark(personId, kind, ref) ?: PendingMark(personId, kind, ref = ref)
        dao.upsert(m.copy(dismissedAt = now))
        return m
    }

    suspend fun snooze(personId: Long, kind: PendingKind, ref: String, until: Long): PendingMark {
        val m = dao.mark(personId, kind, ref) ?: PendingMark(personId, kind, ref = ref)
        dao.upsert(m.copy(snoozeUntil = until))
        return m
    }

    suspend fun restore(mark: PendingMark) = dao.upsert(mark)

    /** Newest call and message times per person, kept current. */
    val latest: Flow<Map<Long, Latest>> = combine(dao.latest(), dao.lastTextChannels()) { rows, channels -> latestByPerson(rows, channels) }

    /**
     * The Pending list, recomputed whenever the data, the "only people in a tier" setting or [now] changes. The app,
     * the widgets and the notifications all take it from here. A caller that already watches people, tiers, the
     * latest contacts or plans passes its own flows, so the same queries do not run twice.
     */
    fun pending(
        now: Flow<Long>,
        people: Flow<List<Person>> = dao.people(),
        tiers: Flow<List<Tier>> = dao.tiers(),
        latest: Flow<Map<Long, Latest>> = this.latest,
        plans: Flow<List<Plan>> = dao.plans(),
    ): Flow<List<PendingItem>> =
        combine(people, tiers, latest, combine(dao.marks(), plans, Settings.get(ctx).tieredOnly.flow, ::Triple), now) { people, tiers, latest, (marks, plans, only), now ->
            pendingItems(people, tiers.associateBy { it.id }, latest, marks.associateBy { MarkKey(it.personId, it.kind, it.ref) }, now, plans = plans, tieredOnly = only)
        }

    /** The Pending list as of now, for notifications sent while the app is closed. */
    suspend fun pendingNow(now: Long): List<PendingItem> = pending(flowOf(now)).first()

    /**
     * Calls with people in a tier from the last three hours that have not been reported before.
     * Each is returned once.
     */
    suspend fun endedCalls(now: Long): List<EndedCall> {
        val since = maxOf(prefs.getLong(KEY_PROMPTED, 0), now - 3 * 60 * 60_000)
        val calls = dao.callsSince(since)
        if (calls.isEmpty()) return emptyList()
        prefs.edit().putLong(KEY_PROMPTED, calls.first().at).apply()
        return calls.distinctBy { it.personId }.mapNotNull { c ->
            dao.personNow(c.personId!!)?.takeIf { it.tierId != null && !it.skipped }?.let { EndedCall(it, c.at) }
        }
    }

    /** The person a phone number belongs to, if any. */
    suspend fun personByNumber(number: String): Person? =
        dao.phonesNow().firstOrNull { it.suffix == numberSuffix(number) }?.let { dao.personNow(it.personId) }

    // ---- Accounts seen in notifications ----

    /**
     * Called for each incoming WhatsApp or Instagram notification. Stores who and when, nothing else.
     * Returns the account when it is someone not matched to a contact yet, to ask who they are.
     */
    suspend fun onIncoming(channel: Channel, name: String, isGroup: Boolean, at: Long): Account? = db.withTransaction {
        var account = dao.account(channel, name)
        if (account == null) {
            val personId = if (isGroup || channel != Channel.WHATSAPP) null else autoMatch(name)
            val id = dao.insert(Account(channel = channel, displayName = name, isGroup = isGroup, personId = personId))
            account = dao.accountNow(id)!!
        }
        dao.update(account.copy(lastAt = maxOf(account.lastAt, at), count = account.count + 1))
        if (account.isGroup || account.ignored) return@withTransaction null
        dao.insert(
            Interaction(
                personId = account.personId, accountId = account.id, channel = channel,
                direction = Direction.IN, at = at, source = Source.NOTIFICATION,
                extKey = "n:${channel.name}:${account.id}:$at",
            )
        )
        account.takeIf { it.personId == null }
    }

    /**
     * A WhatsApp or Instagram call, seen through its notifications. It is stored as a call (not a message), linked
     * to the same account as that person's messages so linking the account links the calls too. Group calls are skipped.
     */
    suspend fun onAppCall(app: Channel, name: String, direction: Direction, at: Long, durationSec: Long?): Account? = db.withTransaction {
        var account = dao.account(app, name)
        if (account == null) {
            val personId = if (app != Channel.WHATSAPP) null else autoMatch(name)
            val id = dao.insert(Account(channel = app, displayName = name, isGroup = false, personId = personId))
            account = dao.accountNow(id)!!
        }
        dao.update(account.copy(lastAt = maxOf(account.lastAt, at)))
        if (account.isGroup || account.ignored) return@withTransaction null
        dao.insert(
            Interaction(
                personId = account.personId, accountId = account.id, channel = Channel.CALL,
                direction = direction, at = at, source = Source.NOTIFICATION,
                extKey = "nc:${app.name}:${account.id}:$at", durationSec = durationSec,
            )
        )
        account.personId?.let { dao.recomputeLast(it) }
        account.takeIf { it.personId == null }
    }

    /** WhatsApp shows your saved contact name, or the number if unsaved. Links only when unambiguous. */
    private suspend fun autoMatch(name: String): Long? {
        val id = if (looksLikeNumber(name)) {
            val suffix = numberSuffix(name)
            dao.phonesNow().firstOrNull { it.suffix == suffix }?.personId
        } else dao.peopleNamed(name).singleOrNull()?.id
        if (id != null) FeatureLog.log(ctx, FeatureLog.Feature.AUTO_MATCH, "$name → ${dao.personNow(id)?.name}")
        return id
    }

    suspend fun linkAccount(accountId: Long, personId: Long?, igUsername: String? = null) = db.withTransaction {
        val a = dao.accountNow(accountId) ?: return@withTransaction
        dao.update(a.copy(personId = personId, isGroup = false, ignored = false))
        dao.assignAccountInteractions(accountId, personId)
        // Answered in Match accounts: the "Who is this?" notification has done its job.
        if (personId != null) dev.pcrm.notif.Reminders.clearMatch(ctx, accountId)
        // An Instagram sender's name is their username: keep it on the contact, so Message can open the chat.
        val handle = igUsername?.takeIf { it.isNotBlank() } ?: if (a.channel == Channel.INSTAGRAM) igHandleOf(a.displayName) else null
        if (personId != null && handle != null) {
            // Added to the usernames they already have: one person can have several accounts.
            dao.personNow(personId)?.let { p ->
                if (igHandles(handle).any { it !in p.igUsernames }) dao.update(p.withIgUsernames(p.igUsernames + igHandles(handle)))
            }
        }
    }

    /** Once: Instagram accounts linked before linking kept the username get it on their contact now. */
    private suspend fun backfillIgUsernames() {
        if (prefs.getBoolean(KEY_IG_BACKFILL, false)) return
        db.withTransaction {
            for (a in dao.accountsNow()) {
                if (a.channel != Channel.INSTAGRAM || a.personId == null) continue
                val handle = igHandleOf(a.displayName) ?: continue
                val p = dao.personNow(a.personId) ?: continue
                if (handle !in p.igUsernames) dao.update(p.withIgUsernames(p.igUsernames + handle))
            }
        }
        prefs.edit().putBoolean(KEY_IG_BACKFILL, true).apply()
    }

    suspend fun setAccountFlags(accountId: Long, isGroup: Boolean, ignored: Boolean) {
        val a = dao.accountNow(accountId) ?: return
        dao.update(a.copy(isGroup = isGroup, ignored = ignored))
        if (isGroup || ignored) dev.pcrm.notif.Reminders.clearMatch(ctx, accountId)
    }

    // ---- Import from the phone ----

    suspend fun importAll(): ImportResult = importLock.withLock {
        runCatching { backfillIgUsernames() }
        val contacts = if (has(Manifest.permission.READ_CONTACTS)) importContacts() else 0
        val calls = if (has(Manifest.permission.READ_CALL_LOG)) importCalls() else 0
        val sms = when {
            !has(Manifest.permission.READ_SMS) -> 0
            Settings.get(ctx).detectMessages.value -> importSms()
            // Off: nothing is read, and turning it back on starts from then rather than logging the messages in between.
            else -> { prefs.edit().putLong(KEY_SMS, System.currentTimeMillis()).apply(); 0 }
        }
        ImportResult(contacts, calls, sms)
    }

    /** The phone's country, for formatting numbers that have no country code. */
    private val country: String
        get() = ctx.getSystemService(android.telephony.TelephonyManager::class.java)?.networkCountryIso?.uppercase()?.ifEmpty { null }
            ?: java.util.Locale.getDefault().country

    private data class RawContact(
        val lookup: String, val name: String, val photo: String?,
        val phones: MutableList<Pair<String, String>> = ArrayList(), var birthday: String? = null,
        var nickname: String = "",
        val dates: MutableList<Pair<String, String>> = ArrayList(),
    )

    private suspend fun importContacts(): Int {
        val raw = LinkedHashMap<Long, RawContact>()
        ctx.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(
                ContactsContract.Contacts._ID, ContactsContract.Contacts.LOOKUP_KEY,
                ContactsContract.Contacts.DISPLAY_NAME_PRIMARY, ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                // A contact named only by its number reads better spaced out as the phone shows numbers.
                val name = c.getString(2)?.trim().orEmpty().let { n ->
                    if (isNumberName(n)) android.telephony.PhoneNumberUtils.formatNumber(n, country) ?: n else n
                }
                val lookup = c.getString(1)
                if (name.isEmpty() || lookup == null) continue
                raw[c.getLong(0)] = RawContact(lookup, name, c.getString(3))
            }
        }
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID, ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.LABEL,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val number = c.getString(1) ?: continue
                val label = ContactsContract.CommonDataKinds.Phone.getTypeLabel(ctx.resources, c.getInt(2), c.getString(3)).toString()
                val list = raw[c.getLong(0)]?.phones ?: continue
                if (list.none { numberSuffix(it.first) == numberSuffix(number) }) list += number to label
            }
        }
        ctx.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.CommonDataKinds.Event.START_DATE, ContactsContract.CommonDataKinds.Event.TYPE, ContactsContract.CommonDataKinds.Event.LABEL),
            "${ContactsContract.Data.MIMETYPE} = ?", arrayOf(ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val rc = raw[c.getLong(0)] ?: continue
                val date = dateKey(c.getString(1)) ?: continue
                val type = c.getInt(2)
                if (type == ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY) {
                    // A contact merged from two accounts can list the birthday twice; keep the one with a year.
                    if (rc.birthday == null || date.length > rc.birthday!!.length) rc.birthday = date
                } else {
                    val label = when (type) {
                        ContactsContract.CommonDataKinds.Event.TYPE_ANNIVERSARY -> "Anniversary"
                        ContactsContract.CommonDataKinds.Event.TYPE_CUSTOM -> c.getString(3)?.trim().orEmpty().ifBlank { "Date" }
                        else -> "Date"
                    }
                    rc.dates += label to date
                }
            }
        }
        ctx.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.CommonDataKinds.Nickname.NAME),
            "${ContactsContract.Data.MIMETYPE} = ?", arrayOf(ContactsContract.CommonDataKinds.Nickname.CONTENT_ITEM_TYPE), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val rc = raw[c.getLong(0)] ?: continue
                val nick = c.getString(1)?.trim().orEmpty()
                // A contact merged from two accounts can carry more than one nickname; keep them all.
                if (nick.isNotEmpty() && rc.nickname.split(", ").none { it.equals(nick, ignoreCase = true) }) {
                    rc.nickname = if (rc.nickname.isEmpty()) nick else "${rc.nickname}, $nick"
                }
            }
        }

        // Android changes a contact's lookup key when it is linked, unlinked or synced again. Follow the old key to the
        // contact it now belongs to, so the person keeps their tier and history instead of coming back as a second copy.
        // Only worth doing when the phone's set of contacts has changed since the last import: otherwise no key moved,
        // and someone whose contact was deleted would be looked up again on every import for nothing.
        val current = raw.values.associateBy { it.lookup }
        val moved = HashMap<Long, String>()
        val keysNow = current.keys.sorted().hashCode()
        if (prefs.getInt(KEY_CONTACT_KEYS, 0) != keysNow) {
            val phonesOf = dao.phonesNow().groupBy({ it.personId }, { it.suffix })
            val byName by lazy { raw.values.groupBy { it.name.lowercase() } }
            val people = dao.peopleNow()
            val taken = people.mapNotNullTo(HashSet()) { it.lookupKey }
            for (p in people) {
                val key = p.lookupKey ?: continue
                if (key in current) continue
                val found = runCatching {
                    ContactsContract.Contacts.lookupContact(ctx.contentResolver, android.net.Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_LOOKUP_URI, key))
                }.getOrNull()?.let { raw[android.content.ContentUris.parseId(it)] }
                    // Not found that way: the same name with a number in common, but only a contact no one here has
                    // yet. A guess must not fold two people together (two of the same name on a family landline).
                    ?: phonesOf[p.id].orEmpty().toSet().let { mine ->
                        if (mine.isEmpty()) null
                        else byName[p.name.lowercase()].orEmpty().singleOrNull { rc -> rc.phones.any { numberSuffix(it.first) in mine } }
                            ?.takeIf { rc -> rc.lookup !in taken }
                    }
                if (found != null && found.lookup != key) moved[p.id] = found.lookup
            }
        }

        var phonesChanged = false
        db.withTransaction {
            for ((id, key) in moved) {
                val keep = dao.personNow(id) ?: continue
                val copy = dao.personByLookup(key)
                if (copy != null && copy.id != id) mergeInto(copy, keep)
                dao.setLookup(id, key)
            }
            val byLookup = dao.peopleNow().filter { it.lookupKey != null }.associateBy { it.lookupKey!! }
            val phonesBy = dao.phonesNow().groupBy { it.personId }
            for (rc in raw.values) {
                val existing = byLookup[rc.lookup]
                val dates = encodeDates(rc.dates)
                val id = if (existing == null) {
                    dao.insert(Person(lookupKey = rc.lookup, name = rc.name, nickname = rc.nickname, photoUri = rc.photo, birthday = rc.birthday, dates = dates))
                } else {
                    if (existing.name != rc.name || existing.nickname != rc.nickname || existing.photoUri != rc.photo || existing.birthday != rc.birthday || existing.dates != dates) {
                        dao.update(existing.copy(name = rc.name, nickname = rc.nickname, photoUri = rc.photo, birthday = rc.birthday, dates = dates))
                    }
                    existing.id
                }
                val old = phonesBy[id].orEmpty().map { it.number }.toSet()
                if (old != rc.phones.map { it.first }.toSet()) {
                    phonesChanged = true
                    dao.deletePhones(id)
                    dao.insertPhones(rc.phones.map { Phone(personId = id, number = it.first, suffix = numberSuffix(it.first), label = it.second) })
                }
            }
        }
        // New numbers may match calls and messages that were skipped before, so read those logs again.
        if (phonesChanged) prefs.edit().remove(KEY_CALLS).remove(KEY_SMS).apply()
        prefs.edit().putInt(KEY_CONTACT_KEYS, keysNow).apply()
        return raw.size
    }

    /** Folds a second copy of someone into the first: history, plans, reminders and linked chats move over, and
     *  anything [into] leaves empty is taken from [from]. Call inside a transaction. */
    private suspend fun mergeInto(from: Person, into: Person) {
        fun join(a: String, b: String) = listOf(a, b).map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")
        dao.movePerson(from.id, into.id)
        dao.update(
            into.withIgUsernames(into.igUsernames + from.igUsernames).copy(
                tierId = into.tierId ?: from.tierId,
                tieredAt = if (into.tierId != null) into.tieredAt else from.tieredAt,
                note = join(into.note, from.note),
                nextTime = join(into.nextTime, from.nextTime),
                cadenceDays = into.cadenceDays ?: from.cadenceDays,
                pausedUntil = maxOf(into.pausedUntil, from.pausedUntil),
                skipped = into.skipped && from.skipped,
            )
        )
        dao.recomputeLast(into.id)
        sync.merged(from.uid, into.uid)
    }

    private suspend fun importCalls(): Int {
        val since = prefs.getLong(KEY_CALLS, 0)
        val bySuffix = dao.phonesNow().associate { it.suffix to it.personId }
        val rows = ArrayList<Interaction>()
        var newest = since
        ctx.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
            "${CallLog.Calls.DATE} > ?", arrayOf(since.toString()), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val date = c.getLong(3)
                newest = maxOf(newest, date)
                val personId = bySuffix[numberSuffix(c.getString(1) ?: continue)] ?: continue
                val direction = when (c.getInt(2)) {
                    // An outgoing call only counts as contact if it connected.
                    CallLog.Calls.OUTGOING_TYPE -> if (c.getLong(4) > 0) Direction.OUT else continue
                    CallLog.Calls.INCOMING_TYPE -> Direction.IN
                    CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE, CallLog.Calls.VOICEMAIL_TYPE -> Direction.MISSED
                    else -> continue
                }
                rows += Interaction(
                    personId = personId, channel = Channel.CALL, direction = direction, at = date,
                    source = Source.CALL_LOG, extKey = "call:${c.getLong(0)}", durationSec = c.getLong(4).takeIf { it > 0 },
                )
            }
        }
        store(rows)
        // Not the first read, which brings in the whole history.
        if (since > 0) rows.forEach { FeatureLog.log(ctx, FeatureLog.Feature.CALL_LOG, "${dao.personNow(it.personId!!)?.name} · ${it.direction.name.lowercase()}" + (it.durationSec?.let { d -> " · ${d}s" } ?: "")) }
        prefs.edit().putLong(KEY_CALLS, newest).apply()
        return rows.size
    }

    private suspend fun importSms(): Int {
        val since = prefs.getLong(KEY_SMS, 0)
        val bySuffix = dao.phonesNow().associate { it.suffix to it.personId }
        val rows = ArrayList<Interaction>()
        var newest = since
        // Only the columns below are read; the message body is never requested.
        ctx.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.TYPE, Telephony.Sms.DATE),
            "${Telephony.Sms.DATE} > ?", arrayOf(since.toString()), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val date = c.getLong(3)
                newest = maxOf(newest, date)
                val personId = bySuffix[numberSuffix(c.getString(1) ?: continue)] ?: continue
                val direction = when (c.getInt(2)) {
                    Telephony.Sms.MESSAGE_TYPE_INBOX -> Direction.IN
                    Telephony.Sms.MESSAGE_TYPE_SENT -> Direction.OUT
                    else -> continue
                }
                rows += Interaction(
                    personId = personId, channel = Channel.SMS, direction = direction, at = date,
                    source = Source.SMS_LOG, extKey = "sms:${c.getLong(0)}",
                )
            }
        }
        store(rows)
        if (since > 0) rows.forEach { FeatureLog.log(ctx, FeatureLog.Feature.SMS_LOG, "${dao.personNow(it.personId!!)?.name} · ${it.direction.name.lowercase()}") }
        prefs.edit().putLong(KEY_SMS, newest).apply()
        return rows.size
    }

    private suspend fun store(rows: List<Interaction>) {
        if (rows.isEmpty()) return
        db.withTransaction {
            rows.forEach { dao.insert(it) }
            rows.filter { it.direction == Direction.OUT || (it.direction == Direction.IN && it.channel == Channel.CALL) }.mapNotNull { it.personId }.toSet().forEach { dao.recomputeLast(it) }
        }
    }

    companion object {
        private const val KEY_CALLS = "calls_since"
        private const val KEY_CONTACT_KEYS = "contact_keys"
        private const val KEY_SMS = "sms_since"
        private const val KEY_PROMPTED = "call_prompted"
        private const val KEY_IG_BACKFILL = "ig_backfill"

        @Volatile
        private var instance: Repo? = null

        fun get(ctx: Context): Repo = instance ?: synchronized(this) {
            instance ?: Repo(ctx.applicationContext).also { instance = it }
        }
    }
}
