package dev.pcrm.data

import android.Manifest
import android.accounts.Account
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.ContactsContract
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

/** One of the phone's calendars that events can be added to. */
data class PhoneCalendar(val id: Long, val name: String, val account: String)

/** One occurrence of an event in the phone's calendar. [color] is the colour the calendar app shows it in: the event's own, else its calendar's (ARGB). */
data class CalendarEvent(val id: Long, val begin: Long, val end: Long, val title: String, val recurring: Boolean, val color: Int? = null, val description: String = "")

/**
 * Keeps plans and the phone's own calendar in step. It talks only to the calendar store on the phone
 * (the one Google or Samsung Calendar show and sync); the app itself sends nothing anywhere.
 *
 *  - A plan made in the app (or on the computer) gets an event: "Call Hana", "Hang w/ Hana".
 *  - An event you add in the calendar that says who it is with becomes a plan for each of them (see [eventPeople]),
 *    and once it is over a notification asks whether it happened and who was there.
 *  - If you move the event, the plan follows; if you delete it before it starts, the plan is cancelled.
 *  - A plan you cancel in the app has its event removed, if the app wrote that event.
 */
class CalendarSync(private val ctx: Context, db: PcrmDb, private val prefs: SharedPreferences) {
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
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now - back)
            ContentUris.appendId(it, now + ahead)
        }.build()
        runCatching {
            cr.query(
                uri,
                arrayOf(
                    CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
                    CalendarContract.Instances.TITLE, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.RRULE,
                    CalendarContract.Instances.DISPLAY_COLOR, CalendarContract.Instances.DESCRIPTION,
                ),
                // Not the birthdays calendars (Google's, filled from your contacts, or any named Birthdays), whatever their
                // events are called; a "Birthday party" you made yourself, with people in it, is a plan like any other.
                "${CalendarContract.Instances.VISIBLE} = 1 AND IFNULL(${CalendarContract.Instances.OWNER_ACCOUNT}, '') NOT LIKE '%#contacts@group.v.calendar.google.com'" +
                    " AND IFNULL(${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME}, '') NOT LIKE '%birthday%'",
                null, CalendarContract.Instances.BEGIN,
            )?.use { c ->
                while (c.moveToNext()) {
                    val title = c.getString(3)?.trim().orEmpty()
                    if (title.isEmpty()) continue
                    var begin = c.getLong(1)
                    var end = c.getLong(2)
                    if (c.getInt(4) == 1) {
                        // All-day events are stored as UTC midnights; show them on the local day.
                        fun local(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        begin = local(begin)
                        end = local(end)
                    }
                    out += CalendarEvent(c.getLong(0), begin, end, title, !c.getString(5).isNullOrEmpty(), if (c.isNull(6)) null else c.getInt(6), c.getString(7).orEmpty())
                }
            }
        }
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

    private class Stored(val begin: Long, val end: Long, val recurring: Boolean, val allDay: Boolean, val title: String)

    /** The event as stored, or null if it has been deleted. Throws if the calendar cannot be asked, which is not the same as deleted. */
    private fun stored(eventId: Long): Stored? = (cr.query(
        ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
        arrayOf(CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND, CalendarContract.Events.RRULE, CalendarContract.Events.DELETED, CalendarContract.Events.ALL_DAY, CalendarContract.Events.TITLE),
        null, null, null,
    ) ?: throw IllegalStateException("The calendar is not available.")).use { c ->
        if (!c.moveToFirst() || c.getInt(3) == 1) null
        else Stored(c.getLong(0), if (c.isNull(1)) c.getLong(0) else c.getLong(1), !c.getString(2).isNullOrEmpty(), c.getInt(4) == 1, c.getString(5)?.trim().orEmpty())
    }

    /** Which people each event's guests are, by email address, and how many guests it has. */
    private suspend fun guests(eventIds: Collection<Long>): Map<Long, Pair<List<Long>, Int>> {
        if (eventIds.isEmpty() || ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyMap()
        val byLookup = dao.peopleNow().filter { it.lookupKey != null }.associate { it.lookupKey!! to it.id }
        val byEmail = HashMap<String, Long>()
        cr.query(
            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS, ContactsContract.CommonDataKinds.Email.LOOKUP_KEY), null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val email = c.getString(0)?.trim()?.lowercase() ?: continue
                byLookup[c.getString(1) ?: continue]?.let { byEmail[email] = it }
            }
        }
        val people = HashMap<Long, MutableList<Long>>()
        val counts = HashMap<Long, Int>()
        for (chunk in eventIds.distinct().chunked(200)) {
            cr.query(
                CalendarContract.Attendees.CONTENT_URI,
                arrayOf(CalendarContract.Attendees.EVENT_ID, CalendarContract.Attendees.ATTENDEE_EMAIL),
                "${CalendarContract.Attendees.EVENT_ID} IN (${chunk.joinToString(",")})", null, null,
            )?.use { c ->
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

    /** One pass over the plans and the calendar. Safe to run often; does nothing without calendar access. */
    suspend fun run(now: Long = System.currentTimeMillis()) = lock.withLock {
        // A planned call that the call log shows took place needs no question.
        for (plan in dao.plansNow()) {
            if (plan.state == PlanState.OPEN && plan.kind == PlanKind.CALL && plan.at <= now &&
                dao.callsBetween(plan.personId, plan.at - 60 * 60_000, plan.endAt + 2 * 60 * 60_000) > 0
            ) dao.update(plan.copy(state = PlanState.DONE))
        }
        if (!allowed()) return@withLock
        val events = events(now)

        for (plan in dao.plansNow()) {
            val eventId = plan.eventId
            if (eventId != null) {
                val ev = runCatching { stored(eventId) }.getOrElse { continue }
                when {
                    // Cancelled here: take the app's own event out of the calendar.
                    plan.state == PlanState.NO -> if (plan.ours && plan.at > now && ev != null) {
                        runCatching { cr.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId), null, null) }
                        dao.update(plan.copy(eventId = null))
                    }
                    // Deleted in the calendar before it began: cancelled.
                    ev == null -> if (plan.state == PlanState.OPEN && plan.endAt > now) dao.update(plan.copy(state = PlanState.NO, eventId = null))
                    // Moved in the calendar, or on another device: whichever changed since the two last agreed wins.
                    plan.state == PlanState.OPEN && !ev.recurring && !ev.allDay && (ev.begin != plan.at || ev.end != plan.endAt) ->
                        when (timeWinner(plan.at, plan.endAt, ev.begin, ev.end, baseline(plan), plan.ours)) {
                            TimeWinner.EVENT -> dao.update(plan.copy(at = ev.begin, endAt = maxOf(ev.end, ev.begin))).also { setBaseline(plan, ev.begin, ev.end) }
                            TimeWinner.PLAN -> if (writeTime(eventId, plan.at, plan.endAt)) setBaseline(plan, plan.at, plan.endAt)
                        }
                    // Renamed in the calendar: a plan the app did not write follows the new title.
                    plan.state == PlanState.OPEN && !plan.ours && ev.title.isNotEmpty() && ev.title != plan.title ->
                        dao.update(plan.copy(title = ev.title))
                    // Plan and event agree: remember it, so a later change can be told apart.
                    !ev.recurring && !ev.allDay && ev.begin == plan.at && ev.end == plan.endAt -> setBaseline(plan, ev.begin, ev.end)
                }
            } else if (plan.state == PlanState.OPEN && plan.endAt > now) {
                // No event on this phone yet: one that matches (after a reinstall, say) is linked, otherwise the app's own plans get one.
                val same = events.firstOrNull { it.begin == plan.at && it.title.equals(plan.title, ignoreCase = true) }
                val id = same?.id ?: if (plan.ours) target()?.let { runCatching { insert(it.id, plan) }.getOrNull() } else null
                if (id != null) {
                    dao.update(plan.copy(eventId = id))
                    setBaseline(plan, plan.at, plan.endAt)
                }
            }
        }

        if (!pickUp) return@withLock
        val plans = dao.plansNow()
        EventAsks.prune(ctx, now)
        refreshAsks(now)
        val asked = EventAsks.all(ctx)
        val live = events.filter { it.end > now - DAY_MS }
        if (live.isEmpty()) return@withLock
        val people = dao.peopleNow()
        val guestsRead = runCatching { guests(live.map { it.id }) }
        val guests = guestsRead.getOrDefault(emptyMap())
        // Guest lists are only trusted to drop someone when they were really read.
        val trustGuests = guestsRead.isSuccess && ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        for (ev in live) {
            val (who, count) = guests[ev.id] ?: (emptyList<Long>() to 0)
            val match = eventPeople(ev.title, ev.description, who, count, people)
            val have = plans.filter { it.isFor(ev) }
            // An event with no plans whose question is already waiting is not picked up again.
            if (have.isEmpty() && EventAsks.key(ev.id, ev.begin) in asked) continue
            if (match != null) {
                // One plan per person, all linked to the same event; people added to the event later get theirs too.
                // Someone who already has a plan for it, answered or cancelled, is left as it is.
                for (p in match.people) if (have.none { it.personId == p.id }) {
                    val plan = Plan(personId = p.id, kind = match.kind, at = ev.begin, endAt = ev.end, title = ev.title, ours = false, eventId = ev.id)
                    markPicked(plan)
                    dao.insert(plan)
                }
                // Names it could not settle are asked about in the same notification, once.
                if (match.asks.isNotEmpty() && EventAsks.key(ev.id, ev.begin) !in asked) EventAsks.put(ctx, EventAsks.Entry(
                    EventAsks.key(ev.id, ev.begin), ev.title, ev.begin, ev.end, match.kind,
                    match.asks.map { a -> EventAsks.Ask(a.name, a.candidates.map { it.id }) },
                ))
            }
            // Taken off the event since it was picked up: that plan is cancelled, if the app made it and it has not begun.
            // People added by hand in the app are never touched.
            if (trustGuests && ev.begin > now) {
                val keep = match?.people?.mapTo(HashSet()) { it.id }.orEmpty() + match?.asks.orEmpty().flatMap { a -> a.candidates.map { it.id } }
                for (pl in have) if (pl.state == PlanState.OPEN && pickedUp(pl) && pl.personId !in keep) dao.update(pl.copy(state = PlanState.NO))
            }
        }
    }

    /**
     * Questions kept for events (see [EventAsks]) follow the event: one that was deleted or moved is forgotten (a moved
     * event is picked up again at its new time), and a renamed or lengthened one is updated. Otherwise "Did it happen?"
     * is asked about an event as it used to be. Repeating events are left alone, as their stored time is the series'.
     */
    private fun refreshAsks(now: Long) {
        for (q in EventAsks.all(ctx).values) {
            val id = q.key.takeIf { it.startsWith("e") }?.substring(1)?.substringBefore(':')?.toLongOrNull() ?: continue
            val ev = runCatching { stored(id) }.getOrElse { continue }
            when {
                ev == null || (!ev.recurring && !ev.allDay && ev.begin != q.at) -> EventAsks.remove(ctx, q.key)
                !ev.recurring && !ev.allDay && (ev.title != q.title || ev.end != q.end) && ev.title.isNotEmpty() ->
                    EventAsks.put(ctx, q.copy(title = ev.title, end = maxOf(ev.end, ev.begin)))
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

/** True for the plan linked to this event, and for one that came through sync and plainly is the same thing. */
internal fun Plan.isFor(ev: CalendarEvent) =
    if (eventId != null) eventId == ev.id && (!ev.recurring || at == ev.begin) else at == ev.begin && title.equals(ev.title, ignoreCase = true)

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
