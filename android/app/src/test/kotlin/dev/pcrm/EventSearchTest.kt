package dev.pcrm

import dev.pcrm.data.CalendarEvent
import dev.pcrm.data.EventSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class EventSearchTest {
    private val zone = ZoneId.of("America/New_York")
    private fun ev(title: String, at: LocalDateTime, hours: Long = 1, description: String = "") =
        at.atZone(zone).toInstant().toEpochMilli().let { CalendarEvent(1, it, it + hours * 3_600_000, title, false, description = description) }

    private val lunch = ev("Lunch with Hana", LocalDateTime.of(2026, 11, 24, 12, 30), description = "Oak Street diner")

    private fun hit(q: String, e: CalendarEvent = lunch) = EventSearch.matches(q, e, zone)

    @Test fun titleAndDescription() {
        assertTrue(hit("hana"))
        assertTrue(hit("oak street"))
        assertTrue(hit("lunch diner"))
        assertFalse(hit("dinner"))
    }

    @Test fun datesWrittenManyWays() {
        listOf("11/24", "11-24", "11/24/2026", "11/24/26", "24/11", "Nov 24", "nov 24th", "November 24", "Nov. 24, 2026", "24 Nov", "24th of November")
            .forEach { assertTrue(it, hit(it)) }
        listOf("11/25", "Nov 23", "24 Dec", "11/24/2025").forEach { assertFalse(it, hit(it)) }
    }

    @Test fun monthAlone() {
        assertTrue(hit("November"))
        assertTrue(hit("nov 2026"))
        assertFalse(hit("December"))
        // A month name that is also in the title still finds it.
        assertTrue(hit("may", ev("May's birthday", LocalDateTime.of(2026, 3, 2, 18, 0))))
    }

    @Test fun dateAndWords() {
        assertTrue(hit("lunch nov 24"))
        assertTrue(hit("11/24 hana"))
        assertFalse(hit("dinner 11/24"))
        assertTrue(hit("lunch nov"))
        assertTrue(hit("november hana"))
        assertTrue(hit("lunch nov 2026"))
        assertFalse(hit("lunch dec"))
        assertFalse(hit("lunch nov 2025"))
        // "mar" inside a word is not March.
        assertNull(EventSearch.parse("marathon").first)
    }

    @Test fun eventsOverSeveralDays() {
        val trip = ev("Trip", LocalDateTime.of(2026, 11, 20, 9, 0), hours = 24 * 5)
        assertTrue(hit("Nov 22", trip))
        assertFalse(hit("Nov 26", trip))
    }

    @Test fun parse() {
        assertEquals(EventSearch.DateQuery(11, 24, null), EventSearch.parse("11/24").first)
        assertEquals(EventSearch.DateQuery(3, 5, 2027), EventSearch.parse("March 5th 2027").first)
        assertNull(EventSearch.parse("call mum").first)
        assertNull(EventSearch.parse("13/40").first)
    }
}
