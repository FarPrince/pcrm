package dev.pcrm.data

import android.Manifest
import android.accounts.Account
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.ContactsContract
import androidx.room.withTransaction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone
import kotlin.math.abs

/** One of the phone's calendars that events can be added to. */
data class PhoneCalendar(val id: Long, val name: String, val account: String)

/**
 * One occurrence of an event in the phone's calendar. [color] is the colour the calendar app shows it in: the event's own, else its calendar's (ARGB).
 * [original]: for one time of a repeating event that was changed by itself, the repeating event's id and when it would have begun.
 */
data class CalendarEvent(
    val id: Long, val begin: Long, val end: Long, val title: String, val recurring: Boolean, val color: Int? = null, val description: String = "",
    val original: Pair<Long, Long>? = null,
)

/** An event as the calendar has it now, in local times; for a repeating one, the occurrence asked about. */
internal data class EventNow(
    val id: Long, val begin: Long, val end: Long, val title: String,
    val recurring: Boolean = false, val allDay: Boolean = false, val calendarId: Long = 0,
)

/**
 * Keeps plans and the phone's own calendar in step. It talks only to the calendar store on the phone
 * (the one Google or Samsung Calendar show and sync); the app itself sends nothing anywhere.
 *
 *  - A plan made in the app (or on the computer) gets an event: "Call Hana", "Hang w/ Hana".
 *  - An event you add in the calendar that says who it is with becomes a plan for each of them (see [eventPeople]),
 *    and once it is over a notification asks whether it happened and who was there.
 *  - If you move or rename the event, the plan follows; if you delete it before the plan is answered, the plan is cancelled.
 *  - A plan you cancel in the app has its event removed, if the app wrote that event.
 */
class CalendarSync(private val ctx: Context, private val db: PcrmDb, private val prefs: SharedPreferences) {
    private val dao = db.dao()
    private val lock = Mutex()
    private val cr get() = ctx.contentResolver

    fun allowed(): Boolean = listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        .all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** Whether events you add in the calendar yourself are picked up as plans. */
    var pickUp: Boolean
        get() = Settings.get(ctx).calendarPickUp.value
        set(v) { Settings.get(ctx).calendarPickUp.value = v }

    /** Calendars events can be added to, the account's main one first. */
    fun calendars(): List<PhoneCalendar> {
        if (!allowed()) return emptyList()
        val out = ArrayList<Pair<PhoneCalendar, Boolean>>()
        runCatching {
            cr.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(
                    CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                    CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.IS_PRIMARY,
                ),
                "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND ${CalendarContract.Calendars.VISIBLE} = 1",
                arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()), null,
            )?.use { c ->
                while (c.moveToNext()) out += PhoneCalendar(c.getLong(0), c.getString(1) ?: "Calendar", c.getString(2).orEmpty()) to (c.getInt(3) == 1)
            }
        }
        return out.sortedByDescending { it.second }.map { it.first }
    }

    /**
     * Asks Android to sync each calendar account with its server (Google, say), so edits made elsewhere reach the phone's
     * copy. It only asks: the sync runs in the background, and the change watcher re-reads the calendar when it lands.
     * The accounts are read from the calendars themselves, so no accounts permission is needed.
     */
    fun requestSync() {
        if (!allowed()) return
        val accounts = HashSet<Pair<String, String>>()
        runCatching {
            cr.query(CalendarContract.Calendars.CONTENT_URI, arrayOf(CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.ACCOUNT_TYPE), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0) ?: continue
                    val type = c.getString(1) ?: continue
                    // Calendars kept only on the phone have no server to sync with.
                    if (type != CalendarContract.ACCOUNT_TYPE_LOCAL) accounts += name to type
                }
            }
        }
        val extras = Bundle().apply {
            putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
            putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
        }
        for ((name, type) in accounts) runCatching { ContentResolver.requestSync(Account(name, type), CalendarContract.AUTHORITY, extras) }
    }

    /** The calendar new events go into: the one you chose, else the first. */
    fun target(): PhoneCalendar? = calendars().let { all -> all.firstOrNull { it.id == prefs.getLong(KEY_CALENDAR, -1) } ?: all.firstOrNull() }

    fun choose(id: Long) = prefs.edit().putLong(KEY_CALENDAR, id).apply()

    /** Events from [back] before [now] to [ahead] after it (two days back to two weeks ahead unless asked), in the
     *  calendars you have switched on. All-day events are given local times. */
    fun events(now: Long, back: Long = 2 * DAY_MS, ahead: Long = 14 * DAY_MS): List<CalendarEvent> {
        if (!allowed()) return emptyList()
        val out = ArrayList<CalendarEvent>()
        val columns = arrayOf(
            CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.TITLE, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.RRULE,
            CalendarContract.Instances.DISPLAY_COLOR, CalendarContract.Instances.DESCRIPTION,
        )
        // Without the second set if a phone's calendar store refuses it: losing track of changed occurrences beats seeing no events.
        fun load(changes: Boolean) {
            out.clear()
            read(
                occurrences(now - back, now + ahead),
                if (changes) columns + arrayOf(CalendarContract.Instances.ORIGINAL_ID, CalendarContract.Instances.ORIGINAL_INSTANCE_TIME) else columns,
                // Not the birthdays calendars (Google's, filled from your contacts, or any named Birthdays), whatever their
                // events are called; a "Birthday party" you made yourself, with people in it, is a plan like any other.
                "${CalendarContract.Instances.VISIBLE} = 1 AND IFNULL(${CalendarContract.Instances.OWNER_ACCOUNT}, '') NOT LIKE '%#contacts@group.v.calendar.google.com'" +
                    " AND IFNULL(${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME}, '') NOT LIKE '%birthday%'" +
                    if (changes) " AND IFNULL(${CalendarContract.Instances.STATUS}, ${CalendarContract.Events.STATUS_CONFIRMED}) != ${CalendarContract.Events.STATUS_CANCELED}" else "",
                CalendarContract.Instances.BEGIN,
            ) { c ->
                while (c.moveToNext()) {
                    val title = c.getString(3)?.trim().orEmpty()
                    if (title.isEmpty()) continue
                    val allDay = c.getInt(4) == 1
                    out += CalendarEvent(
                        c.getLong(0), localTime(c.getLong(1), allDay), localTime(c.getLong(2), allDay), title,
                        !c.getString(5).isNullOrEmpty(), if (c.isNull(6)) null else c.getInt(6), c.getString(7).orEmpty(),
                        if (!changes || c.isNull(8) || c.isNull(9)) null else c.getLong(8) to localTime(c.getLong(9), allDay),
                    )
                }
            }
        }
        runCatching { load(changes = true) }.recoverCatching { load(changes = false) }
        return out
    }

    /**
     * Events to link to [personId] by hand: any not already a plan with them. Each comes with their cancelled plan
     * for it, if there is one, so cancelling by mistake can be put right. By default yesterday to two weeks ahead,
     * every time a repeating event comes; [wide] looks a year back and a year ahead instead, for searching, where a
     * repeating event comes once each way, the next time and the last.
     */
    suspend fun linkable(now: Long, personId: Long, wide: Boolean = false): List<Pair<CalendarEvent, Plan?>> {
        val mine = dao.plansNow().filter { it.personId == personId }
        val found = if (!wide) events(now, back = DAY_MS)
        else {
            val all = events(now, back = 365 * DAY_MS, ahead = 365 * DAY_MS)
            val next = all.filter { it.end > now }.groupBy { it.id }.values.map { it.minBy { e -> e.begin } }
            val nextIds = next.mapTo(HashSet()) { it.id }
            next + all.filter { it.end <= now }.groupBy { it.id }.values.map { it.maxBy { e -> e.begin } }
                .filter { ev -> !ev.recurring || ev.id !in nextIds || ev.end > now - 7 * DAY_MS }
        }
        return found.filter { ev -> mine.none { it.state != PlanState.NO && it.isFor(ev) } }
            .map { ev -> ev to mine.firstOrNull { it.state == PlanState.NO && it.isFor(ev) } }
    }

    /** Reads something from the calendar or contacts. Throws if they cannot be asked, which is not the same as finding nothing. */
    private inline fun <T> read(uri: Uri, columns: Array<String>, where: String? = null, sort: String? = null, take: (Cursor) -> T): T =
        (cr.query(uri, columns, where, null, sort) ?: error("Not available: $uri")).use(take)

    /** Where the calendar lists each time events come between [from] and [to]. */
    private fun occurrences(from: Long, to: Long): Uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
        ContentUris.appendId(it, from)
        ContentUris.appendId(it, to)
    }.build()

    private val eventColumns = arrayOf(
        CalendarContract.Events._ID, CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND, CalendarContract.Events.TITLE,
        CalendarContract.Events.RRULE, CalendarContract.Events.ALL_DAY, CalendarContract.Events.CALENDAR_ID, CalendarContract.Events.STATUS,
        CalendarContract.Events.ORIGINAL_INSTANCE_TIME,
    )

    /** The event in this row of [eventColumns], or null if it was cancelled. */
    private fun eventNow(c: Cursor): EventNow? {
        if (!c.isNull(7) && c.getInt(7) == CalendarContract.Events.STATUS_CANCELED) return null
        val allDay = c.getInt(5) == 1
        val begin = localTime(c.getLong(1), allDay)
        return EventNow(
            c.getLong(0), begin, if (c.isNull(2)) begin else maxOf(localTime(c.getLong(2), allDay), begin), c.getString(3)?.trim().orEmpty(),
            !c.getString(4).isNullOrEmpty(), allDay, c.getLong(6),
        )
    }

    /** The event as stored (a repeating one: its first time), or null if it has been deleted. Throws if the calendar cannot be asked, which is not the same as deleted. */
    private fun stored(eventId: Long): EventNow? {
        read(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId), eventColumns, "${CalendarContract.Events.DELETED} = 0") { c ->
            if (c.moveToFirst()) return eventNow(c)
        }
        // A phone with no calendars at all has had its accounts or its calendar storage cleared; that deletes no event.
        if (read(CalendarContract.Calendars.CONTENT_URI, arrayOf(CalendarContract.Calendars._ID)) { it.count } == 0) error("No calendars.")
        return null
    }

    /**
     * The event as it is now, for the time it was to begin [at]; null if that was deleted. One time of a repeating
     * event that is moved, renamed or changed by itself becomes an event of its own in Android's calendar, so it is
     * looked for there first, then among the times the event still repeats at. Throws if the calendar cannot say.
     */
    private fun current(eventId: Long, at: Long): EventNow? {
        val ev = stored(eventId) ?: return null
        if (!ev.recurring) return ev
        read(
            CalendarContract.Events.CONTENT_URI, eventColumns,
            "${CalendarContract.Events.ORIGINAL_ID} = $eventId AND ${CalendarContract.Events.DELETED} = 0" +
                " AND ${CalendarContract.Events.ORIGINAL_INSTANCE_TIME} BETWEEN ${at - DAY_MS} AND ${at + DAY_MS}",
        ) { c ->
            while (c.moveToNext()) if (sameTime(at, localTime(c.getLong(8), ev.allDay), ev.allDay)) return eventNow(c)
        }
        read(
            occurrences(at - DAY_MS, at + DAY_MS), arrayOf(CalendarContract.Instances.BEGIN, CalendarContract.Instances.END),
            "${CalendarContract.Instances.EVENT_ID} = $eventId",
        ) { c ->
            val times = ArrayList<Pair<Long, Long>>()
            while (c.moveToNext()) times += localTime(c.getLong(0), ev.allDay) to localTime(c.getLong(1), ev.allDay)
            occurrenceFor(at, times, ev.allDay)?.let { (begin, end) -> return ev.copy(begin = begin, end = maxOf(end, begin)) }
        }
        // Android lists no times at all for a calendar it does not keep in sync, so there a missing one means nothing.
        val synced = read(ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, ev.calendarId), arrayOf(CalendarContract.Calendars.SYNC_EVENTS)) { it.moveToFirst() && it.getInt(0) == 1 }
        if (!synced) error("The calendar is not kept in sync.")
        return null
    }

    /** Which people each event's guests are, by email address, and how many guests it has. Throws if they cannot be read. */
    private suspend fun guests(eventIds: Collection<Long>): Map<Long, Pair<List<Long>, Int>> {
        if (eventIds.isEmpty() || ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyMap()
        val byLookup = dao.peopleNow().filter { it.lookupKey != null }.associate { it.lookupKey!! to it.id }
        val byEmail = HashMap<String, Long>()
        read(
            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS, ContactsContract.CommonDataKinds.Email.LOOKUP_KEY),
        ) { c ->
            while (c.moveToNext()) {
                val email = c.getString(0)?.trim()?.lowercase() ?: continue
                byLookup[c.getString(1) ?: continue]?.let { byEmail[email] = it }
            }
        }
        val people = HashMap<Long, MutableList<Long>>()
        val counts = HashMap<Long, Int>()
        for (chunk in eventIds.distinct().chunked(200)) {
            read(
                CalendarContract.Attendees.CONTENT_URI,
                arrayOf(CalendarContract.Attendees.EVENT_ID, CalendarContract.Attendees.ATTENDEE_EMAIL),
                "${CalendarContract.Attendees.EVENT_ID} IN (${chunk.joinToString(",")})",
            ) { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    counts[id] = (counts[id] ?: 0) + 1
                    byEmail[c.getString(1)?.trim()?.lowercase()]?.let { people.getOrPut(id) { ArrayList() } += it }
                }
            }
        }
        return counts.mapValues { (id, n) -> people[id].orEmpty() to n }
    }

    // The times plan and event last agreed on, kept on this phone only (event ids are not shared between devices).
    private fun baseline(plan: Plan): Pair<Long, Long>? =
        prefs.getString(BASE + plan.uid, null)?.split(',')?.takeIf { it.size == 2 }?.let { (a, b) -> (a.toLongOrNull() ?: return null) to (b.toLongOrNull() ?: return null) }

    private fun setBaseline(plan: Plan, at: Long, end: Long) {
        val v = "$at,$end"
        if (prefs.getString(BASE + plan.uid, null) != v) prefs.edit().putString(BASE + plan.uid, v).apply()
    }

    /** Moves the event to the plan's time. False if the calendar refused, so it is tried again next time. */
    private fun writeTime(eventId: Long, at: Long, end: Long): Boolean = runCatching {
        cr.update(
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
            ContentValues().apply { put(CalendarContract.Events.DTSTART, at); put(CalendarContract.Events.DTEND, end) }, null, null,
        ) > 0
    }.getOrDefault(false)

    private fun insert(calendarId: Long, plan: Plan): Long? {
        val uri = cr.insert(
            CalendarContract.Events.CONTENT_URI,
            ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calendarId)
                put(CalendarContract.Events.TITLE, plan.title)
                put(CalendarContract.Events.DTSTART, plan.at)
                put(CalendarContract.Events.DTEND, plan.endAt)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            },
        ) ?: return null
        val id = ContentUris.parseId(uri)
        // A provider-made event has no reminder unless one is added.
        runCatching {
            cr.insert(
                CalendarContract.Reminders.CONTENT_URI,
                ContentValues().apply {
                    put(CalendarContract.Reminders.EVENT_ID, id)
                    put(CalendarContract.Reminders.MINUTES, REMINDER_MINUTES)
                    put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                },
            )
        }
        return id
    }

    /** Saves [next] in place of [plan], unless it was answered or changed while the calendar was being read: then false. */
    private suspend fun save(plan: Plan, next: Plan): Boolean =
        next == plan || db.withTransaction { (dao.planNow(plan.id) == plan).also { same -> if (same) dao.update(next) } }

    /** One pass over the plans and the calendar. Safe to run often; does nothing without calendar access. */
    suspend fun run(now: Long = System.currentTimeMillis()) = lock.withLock {
        // A planned call that the call log shows took place needs no question.
        for (plan in dao.plansNow()) {
            if (plan.state == PlanState.OPEN && plan.kind == PlanKind.CALL && plan.at <= now &&
                dao.callsBetween(plan.personId, plan.at - 60 * 60_000, plan.endAt + 2 * 60 * 60_000) > 0
            ) save(plan, plan.copy(state = PlanState.DONE))
        }
        EventAsks.prune(ctx, now)
        if (!allowed()) return@withLock
        // As far back as "did it happen?" is asked.
        val events = events(now, back = PLAN_ASK_DAYS * DAY_MS)

        val all = dao.plansNow()
        for (plan in all) {
            val eventId = plan.eventId
            // Still ahead, or still being asked about.
            val asking = plan.endAt > now - PLAN_ASK_DAYS * DAY_MS
            if (eventId != null) {
                // Cancelled here while still ahead: the app's own event is to be taken out. Otherwise an answered plan needs nothing.
                val remove = plan.state == PlanState.NO && plan.ours && plan.at > now
                if (plan.state != PlanState.OPEN && !remove) continue
                val base = baseline(plan)
                val ev = runCatching {
                    if (!remove && asking) current(eventId, base?.first ?: plan.at) else stored(eventId)
                }.getOrElse { continue }
                when {
                    remove -> if (ev != null) {
                        runCatching { cr.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId), null, null) }
                        save(plan, plan.copy(eventId = null))
                    }
                    // Deleted in the calendar, however late the phone hears of it: cancelled, unless the same event is there
                    // under a new id (put back, or a repeating event split in two).
                    ev == null -> if (asking) {
                        val again = events.firstOrNull { e -> e.looksLike(plan.at, plan.title) && all.none { it.personId == plan.personId && it.eventId == e.id && it.isFor(e) } }
                        save(plan, if (again != null) plan.copy(endAt = again.end, eventId = again.id) else plan.copy(state = PlanState.NO, eventId = null))
                    }
                    // Long over, and only a repeating event's first time is known: nothing to compare.
                    ev.recurring && !asking -> {}
                    // Moved in the calendar, or on another device: whichever changed since the two last agreed wins. The title follows the calendar.
                    else -> {
                        val next = plan.follow(ev, base)
                        // Not saved: the two have not agreed on anything yet, so the next pass compares them again.
                        if (save(plan, next) && ((next.at == ev.begin && next.endAt == ev.end) || writeTime(ev.id, next.at, next.endAt))) setBaseline(plan, next.at, next.endAt)
                    }
                }
            } else if (plan.state == PlanState.OPEN && plan.endAt > now) {
                // No event on this phone yet: one that matches (after a reinstall, say) is linked, otherwise the app's own plans get one.
                val same = events.firstOrNull { it.looksLike(plan.at, plan.title) }
                val id = same?.id ?: if (plan.ours) target()?.let { runCatching { insert(it.id, plan) }.getOrNull() } else null
                if (id != null) {
                    // Onto the plan as it is now: if it was cancelled meanwhile, the next pass takes the event out again.
                    db.withTransaction { dao.planNow(plan.id)?.let { dao.update(it.copy(eventId = id)) } }
                    setBaseline(plan, plan.at, plan.endAt)
                }
            }
        }

        // Questions kept for events (see [EventAsks]) follow them in the same way, whether or not new events are picked up.
        for (q in EventAsks.known(ctx).values) {
            val id = EventAsks.eventId(q.key) ?: continue
            val ev = runCatching { current(id, q.at) }.getOrElse { continue }
                // Gone, but there under a new id: the question goes on there, answered or not.
                ?: events.firstOrNull { it.looksLike(q.at, q.title) }?.let { EventNow(it.id, it.begin, it.end, it.title) }
            // An answer outlives its event until it is pruned: the event may yet come back, under this id or a new one.
            if (ev == null && q.answered) continue
            EventAsks.replace(ctx, q, ev?.let { q.follow(it, now) })
        }

        if (!pickUp) return@withLock
        val plans = dao.plansNow()
        val known = EventAsks.known(ctx)
        // Recent and coming events, and older ones still being asked about.
        val live = events.filter { ev ->
            ev.end > now - DAY_MS || known[EventAsks.key(ev.id, ev.begin)]?.answered == false ||
                plans.any { it.state == PlanState.OPEN && it.isFor(ev) && pickedUp(it) }
        }
        if (live.isEmpty()) return@withLock
        val people = dao.peopleNow()
        val guestsRead = runCatching { guests(live.map { it.id }) }
        val guests = guestsRead.getOrDefault(emptyMap())
        // Guest lists are only trusted to drop someone when they were really read.
        val trustGuests = guestsRead.isSuccess && ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        for (ev in live) {
            val key = EventAsks.key(ev.id, ev.begin)
            val q = known[key]
            // Already answered: not picked up or asked about again.
            if (q?.answered == true) continue
            val (who, count) = guests[ev.id] ?: (emptyList<Long>() to 0)
            val match = eventPeople(ev.title, ev.description, who, count, people) ?: EventPeople(emptyList(), PlanKind.HANGOUT)
            val have = plans.filter { it.isFor(ev) }
            // One plan per person, all linked to the same event; people added to the event later get theirs too.
            // Someone who already has a plan for it, answered or cancelled, is left as it is, unless it was
            // cancelled only because the event was deleted, and now the event is back.
            for (p in match.people) {
                // An answer holds for the same event under a new id too.
                val theirs = plans.filter { it.personId == p.id && (it.isFor(ev) || (it.state != PlanState.OPEN && ev.looksLike(it.at, it.title))) }
                if (theirs.isEmpty()) {
                    val plan = Plan(personId = p.id, kind = match.kind, at = ev.begin, endAt = ev.end, title = ev.title, ours = false, eventId = ev.id)
                    markPicked(plan)
                    dao.insert(plan)
                } else if (theirs.all { it.state == PlanState.NO && it.eventId == null && pickedUp(it) }) {
                    theirs.last().let { save(it, it.copy(state = PlanState.OPEN, endAt = ev.end, eventId = ev.id)) }
                }
            }
            // Names it could not settle are asked about in the same notification, once; the question keeps to the names the event has now.
            val asks = match.asks.map { a -> EventAsks.Ask(a.name, a.candidates.map { it.id }) }
            if (q == null) {
                if (asks.isNotEmpty()) EventAsks.put(ctx, EventAsks.Entry(key, ev.title, ev.begin, ev.end, match.kind, asks))
            } else if (guestsRead.isSuccess) EventAsks.replace(ctx, q, if (asks.isEmpty()) null else q.copy(kind = match.kind, asks = asks))
            // Taken off the event since it was picked up: that plan is cancelled, if the app made it and it is not answered yet.
            // People added by hand in the app are never touched.
            if (trustGuests) {
                val keep = match.people.mapTo(HashSet()) { it.id } + asks.flatMap { it.candidates }
                for (pl in have) if (pl.state == PlanState.OPEN && pickedUp(pl) && pl.personId !in keep) save(pl, pl.copy(state = PlanState.NO))
            }
        }
    }

    private fun markPicked(plan: Plan) = prefs.edit().putBoolean(PICKED + plan.uid, true).apply()
    private fun pickedUp(plan: Plan) = prefs.getBoolean(PICKED + plan.uid, false)

    companion object {
        private const val PICKED = "cal_picked_"
        private const val KEY_CALENDAR = "cal_id"
        const val REMINDER_MINUTES = 15
        private const val BASE = "cal_base_"
    }
}

/** True for the plan linked to this event, or to the repeating event it was one time of, and for one that came through sync and plainly is the same thing. */
internal fun Plan.isFor(ev: CalendarEvent) =
    if (eventId != null) (eventId == ev.id && (!ev.recurring || at == ev.begin)) || ev.original == eventId to at
    else ev.looksLike(at, title)

/** Whether this plainly is the event that began [at] under [title], whatever its id. */
internal fun CalendarEvent.looksLike(at: Long, title: String) = begin == at && this.title.equals(title, ignoreCase = true)

/** All-day events are stored as UTC midnights; this is the start of the same day here. */
internal fun localDay(utc: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
    Instant.ofEpochMilli(utc).atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

/** A time as the calendar stores it, in local time. */
internal fun localTime(ms: Long, allDay: Boolean): Long = if (allDay) localDay(ms) else ms

/** Whether a time of a repeating event is the one noted as [at]. An all-day one may have been noted in another time zone. */
internal fun sameTime(at: Long, begin: Long, allDay: Boolean) = if (allDay) abs(at - begin) < 20 * 60 * 60_000L else at == begin

/**
 * Which of a repeating event's [times] (begin and end) is the one noted as [at]: the same time, else the nearest less
 * than half a day off, as when every time of it was moved by an hour. Null if that time was deleted.
 */
internal fun occurrenceFor(at: Long, times: List<Pair<Long, Long>>, allDay: Boolean): Pair<Long, Long>? =
    times.firstOrNull { sameTime(at, it.first, allDay) } ?: times.filter { abs(it.first - at) < DAY_MS / 2 }.minByOrNull { abs(it.first - at) }

/** An open plan brought in line with its event as it is now. Only its time can win over the event's, see [timeWinner]. */
internal fun Plan.follow(ev: EventNow, base: Pair<Long, Long>?): Plan {
    // A repeating or all-day event is never moved from here: that would move every time of it, or give it hours.
    val mayWrite = ours && !ev.recurring && !ev.allDay
    val (begin, end) = if (timeWinner(at, endAt, ev.begin, ev.end, base, mayWrite) == TimeWinner.PLAN) at to endAt else ev.begin to ev.end
    return copy(eventId = ev.id, at = begin, endAt = end, title = ev.title.ifEmpty { title })
}

enum class TimeWinner { PLAN, EVENT }

/**
 * Which side's time to keep when a plan and its calendar event differ. [base] is the time they last agreed on (null if
 * never recorded). A change on only one side since then wins: the event's, or the plan's (from another device) when
 * the app may write to the event. If both moved, or the app may not write, or nothing is recorded, the calendar wins:
 * a calendar edit is the user's explicit, latest action, and the calendar keeps no edit time to compare with.
 */
fun timeWinner(planAt: Long, planEnd: Long, evBegin: Long, evEnd: Long, base: Pair<Long, Long>?, mayWrite: Boolean): TimeWinner {
    if (base == null || !mayWrite) return TimeWinner.EVENT
    val planMoved = planAt != base.first || planEnd != base.second
    val eventMoved = evBegin != base.first || evEnd != base.second
    return if (planMoved && !eventMoved) TimeWinner.PLAN else TimeWinner.EVENT
}
