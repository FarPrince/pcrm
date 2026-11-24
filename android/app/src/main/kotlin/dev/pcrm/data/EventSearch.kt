package dev.pcrm.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Searching calendar events: the words are looked for in the title and the description, and a date in the
 * search ("11/24", "Nov 24", "November 24th", "24 Nov", with or without a year, or a month, as in "shopping nov") picks
 * events on that day. "lunch nov 24" needs both.
 */
object EventSearch {
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private const val MONTH = """(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\.?"""
    private const val DAY = """(\d{1,2})(?:st|nd|rd|th)?"""
    private const val YEAR = """(?:,?\s+(\d{4}))?"""

    private val numeric = Regex("""\b(\d{1,2})[/.-](\d{1,2})(?:[/.-](\d{2}|\d{4}))?\b""")
    private val monthDay = Regex("""\b$MONTH\s+$DAY\b$YEAR""", RegexOption.IGNORE_CASE)
    private val dayMonth = Regex("""\b$DAY\s+(?:of\s+)?$MONTH(?![a-z])$YEAR""", RegexOption.IGNORE_CASE)
    private val spaces = Regex("""\s+""")
    private val monthOnly = Regex("""\b$MONTH(?![a-z])(?:\s+(\d{4}))?""", RegexOption.IGNORE_CASE)

    /** A day asked for: [day] null means the whole month; [year] null means any year. */
    data class DateQuery(val month: Int, val day: Int?, val year: Int?) {
        fun matches(d: LocalDate) = d.monthValue == month && (day == null || d.dayOfMonth == day) && (year == null || d.year == year)
    }

    /** The date in [q], if there is one, and the rest of the words. */
    fun parse(q: String): Pair<DateQuery?, String> {
        fun month(name: String) = months.indexOf(name.lowercase().take(3)) + 1
        fun year(s: String?) = s?.toIntOrNull()?.let { if (it < 100) 2000 + it else it }
        fun valid(m: Int, d: Int?) = m in 1..12 && (d == null || d in 1..31)

        numeric.find(q)?.let { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            // Month first, as written in the US; a first number over 12 can only be the day.
            val (mo, d) = if (a > 12 && b <= 12) b to a else a to b
            if (valid(mo, d)) return DateQuery(mo, d, year(m.groups[3]?.value)) to q.removeRange(m.range)
        }
        monthDay.find(q)?.let { m ->
            val mo = month(m.groupValues[1]); val d = m.groupValues[2].toInt()
            if (valid(mo, d)) return DateQuery(mo, d, year(m.groups[3]?.value)) to q.removeRange(m.range)
        }
        dayMonth.find(q)?.let { m ->
            val mo = month(m.groupValues[2]); val d = m.groupValues[1].toInt()
            if (valid(mo, d)) return DateQuery(mo, d, year(m.groups[3]?.value)) to q.removeRange(m.range)
        }
        monthOnly.find(q)?.let { m -> return DateQuery(month(m.groupValues[1]), null, year(m.groups[2]?.value)) to q.removeRange(m.range) }
        return null to q
    }

    fun matches(q: String, ev: CalendarEvent, zone: ZoneId = ZoneId.systemDefault()) = matcher(q, zone)(ev)

    /** [matches] with the search read once, to test many events against it. */
    fun matcher(q: String, zone: ZoneId = ZoneId.systemDefault()): (CalendarEvent) -> Boolean {
        val query = q.trim()
        if (query.isEmpty()) return { true }
        fun words(s: String) = s.trim().split(spaces).filter { it.isNotEmpty() }
        fun CalendarEvent.has(words: List<String>) = words.all { w -> title.contains(w, ignoreCase = true) || description.contains(w, ignoreCase = true) }
        val all = words(query)
        val (date, rest) = parse(query)
        if (date == null) return { it.has(all) }
        val others = words(rest)
        // A month without a day could just as well be a word in the title ("May's birthday").
        return { ev -> (date.day == null && ev.has(all)) || (onDay(ev, date, zone) && ev.has(others)) }
    }

    /** Whether the event falls on that day, counting every day an event of several days covers. */
    private fun onDay(ev: CalendarEvent, date: DateQuery, zone: ZoneId): Boolean {
        val first = Instant.ofEpochMilli(ev.begin).atZone(zone).toLocalDate()
        val last = Instant.ofEpochMilli(maxOf(ev.begin, ev.end - 1)).atZone(zone).toLocalDate()
        var d = first
        var n = 0
        while (!d.isAfter(last) && n < 62) {
            if (date.matches(d)) return true
            d = d.plusDays(1); n++
        }
        return false
    }
}
