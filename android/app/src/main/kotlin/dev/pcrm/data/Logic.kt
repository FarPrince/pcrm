package dev.pcrm.data

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Pure rules, kept free of Android classes so they can be unit tested. */

const val DAY_MS = 24L * 60 * 60 * 1000

/** Last 9 digits of a phone number; enough to match "+1 (555) 010-0188" with "5550100188". */
fun numberSuffix(raw: String): String {
    val d = raw.filter { it.isDigit() }
    return if (d.length <= 9) d else d.takeLast(9)
}

/** True when a notification title is a bare phone number rather than a saved name. */
fun looksLikeNumber(s: String): Boolean {
    val digits = s.count { it.isDigit() }
    return digits >= 7 && s.all { it.isDigit() || it in "+-()  " }
}

/** Queue order inside a tier: longest since you contacted them first, then by name. Paused people go last. */
fun queueOrder(people: List<Person>, now: Long = System.currentTimeMillis()): List<Person> =
    people.sortedWith(compareBy<Person> { now < it.pausedUntil }.thenBy { it.queueStamp }.thenBy { it.name.lowercase() })

/**
 * Days between contacts that apply to this person: their own setting, else the tier's. 0 means none.
 * With [CADENCE_AUTO] it follows how often you really talk, falling back to the tier until there is enough history.
 */
fun cadenceDays(p: Person, tier: Tier?): Int = when (val own = p.cadenceDays) {
    null -> tier?.cadenceDays ?: 0
    CADENCE_AUTO -> p.rhythmDays?.let(::autoCadence) ?: tier?.cadenceDays ?: 0
    else -> own
}

/** "Longer than usual": half as long again as the usual gap, and never under three days. */
fun autoCadence(rhythm: Int): Int = maxOf(3, (rhythm * 3 + 1) / 2)

/**
 * How many days usually pass between the days you talk to someone: the middle gap over the last year.
 * [times] are the moments you contacted them or took their call. Null with fewer than four such days.
 */
fun rhythmDays(times: List<Long>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Int? {
    val days = yearDays(times, now, zone)
    return if (days.size < 4) null else middleGap(days)
}

/** The distinct calendar days (as epoch days, oldest first) among [times] in the year up to [now]. */
private fun yearDays(times: List<Long>, now: Long, zone: ZoneId): List<Long> =
    times.filter { it > now - 365 * DAY_MS && it <= now }
        .map { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toEpochDay() }.distinct().sorted()

/** The middle of the gaps between consecutive [days]. */
private fun middleGap(days: List<Long>): Int {
    val gaps = days.zipWithNext { a, b -> (b - a).toInt() }.sorted()
    return gaps[gaps.size / 2]
}

/**
 * How many days usually pass between days you are in touch at all (calls and messages, either way), for
 * suggesting a tier: the middle gap over the last year, or the time since you were last in touch if that
 * is longer. Null with fewer than three such days.
 */
fun touchGap(times: List<Long>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Int? {
    val days = yearDays(times, now, zone)
    if (days.size < 3) return null
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()
    return maxOf(1, middleGap(days), (today - days.last()).toInt())
}

/**
 * The tier whose cadence is nearest to how often you are in touch (nearest by ratio, so 10 days sits between
 * a weekly and a monthly tier closer to weekly). Tiers without a cadence are never suggested, and nothing is
 * suggested when you talk much less often than even the slowest tier asks for.
 */
fun suggestTier(gap: Int?, tiers: List<Tier>): Tier? {
    if (gap == null) return null
    val timed = tiers.filter { it.cadenceDays > 0 }
    if (timed.isEmpty() || gap > 2 * timed.maxOf { it.cadenceDays }) return null
    return timed.minBy { kotlin.math.abs(kotlin.math.ln(it.cadenceDays.toDouble() / gap)) }
}

/** What the cadence counts from: the last contact, or for someone never contacted, when they joined the tier. */
private fun dueFrom(p: Person): Long? = p.lastContactAt ?: p.tieredAt.takeIf { it > 0 }

/** Who is due next and when, among people not yet overdue, for "All caught up". */
fun nextDue(people: List<Person>, tiers: Map<Long, Tier>, now: Long): Pair<Person, Long>? =
    people.mapNotNull { p ->
        val tier = p.tierId?.let { tiers[it] }
        val days = cadenceDays(p, tier)
        val from = dueFrom(p)
        if (days <= 0 || p.skipped || from == null) null else p to maxOf(from + days * DAY_MS, p.pausedUntil)
    }.filter { it.second > now }.minByOrNull { it.second }

fun isOverdue(p: Person, tier: Tier?, now: Long): Boolean {
    val days = cadenceDays(p, tier)
    if (days <= 0 || p.skipped || now < p.pausedUntil) return false
    val from = dueFrom(p) ?: return true
    return now - from > days * DAY_MS
}

/** Days past the cadence, or 0 when not overdue. Never-contacted people with nothing to count from report -1. */
fun daysLate(p: Person, tier: Tier?, now: Long): Int {
    if (!isOverdue(p, tier, now)) return 0
    val from = dueFrom(p) ?: return -1
    return ((now - from - cadenceDays(p, tier) * DAY_MS) / DAY_MS).toInt().coerceAtLeast(1)
}

/** Birthday and date reminders start this many days ahead. */
const val BIRTHDAY_LEAD_DAYS = 3L

/**
 * Turns a contact's date ("1990-04-17", "--04-17" or "04-17") into "yyyy-MM-dd", or "MM-dd" when the
 * year is missing or a placeholder (some apps write 1604 or 0000 for "no year"); null if unreadable.
 */
fun dateKey(raw: String?): String? {
    val m = Regex("""(?:(\d{4})-)?(\d{1,2})-(\d{1,2})$""").find(raw?.trim() ?: return null) ?: return null
    val month = m.groupValues[2].toInt()
    val day = m.groupValues[3].toInt()
    if (month !in 1..12 || day !in 1..31) return null
    val year = m.groupValues[1].toIntOrNull()?.takeIf { it >= 1900 }
    return (if (year != null) "$year-" else "") + "%02d-%02d".format(month, day)
}

/** A date from the phone contact. [date] is "yyyy-MM-dd" or "MM-dd". */
data class DateEntry(val label: String, val date: String, val isBirthday: Boolean = false) {
    val year: Int? get() = if (date.length > 5) date.take(4).toIntOrNull() else null
}

/** Other dates are stored on the person as one "date label" line each. */
fun encodeDates(list: List<Pair<String, String>>): String =
    list.distinct().sortedBy { it.second + it.first }.joinToString("\n") { "${it.second} ${it.first.replace('\n', ' ').trim()}" }

/** The person's birthday (first) and other dates. */
fun personDates(p: Person): List<DateEntry> {
    val out = ArrayList<DateEntry>()
    p.birthday?.let { out += DateEntry("Birthday", it, isBirthday = true) }
    for (line in p.dates.lines()) {
        val date = line.substringBefore(' ')
        if (dateKey(date) == date) out += DateEntry(line.substringAfter(' ', "").ifBlank { "Date" }, date)
    }
    return out
}

/** The next time a date comes round. [years] is the age or anniversary number, when the year is known. */
data class Upcoming(val entry: DateEntry, val on: LocalDate, val days: Int, val years: Int?)

/** The next date this "MM-dd" or "yyyy-MM-dd" falls on, today included. 29 February moves to the 28th in short years. */
fun nextBirthday(date: String, today: LocalDate): LocalDate? {
    val mmdd = date.takeLast(5)
    val month = mmdd.substringBefore('-').toIntOrNull() ?: return null
    val day = mmdd.substringAfter('-').toIntOrNull() ?: return null
    fun inYear(y: Int): LocalDate? = runCatching {
        val first = LocalDate.of(y, month, 1)
        first.withDayOfMonth(minOf(day, first.lengthOfMonth()))
    }.getOrNull()
    val thisYear = inYear(today.year) ?: return null
    return if (thisYear.isBefore(today)) inYear(today.year + 1) else thisYear
}

fun upcoming(entry: DateEntry, today: LocalDate): Upcoming? {
    val on = nextBirthday(entry.date, today) ?: return null
    val years = entry.year?.let { on.year - it }?.takeIf { it > 0 }
    return Upcoming(entry, on, (on.toEpochDay() - today.toEpochDay()).toInt(), years)
}

fun upcomingDates(p: Person, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<Upcoming> {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return personDates(p).mapNotNull { upcoming(it, today) }
}

/** Days until the person's next birthday (0 = today), or null if no birthday is known. */
fun daysToBirthday(p: Person, now: Long, zone: ZoneId = ZoneId.systemDefault()): Int? =
    upcomingDates(p, now, zone).firstOrNull { it.entry.isBirthday }?.days

private fun whenText(days: Int) = when (days) {
    0 -> "today"
    1 -> "tomorrow"
    else -> "in $days days"
}

private fun yearsText(n: Int) = if (n == 1) "1 year" else "$n years"

/** One line for the Pending list: "Turns 30 in 2 days", "Birthday tomorrow", "Anniversary today · 10 years". */
fun dateLine(u: Upcoming): String = when {
    u.entry.isBirthday && u.years != null -> "Turns ${u.years} ${whenText(u.days)}"
    u.entry.isBirthday || u.years == null -> "${u.entry.label} ${whenText(u.days)}"
    else -> "${u.entry.label} ${whenText(u.days)} · ${yearsText(u.years)}"
}

/** Under the date on a contact's page: "Birthday · in 12 days · turns 37". */
fun dateRowText(u: Upcoming): String = "${u.entry.label} · ${whenText(u.days)}" + when {
    u.years == null -> ""
    u.entry.isBirthday -> " · turns ${u.years}"
    else -> " · ${yearsText(u.years)}"
}

/** "1 person" or "N people". */
fun peopleCount(n: Int): String = if (n == 1) "1 person" else "$n people"

private val IG_SEPARATORS = Regex("[,\\s]+")

/** Instagram usernames kept in one field, separated by commas or spaces (several accounts for one person). */
fun igHandles(field: String?): List<String> =
    if (field.isNullOrBlank()) emptyList() else field.split(IG_SEPARATORS).map { it.trim().removePrefix("@") }.filter { it.isNotEmpty() }.distinct()

/** The field again after adding or removing a username; null when none is left. */
fun igField(handles: List<String>): String? = handles.distinct().joinToString(", ").ifEmpty { null }

/**
 * The Instagram username in a notification's sender name: "hana.k", "@hana.k", or "Hana Kim (@hana.k)".
 * Null for a plain display name such as "Hana Kim", which is not a username.
 */
fun igHandleOf(name: String): String? {
    val t = name.trim()
    Regex("""\(@([A-Za-z0-9._]{1,30})\)""").find(t)?.let { return it.groupValues[1] }
    return t.removePrefix("@").takeIf { Regex("""[A-Za-z0-9._]{1,30}""").matches(it) }
}

/** Their Instagram usernames, without "@". */
val Person.igUsernames: List<String> get() = igHandles(igUsername)

/** The same person with these Instagram usernames. */
fun Person.withIgUsernames(handles: List<String>): Person = copy(igUsername = igField(handles))

/** Setting: leave people without a tier out of Pending, except what you added yourself. Synced with the computer. */
const val TIERED_ONLY = "tieredOnly"

/** A contact saved with only a number for its name, such as "+1 555-0101". */
fun isNumberName(name: String): Boolean = name.any { it.isDigit() } && name.all { it.isDigit() || it in "+-() ." }

/** Latest timestamps per person, the input to the Pending list. */
data class Latest(
    val personId: Long,
    /** Last contact: anything outgoing, or a call you answered. */
    val lastOut: Long?,
    val lastAnsweredCall: Long?,
    val lastMissed: Long?,
    val lastTextIn: Long?,
    val lastTextInChannel: Channel? = null,
    /** Newest "I need to reply" you added yourself. */
    val lastManualIn: Long? = null,
)

data class PendingItem(
    val person: Person, val kind: PendingKind, val since: Long, val channel: Channel? = null,
    /** For BIRTHDAY and DATE: which date this is about. */
    val date: Upcoming? = null,
    /** For PLAN: the planned call or hangout. */
    val plan: Plan? = null,
) {
    /** Tells apart several dates of one person; see [PendingMark.ref]. */
    val ref: String get() = when (kind) {
        PendingKind.DATE -> date?.entry?.date?.takeLast(5).orEmpty()
        PendingKind.PLAN -> plan?.uid.orEmpty()
        else -> ""
    }
}

data class MarkKey(val personId: Long, val kind: PendingKind, val ref: String = "")

/**
 * Call back: a missed call with no contact (outgoing, or an answered call) after it.
 * Text back: an incoming message with no contact after it.
 * Reach out: past the cadence (the person's own, else the tier's), unless paused.
 * Birthday and other dates: from [BIRTHDAY_LEAD_DAYS] days before the day until it has passed.
 * A dismissed item stays hidden until something newer happens; a snoozed one until its time.
 * Skipped people get no reach-out or date reminders.
 * Plan: a planned call or hangout that has ended and is still unanswered ("did it happen?"), for up to
 * [PLAN_ASK_DAYS] days. While a plan with someone is open they are not asked for under Reach out.
 * With [tieredOnly], people without a tier only show up for what you added yourself: an "I need to reply"
 * and plans. Their missed calls, messages, reach-outs and dates are left out.
 */
fun pendingItems(
    people: List<Person>,
    tiers: Map<Long, Tier>,
    latest: Map<Long, Latest>,
    marks: Map<MarkKey, PendingMark>,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    plans: List<Plan> = emptyList(),
    tieredOnly: Boolean = false,
): List<PendingItem> {
    val out = ArrayList<PendingItem>()
    val open = plans.filter { it.state == PlanState.OPEN && it.endAt > now - PLAN_ASK_DAYS * DAY_MS }.groupBy { it.personId }
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    fun visible(personId: Long, kind: PendingKind, since: Long, ref: String = ""): Boolean {
        val m = marks[MarkKey(personId, kind, ref)] ?: return true
        return since > m.dismissedAt && now >= m.snoozeUntil
    }
    for (p in people) {
        val l = latest[p.id]
        val lastOut = l?.lastOut ?: 0
        val ignored = tieredOnly && p.tierId == null
        val missed = l?.lastMissed
        if (!ignored && missed != null && missed > lastOut && missed > (l.lastAnsweredCall ?: 0) &&
            visible(p.id, PendingKind.CALL_BACK, missed)
        ) out += PendingItem(p, PendingKind.CALL_BACK, missed, Channel.CALL)

        // Someone left out still shows when you said yourself that you need to reply.
        val textIn = if (ignored) l?.lastManualIn else l?.lastTextIn
        if (textIn != null && textIn > lastOut && visible(p.id, PendingKind.TEXT_BACK, textIn)) {
            out += PendingItem(p, PendingKind.TEXT_BACK, textIn, if (textIn == l?.lastTextIn) l?.lastTextInChannel else null)
        }

        val planned = open[p.id].orEmpty()
        planned.filter { it.endAt <= now }.sortedBy { it.at }.forEach {
            out += PendingItem(p, PendingKind.PLAN, it.at, if (it.kind == PlanKind.CALL) Channel.CALL else Channel.IN_PERSON, plan = it)
        }

        if (ignored) continue
        val tier = p.tierId?.let { tiers[it] }
        if (planned.isEmpty() && isOverdue(p, tier, now)) {
            // "since" is the moment they became due, so a dismissal lasts until the next contact.
            val since = (p.lastContactAt ?: 0) + 1
            if (visible(p.id, PendingKind.REACH_OUT, since)) out += PendingItem(p, PendingKind.REACH_OUT, p.lastContactAt ?: 0)
        }

        if (p.skipped) continue
        // "since" is when this year's reminder began, so a dismissal lasts until next year.
        val soon = personDates(p).mapNotNull { upcoming(it, today) }.filter { it.days <= BIRTHDAY_LEAD_DAYS }
        fun add(kind: PendingKind, u: Upcoming) {
            val since = u.on.minusDays(BIRTHDAY_LEAD_DAYS).atStartOfDay(zone).toInstant().toEpochMilli()
            val item = PendingItem(p, kind, since, date = u)
            if (visible(p.id, kind, since, item.ref)) out += item
        }
        soon.firstOrNull { it.entry.isBirthday }?.let { add(PendingKind.BIRTHDAY, it) }
        // Every other date gets its own reminder, nearest first.
        soon.filter { !it.entry.isBirthday }.sortedBy { it.days }.forEach { add(PendingKind.DATE, it) }
    }
    return out
}

// ---- Plans and the calendar ----

/** How long after a plan has ended "did it happen?" keeps being asked. */
const val PLAN_ASK_DAYS = 14L

/** The calendar event's title for a plan made in the app. */
fun planTitle(kind: PlanKind, name: String): String =
    (if (kind == PlanKind.CALL) "Call " else "Hang w/ ") + name.trim().substringBefore(' ')

/** How long a new plan lasts in the calendar. */
fun planLength(kind: PlanKind): Long = if (kind == PlanKind.CALL) 30 * 60_000L else 2 * 60 * 60_000L

/** Plans still ahead or under way, soonest first. */
fun upcomingPlans(plans: List<Plan>, now: Long): List<Plan> =
    plans.filter { it.state == PlanState.OPEN && it.endAt > now }.sortedBy { it.at }

data class EventMatch(val person: Person, val kind: PlanKind)

private val eventLead = Regex(
    """^(?:call|phone|ring|hang w/|hang with|hangout w/|hangout with|hang out with|lunch with|dinner with|coffee with|drinks with|brunch with|meet with|meet|see)\s+(.+)$"""
)

/**
 * Decides whether a calendar event is about one of your people, from its title alone or its guest:
 *  1. the title contains exactly one person's full name;
 *  2. the title is "Call Hana", "Hang w/ Hana", "Lunch with Hana" and so on, and one person (in a tier,
 *     if several share the name) has that first name;
 *  3. the only other guest is someone in a tier ([guests]: people whose email is on the guest list).
 * Anything else, e.g. "Dinner" or a meeting with many guests, is left alone.
 */
/** Birthdays and anniversaries that calendars add from your contacts: dates, not plans to meet. */
private val occasion = Regex("""\b(birthday|bday|b-day|anniversary|geburtstag|cumpleaños|anniversaire|compleanno|verjaardag)\b|🎂|🎉""")

fun isOccasion(title: String): Boolean = occasion.containsMatchIn(title.lowercase())

fun matchEvent(title: String, guests: List<Long>, guestCount: Int, people: List<Person>): EventMatch? {
    if (isOccasion(title)) return null
    val t = title.trim().lowercase()
    val kind = if (Regex("""\b(call|phone|ring)\b""").containsMatchIn(t)) PlanKind.CALL else PlanKind.HANGOUT
    val pool = people.filter { !it.skipped }
    val full = pool.filter { p ->
        p.name.trim().contains(' ') && Regex("""(^|\W)${Regex.escape(p.name.trim().lowercase())}(\W|$)""").containsMatchIn(t)
    }
    if (full.size > 1) return null
    full.singleOrNull()?.let { return EventMatch(it, kind) }
    eventLead.find(t)?.let { m ->
        val who = m.groupValues[1].trim()
        val named = pool.filter { it.name.trim().lowercase().let { n -> n == who || n.substringBefore(' ') == who } }
        (named.filter { it.tierId != null }.singleOrNull() ?: named.singleOrNull())?.let { return EventMatch(it, kind) }
    }
    if (guestCount <= 2) {
        guests.distinct().singleOrNull()?.let { id -> pool.firstOrNull { it.id == id && it.tierId != null } }?.let { return EventMatch(it, kind) }
    }
    return null
}

/** A name in an event that could not be settled alone: who it might be, best first (empty: pick anyone). */
data class NameAsk(val name: String, val candidates: List<Person>)

/** Everyone a calendar event is with, as far as the event says, and the names to ask you about. */
data class EventPeople(val people: List<Person>, val kind: PlanKind, val asks: List<NameAsk> = emptyList())

private val callWords = Regex("""\b(call|phone|ring|facetime|zoom|google meet)\b""")
private val tags = Regex("""<[^>]+>""")
/** "w/ Prithvi, Sarath", "with Aditi and Jan", up to the end of the line or a link. */
private val withList = Regex("""(?:^|[\s(])(?:w/|with)\s*([^\n.;:()\d]+?)(?=\s+(?:https?://|aud\b)|[\n.;:()\d]|$)""", RegexOption.IGNORE_CASE)
/** "Call Julia, Sudhi", "Visit Sarath", "Meet Sarath & Swarup", "Kap visit". */
private val leadList = Regex("""^(?:call|phone|ring|facetime|visit|meet|see|hang(?:\s*out)?)\s+(?!w/|with\b)(.+)$""")
private val trailVisit = Regex("""^(.+?)\s+visit(?:ing)?$""")
private val listSep = Regex("""\s*(?:,|&|\+|\band\b)\s*""")

/**
 * Everyone a name in an event could be: someone whose full name, first name or one of whose nicknames
 * ("Thiyagu/Titu", "Dad") it is, people in a tier first. A trailing "?" is ignored here.
 */
fun peopleNamed(name: String, people: List<Person>): List<Person> {
    val n = name.trim().lowercase().trimEnd('?').trim()
    if (n.length < 2) return emptyList()
    return people.filter { p ->
        !p.skipped && (p.name.trim().lowercase().let { it == n || it.substringBefore(' ') == n } ||
            p.nickname.split('/', ',').any { it.trim().lowercase() == n })
    }.sortedBy { if (it.tierId != null) 0 else 1 }
}

/** The one person a name means, or null when it fits nobody, several people, or ends in "?" (a guess). */
fun personNamed(name: String, people: List<Person>): Person? =
    if (name.trim().endsWith("?")) null else peopleNamed(name, people).singleOrNull()

/**
 * Who a calendar event is with, from everything it says: the rules of [matchEvent], every name in the
 * title ("Call Prithvi & Sarath", "Kap visit", "Drink w/ Cynthia"), every name after "w/" or "with"
 * ("w/ Aditi, Sandhya, Prithvi", in the title or description), and guests who are in a tier.
 * A name that fits exactly one person counts. Any other is asked about when the event is over: one that
 * fits several people, a guess ending in "?", and a name in a "w/" list that fits nobody (a name after
 * "Visit" that fits nobody is taken to be a place). Null when there is nobody and nothing to ask, or for a birthday.
 */
fun eventPeople(title: String, description: String, guests: List<Long>, guestCount: Int, people: List<Person>): EventPeople? {
    if (isOccasion(title)) return null
    val t = title.trim().lowercase()
    val kind = if (callWords.containsMatchIn(t)) PlanKind.CALL else PlanKind.HANGOUT
    val found = LinkedHashMap<Long, Person>()
    matchEvent(title, guests, guestCount, people)?.let { found[it.person.id] = it.person }
    // Original case kept, so a question shows the name as you wrote it.
    val listed = ArrayList<String>()
    val led = ArrayList<String>()
    val desc = description.replace(tags, "\n").replace("&nbsp;", " ").replace("&amp;", "&")
    for (text in listOf(title.trim(), desc)) withList.findAll(text).forEach { listed += it.groupValues[1].split(listSep) }
    (leadList.find(t) ?: trailVisit.find(t))?.let { m -> led += m.groupValues[1].substringBefore(" w/").substringBefore(" with ").split(listSep) }
    val asks = LinkedHashMap<String, NameAsk>()
    fun take(raw: String, fromList: Boolean) {
        val name = raw.trim()
        if (name.trimEnd('?').isBlank()) return
        val hits = peopleNamed(name, people)
        val guess = name.endsWith("?")
        when {
            hits.size == 1 && !guess -> found[hits[0].id] = hits[0]
            hits.size > 1 || guess || fromList -> asks.getOrPut(name.trimEnd('?').trim().lowercase()) { NameAsk(name.replaceFirstChar { it.uppercase() }, hits) }
        }
    }
    listed.forEach { take(it, true) }
    led.forEach { take(it, false) }
    for (id in guests.distinct()) people.firstOrNull { it.id == id && it.tierId != null && !it.skipped }?.let { found[it.id] = it }
    // A name already settled another way (the title rules, a guest) is not asked about.
    val open = asks.values.filter { a -> a.candidates.none { it.id in found } }
    return if (found.isEmpty() && open.isEmpty()) null else EventPeople(found.values.toList(), kind, open)
}

// ---- WhatsApp and Instagram calls, from their notifications ----

/** What a WhatsApp or Instagram call notification says. CONNECTED: a call under way (it has a timer). */
enum class CallNote { RINGING, CALLING, CONNECTED, MISSED }

private val missedCall = Regex("""\bmissed\b.*\bcalls?\b""", RegexOption.IGNORE_CASE)
private val manyMissed = Regex("""^\d+\s+missed""", RegexOption.IGNORE_CASE)
private val incomingCall = Regex("""\b(incoming|is calling you|calling you)\b""", RegexOption.IGNORE_CASE)
private val ongoingCall = Regex("""\b(ongoing|on a call|in call)\b|\b\d{1,2}:\d{2}\b""", RegexOption.IGNORE_CASE)
private val groupCall = Regex("""\bgroup\b""", RegexOption.IGNORE_CASE)

/**
 * Reads a notification from WhatsApp or Instagram as a call, or null if it is not one. [isCall]: Android marks it
 * a call (category, CallStyle or a channel named for calls). [isMessage]: it is a chat message, whose text is
 * someone's words and is never taken for a call ("sorry I missed your call"). [timer]: it shows a running
 * chronometer. [actions]: its button labels. [incoming]: Android marks it as an incoming call (CallStyle), in any language. Summaries such as "3 missed calls" give null. Group calls are
 * read like any other; [isGroupCall] tells them apart.
 */
fun callNote(isCall: Boolean, isMessage: Boolean, title: String, text: String, timer: Boolean, actions: List<String>, incoming: Boolean = false): CallNote? {
    if (isMessage && !isCall) return null
    val all = "$title $text"
    if (manyMissed.containsMatchIn(title)) return null
    if (missedCall.containsMatchIn(all)) return CallNote.MISSED
    if (!isCall) return null
    return when {
        timer || ongoingCall.containsMatchIn(text) -> CallNote.CONNECTED
        incoming || incomingCall.containsMatchIn(all) || actions.any { it.equals("answer", true) || it.equals("accept", true) } -> CallNote.RINGING
        else -> CallNote.CALLING
    }
}

private val messageCount = Regex("""\s*\(\d+ messages?\)$""", RegexOption.IGNORE_CASE)

/** A chat's name without WhatsApp's "(3 messages)" count, so "Family (3 messages)" is still Family. */
fun chatName(s: String): String = s.replace(messageCount, "").trim()

/** A call notification about a group ("Ongoing group voice call"), whose title is the group's name, not a person's. */
fun isGroupCall(title: String, text: String): Boolean = groupCall.containsMatchIn("$title $text")

// ---- Matching a WhatsApp or Instagram name to a contact ----

private val MARKS = Regex("""\p{M}+""")
private val CAMEL = Regex("""(\p{Ll})(\p{Lu})""")
private val NON_LETTERS = Regex("""[^\p{L}]+""")

/**
 * The words in a name or handle, lower case without accents; digits, separators and emoji are dropped:
 * "hana.k_92" gives [hana, k]. With [splitCamel], "HanaSato" gives [hana, sato]; contacts' own names are
 * read without it, so a surname like McDonald stays one word.
 */
fun nameWords(s: String, splitCamel: Boolean = true): List<String> {
    val spaced = if (splitCamel) s.replace(CAMEL, "$1 $2") else s
    return Normalizer.normalize(spaced, Normalizer.Form.NFD).replace(MARKS, "").lowercase()
        .split(NON_LETTERS).filter { it.isNotEmpty() }
}

/**
 * Contacts whose name looks like [display], best first, at most [max]. Plain rules, no model:
 *  4. the same letters once spaces, dots and emoji are gone ("hana_sato", "Hana Sato 🌸", "hanasato");
 *  3. both first and last name appear, in any order ("sato.hana");
 *  2. the first name plus the last name's initial ("hana.k" for Hana Kim), or a handle that starts with the
 *     full name ("hanasato92");
 *  1. the first name alone (three letters or more), or with at most two letters added ("hanaaa_x"), so that
 *     "samsung" does not suggest Sam.
 * Ties go to people in a tier, then to whoever you were in touch with last.
 */
fun nameMatches(display: String, people: List<Person>, max: Int = 3): List<Person> {
    val words = nameWords(display)
    val squashed = words.joinToString("")
    if (squashed.length < 2) return emptyList()
    val scored = people.filter { !it.skipped }.mapNotNull { p ->
        val parts = nameWords(p.name, splitCamel = false)
        if (parts.isEmpty()) return@mapNotNull null
        val first = parts.first()
        val last = parts.drop(1).lastOrNull()
        val full = parts.joinToString("")
        val nicks = p.nickname.split(',').map { nameWords(it, splitCamel = false).joinToString("") }.filter { it.length >= 3 }
        val score = when {
            full == squashed || squashed in nicks -> 4
            last != null && first in words && last in words -> 3
            last != null && first in words && words.any { it.length == 1 && it[0] == last[0] } -> 2
            last != null && squashed.startsWith(full) -> 2
            first.length >= 3 && words.any { it.startsWith(first) && it.length <= first.length + 2 } -> 1
            else -> 0
        }
        if (score == 0) null else p to score
    }
    return scored.sortedWith(
        compareByDescending<Pair<Person, Int>> { it.second }.thenBy { it.first.tierId == null }
            .thenByDescending { it.first.lastContactAt ?: 0 }.thenBy { it.first.name.lowercase() }
    ).map { it.first }.take(max)
}

// ---- Search ----

/** Whether a typed search finds this person by name or nickname. */
fun nameHit(p: Person, query: String): Boolean {
    val q = query.trim()
    return q.isEmpty() || p.name.contains(q, ignoreCase = true) || p.nickname.contains(q, ignoreCase = true)
}

/**
 * Whether a search finds this person: null for no, "" when the name matches, otherwise a short excerpt
 * of the "next time" line, note or reminder that matched.
 */
fun searchHit(p: Person, query: String, reminders: List<String> = emptyList()): String? {
    val q = query.trim()
    if (q.isEmpty() || p.name.contains(q, ignoreCase = true)) return ""
    if (p.nickname.contains(q, ignoreCase = true)) return "Nickname: ${p.nickname}"
    fun excerpt(label: String, text: String): String? {
        val i = text.indexOf(q, ignoreCase = true)
        if (i < 0) return null
        val from = (i - 24).coerceAtLeast(0)
        val to = (i + q.length + 40).coerceAtMost(text.length)
        return label + (if (from > 0) "…" else "") + text.substring(from, to).replace('\n', ' ').trim() + (if (to < text.length) "…" else "")
    }
    return excerpt("Next time: ", p.nextTime) ?: excerpt("Note: ", p.note)
        ?: reminders.firstNotNullOfOrNull { excerpt("Reminder: ", it) }
        ?: p.igUsernames.firstOrNull { it.contains(q.removePrefix("@"), ignoreCase = true) }?.let { "Instagram: @$it" }
}

// ---- Quick log from a typed phrase ----

enum class QuickMode { LOG, REPLY, PLAN }

/** What a typed phrase such as "called Hana yesterday" means. [people] are the likely matches, best first. */
data class QuickLog(val mode: QuickMode, val channel: Channel, val at: Long, val people: List<Person>) {
    val planKind: PlanKind get() = if (channel == Channel.CALL) PlanKind.CALL else PlanKind.HANGOUT
}

private val quickChannels: Map<String, Channel> = buildMap {
    fun add(c: Channel, vararg words: String) = words.forEach { put(it, c) }
    add(Channel.CALL, "call", "called", "calling", "rang", "ring", "phoned", "phone", "spoke", "talked", "facetime", "facetimed")
    add(Channel.SMS, "text", "texted", "sms", "messaged", "message", "msg")
    add(Channel.WHATSAPP, "whatsapp", "whatsapped", "wa")
    add(Channel.INSTAGRAM, "insta", "instagram", "ig", "dm", "dmed")
    add(Channel.IN_PERSON, "met", "meet", "saw", "see", "lunch", "dinner", "coffee", "drinks", "brunch", "breakfast", "hung", "hang", "hangout", "visited", "visit")
    add(Channel.OTHER, "emailed", "email", "mailed", "wrote")
}
private val quickPast = setOf(
    "called", "rang", "phoned", "spoke", "talked", "facetimed", "texted", "messaged", "whatsapped", "dmed",
    "met", "saw", "hung", "visited", "emailed", "mailed", "wrote", "had", "was", "did", "ago", "yesterday", "last",
)
private val quickReply = setOf("reply", "respond", "answer", "owe")
private val quickDays = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
private val quickNumbers = mapOf("a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "couple" to 2, "few" to 3)
private val quickFiller = setOf(
    "with", "to", "on", "at", "the", "of", "i", "and", "back", "need", "in", "via", "for", "from", "my", "me", "by", "out", "w", "up", "get",
    "today", "now", "just", "earlier", "tomorrow", "tonight", "night", "morning", "afternoon", "evening", "noon", "this", "next", "later",
    "day", "days", "week", "weeks", "month", "months", "am", "pm", "them", "him", "her",
) + quickPast + quickReply + quickDays + quickDays.map { it.take(3) } + quickNumbers.keys

/**
 * Reads a phrase such as "called Hana yesterday", "whatsapp Omar 2 days ago", "need to reply to Jo on insta"
 * or "call Hana tomorrow 6pm". Plain rules, no model. Null unless it names a way of contact (or a reply)
 * and at least one person. Something in the future is a plan; anything else is logged.
 */
fun parseQuickLog(text: String, people: List<Person>, now: Long, zone: ZoneId = ZoneId.systemDefault()): QuickLog? {
    val lower = text.lowercase().trim()
    val words = lower.split(Regex("""[^\p{L}\p{N}:]+""")).filter { it.isNotEmpty() }
    if (words.size < 2) return null
    val reply = words.any { it in quickReply } || Regex("""\b(text|write|get) back\b""").containsMatchIn(lower)
    val channel = words.firstNotNullOfOrNull { quickChannels[it] } ?: (if (reply) Channel.SMS else return null)
    val past = words.any { it in quickPast }

    // Which day.
    fun count(s: String) = s.toIntOrNull() ?: quickNumbers[s]
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    var offset: Long? = null
    Regex("""(\d+|[a-z]+)\s+(?:of\s+)?(day|week|month)s?\s+ago""").find(lower)?.let { m ->
        count(m.groupValues[1])?.let { offset = -it * when (m.groupValues[2]) { "day" -> 1L; "week" -> 7L; else -> 30L } }
    }
    Regex("""\bin\s+(\d+|[a-z]+)\s+(day|week)s?\b""").find(lower)?.let { m ->
        count(m.groupValues[1])?.let { offset = it * (if (m.groupValues[2] == "day") 1L else 7L) }
    }
    if (offset == null) offset = when {
        "yesterday" in words || lower.contains("last night") -> -1
        "tomorrow" in words -> 1
        lower.contains("last week") -> -7
        lower.contains("next week") -> 7
        else -> null
    }
    if (offset == null) {
        val day = words.firstNotNullOfOrNull { w -> quickDays.indexOfFirst { it == w || (w.length == 3 && it.startsWith(w)) }.takeIf { it >= 0 } }
        if (day != null) {
            val ahead = ((day + 1 - today.dayOfWeek.value) % 7 + 7) % 7 // days until that weekday; 0 = today
            offset = if (past) -(((7 - ahead) % 7).let { if (it == 0) 7 else it }).toLong() else (if (ahead == 0) 7 else ahead).toLong()
        }
    }

    // What time, if one is given.
    var minutes: Int? = null
    Regex("""\b(\d{1,2})(?::(\d{2}))?\s*(am|pm)\b""").find(lower)?.let { m ->
        val h = m.groupValues[1].toInt() % 12 + if (m.groupValues[3] == "pm") 12 else 0
        minutes = h * 60 + (m.groupValues[2].toIntOrNull() ?: 0)
    }
    if (minutes == null) Regex("""\b(\d{1,2}):(\d{2})\b""").find(lower)?.let { m ->
        if (m.groupValues[1].toInt() < 24 && m.groupValues[2].toInt() < 60) minutes = m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
    }
    if (minutes == null) Regex("""\bat\s+(\d{1,2})\b""").find(lower)?.let { m ->
        val h = m.groupValues[1].toInt()
        if (h in 1..23) minutes = (if (h < 8) h + 12 else h) * 60
    }
    if (minutes == null) minutes = when {
        "noon" in words -> 12 * 60
        "tonight" in words -> 20 * 60
        "evening" in words -> 19 * 60
        "afternoon" in words -> 15 * 60
        "morning" in words -> 9 * 60
        else -> null
    }

    val day = today.plusDays(offset ?: 0)
    fun at(m: Int) = day.atStartOfDay(zone).plusMinutes(m.toLong()).toInstant().toEpochMilli()
    val future = !reply && !past && ((offset ?: 0) > 0 || ((offset ?: 0) == 0L && (("tonight" in words) || "later" in words || (minutes?.let { at(it) > now } == true))))
    val mode = if (reply) QuickMode.REPLY else if (future) QuickMode.PLAN else QuickMode.LOG
    val time = when (mode) {
        QuickMode.REPLY -> now
        QuickMode.PLAN -> at(minutes ?: if (channel == Channel.CALL) 18 * 60 else 19 * 60).let { if (it > now) it else now + 60 * 60_000 }
        QuickMode.LOG -> if (offset == null || offset == 0L) minutes?.let { at(it) }?.takeIf { it < now } ?: now else minOf(at(minutes ?: 12 * 60), now)
    }

    // Who: a full name anywhere in the phrase, else a first name, else the start of one.
    val left = words.filter { it !in quickFiller && it !in quickChannels && it.none(Char::isDigit) }
    val scored = people.mapNotNull { p ->
        val name = p.name.trim().lowercase()
        val first = name.substringBefore(' ')
        val score = when {
            name.contains(' ') && Regex("""(^|[^\p{L}])${Regex.escape(name)}([^\p{L}]|$)""").containsMatchIn(lower) -> 3
            first.length >= 2 && first in left -> 2
            left.any { it.length >= 3 && name.split(' ').any { part -> part.startsWith(it) } } -> 1
            else -> 0
        }
        if (score == 0) null else p to score
    }
    val best = scored.maxOfOrNull { it.second } ?: return null
    val who = scored.filter { it.second == best }.map { it.first }
        .sortedWith(compareBy<Person> { it.tierId == null }.thenByDescending { it.lastContactAt ?: 0 }.thenBy { it.name.lowercase() })
    return QuickLog(mode, channel, time, who.take(4))
}

// ---- Tier colours ----

/**
 * A tier's colour is either a small index into the theme's own colours (0 to 4) or a colour you picked,
 * stored as opaque ARGB (always negative as an Int). Only its hue and saturation are kept: the shades
 * shown are worked out here, light or dark to suit the theme, the way the theme's own colours are.
 */
fun isCustomColor(color: Int?): Boolean = color != null && (color ushr 24) == 0xFF

/** Extra colours offered besides the theme's, as stored values. */
val TIER_PRESETS: List<Int> = listOf(
    // red, orange, amber, lime, green, teal, sky, blue, indigo, purple, pink, brown; the desktop page lists the same.
    0xDF2020, 0xEC6D13, 0xF2B90D, 0x8CCC33, 0x40BF60, 0x33CCB2, 0x26ACD9, 0x2662D9, 0x4539C6, 0x8B39C6, 0xCC33A6, 0xA67959,
).map { it or (0xFF shl 24) }

/** Container and content colour, as ARGB, for a picked colour. */
fun customTierTones(color: Int, dark: Boolean): Pair<Int, Int> {
    val (h, s, _) = argbToHsl(color)
    return if (dark) hslToArgb(h, s * 0.75f, 0.30f) to hslToArgb(h, s, 0.90f)
    else hslToArgb(h, s, 0.87f) to hslToArgb(h, s, 0.16f)
}

fun hslToArgb(h: Float, s: Float, l: Float): Int {
    val c = (1 - kotlin.math.abs(2 * l - 1)) * s
    val hp = ((h % 360 + 360) % 360) / 60f
    val x = c * (1 - kotlin.math.abs(hp % 2 - 1))
    val (r, g, b) = when (hp.toInt()) {
        0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x)
        3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x)
    }
    val m = l - c / 2
    fun ch(v: Float) = ((v + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
}

fun argbToHsl(color: Int): Triple<Float, Float, Float> {
    val r = (color shr 16 and 0xFF) / 255f
    val g = (color shr 8 and 0xFF) / 255f
    val b = (color and 0xFF) / 255f
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val l = (max + min) / 2
    val d = max - min
    if (d == 0f) return Triple(0f, 0f, l)
    val s = d / (1 - kotlin.math.abs(2 * l - 1))
    val h = when (max) {
        r -> 60 * (((g - b) / d) % 6)
        g -> 60 * ((b - r) / d + 2)
        else -> 60 * ((r - g) / d + 4)
    }
    return Triple((h + 360) % 360, s.coerceIn(0f, 1f), l)
}

/** Messages on one channel with one person, each within this long of the next, show as one history entry. */
const val BURST_MS = 30 * 60_000L

/**
 * Groups a newest-first list into bursts: rows with the same [key] where each is at most [BURST_MS] before the
 * next. Rows whose key is null (calls, entries you added yourself) stay on their own. Each burst is newest first,
 * and the bursts come in the order of their newest row, so other people's messages in between do not split one.
 */
fun <T> bursts(rows: List<T>, at: (T) -> Long, key: (T) -> Any?): List<List<T>> {
    val out = ArrayList<MutableList<T>>()
    val open = HashMap<Any, MutableList<T>>()
    for (r in rows) {
        val k = key(r)
        val b = k?.let { open[it] }
        if (b != null && at(b.last()) - at(r) <= BURST_MS) b.add(r)
        else {
            val fresh = mutableListOf(r)
            out.add(fresh)
            if (k != null) open[k] = fresh
        }
    }
    return out
}

/** Only messages that were read from the phone group together; calls, visits and what you added stay single. */
fun groupsAsMessages(channel: Channel, source: Source) =
    channel in listOf(Channel.SMS, Channel.WHATSAPP, Channel.INSTAGRAM, Channel.OTHER) && source != Source.TAP && source != Source.MANUAL

/** "Incoming", "6 incoming", "Conversation · 4 in, 2 out", from the directions in one burst (newest first). */
fun burstLabel(dirs: List<Direction>, single: String): String {
    if (dirs.size == 1) return single
    val inn = dirs.count { it == Direction.IN }
    val out = dirs.count { it == Direction.OUT }
    return when {
        out == 0 -> "$inn incoming"
        inn == 0 -> "$out outgoing"
        else -> "Conversation · $inn in, $out out"
    }
}

/** When a snooze to [day] ends: nine in the morning. */
fun snoozeAt(day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Long = day.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()

/** The one morning notification: a title, its lines, and the overdue people its Snooze button puts off. */
data class Morning(val title: String, val lines: List<String>, val overdue: List<PendingItem>, val dates: List<PendingItem>)

/**
 * What the morning notification says, from what is pending: birthdays and dates today, who to call or text back,
 * plans to confirm and the people in a tier who are most overdue, each kind on one line. Null when nothing waits.
 * Dates and overdue people are only for people in a tier. [dates], [waiting] (call and text back, plans) and
 * [overdue] pick which parts it has; each is a switch in Settings.
 */
fun morning(
    pending: List<PendingItem>, tiers: Map<Long, Tier>, now: Long,
    dates: Boolean = true, waiting: Boolean = true, overdue: Boolean = true,
): Morning? {
    fun names(items: List<PendingItem>, max: Int = 3): String {
        val all = items.map { it.person.name }.distinct()
        return all.take(max).joinToString(", ") + if (all.size > max) " +${all.size - max}" else ""
    }
    val today = if (!dates) emptyList() else pending.filter { it.date?.days == 0 && it.person.tierId != null }
    val callBack = if (!waiting) emptyList() else pending.filter { it.kind == PendingKind.CALL_BACK }
    val textBack = if (!waiting) emptyList() else pending.filter { it.kind == PendingKind.TEXT_BACK }
    val plans = if (!waiting) 0 else pending.count { it.kind == PendingKind.PLAN }
    val late = if (!overdue) emptyList() else pending.filter { it.kind == PendingKind.REACH_OUT && it.person.tierId != null }
        .map { it to daysLate(it.person, tiers[it.person.tierId], now) }
        .filter { it.second > 0 }
        .sortedByDescending { it.second }
    val lines = buildList {
        today.forEach { add("${it.person.name} · ${dateLine(it.date!!)}") }
        if (callBack.isNotEmpty()) add("Call back: " + names(callBack))
        if (textBack.isNotEmpty()) add("Text back: " + names(textBack))
        if (late.isNotEmpty()) add("Overdue: " + late.take(3).joinToString(", ") { (item, d) -> "${item.person.name} (${if (d == 1) "1 day" else "$d days"})" } +
            if (late.size > 3) " +${late.size - 3}" else "")
        if (plans > 0) add(if (plans == 1) "1 plan to confirm" else "$plans plans to confirm")
    }
    if (lines.isEmpty()) return null
    val people = (today + callBack + textBack + late.map { it.first }).map { it.person.id }.distinct().size
    val title = when {
        people == 0 -> lines.first()
        today.size == 1 && people == 1 -> "${today[0].person.name}: ${dateLine(today[0].date!!).replaceFirstChar { it.lowercase() }}"
        people == 1 -> "1 person waiting on you"
        else -> "$people people waiting on you"
    }
    return Morning(title, lines, late.map { it.first }, today)
}
