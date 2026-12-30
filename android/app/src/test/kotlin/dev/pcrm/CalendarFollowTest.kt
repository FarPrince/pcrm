package dev.pcrm

import dev.pcrm.data.CalendarEvent
import dev.pcrm.data.DAY_MS
import dev.pcrm.data.EventAsks
import dev.pcrm.data.EventNow
import dev.pcrm.data.Plan
import dev.pcrm.data.PlanKind
import dev.pcrm.data.follow
import dev.pcrm.data.isFor
import dev.pcrm.data.localDay
import dev.pcrm.data.occurrenceFor
import dev.pcrm.data.sameTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Plans and "Did it happen?" questions keep to the calendar event as it is now. */
class CalendarFollowTest {
    private val hour = 3_600_000L
    private val six = 1_800_000_000_000L
    private val eight = six + 2 * hour
    private val dinner = Plan(id = 1, personId = 1, kind = PlanKind.HANGOUT, at = six, endAt = eight, title = "Dinner w/ Hana", ours = false, eventId = 5)
    private val event = EventNow(5, six, eight, "Dinner w/ Hana")
    private val agreed = six to eight

    @Test
    fun aMovedAndRenamedEventIsFollowedInOneGo() {
        assertEquals(dinner, dinner.follow(event, agreed))
        assertEquals(
            dinner.copy(at = six + hour, endAt = eight + hour, title = "Supper w/ Hana"),
            dinner.follow(event.copy(begin = six + hour, end = eight + hour, title = "Supper w/ Hana"), agreed),
        )
        assertEquals(dinner.copy(endAt = eight + hour), dinner.follow(event.copy(end = eight + hour), agreed))
        // An event left without a title keeps the one it had here.
        assertEquals(dinner, dinner.follow(event.copy(title = ""), agreed))
    }

    @Test
    fun theAppsOwnPlanFollowsANewTitleButKeepsATimeChangedElsewhere() {
        val moved = dinner.copy(ours = true, at = six + hour, endAt = eight + hour)
        assertEquals(moved.copy(title = "Pizza"), moved.follow(event.copy(title = "Pizza"), agreed))
        // Not for a repeating or all-day event, which the app must not move.
        assertEquals(six, moved.follow(event.copy(recurring = true), agreed).at)
        assertEquals(six, moved.follow(event.copy(allDay = true), agreed).at)
    }

    @Test
    fun oneTimeOfARepeatingEventChangedByItselfIsStillThatPlans() {
        val weekly = CalendarEvent(5, six, eight, "Dinner w/ Hana", recurring = true)
        assertTrue(dinner.isFor(weekly))
        assertFalse(dinner.isFor(weekly.copy(begin = six + 7 * DAY_MS)))
        val changed = CalendarEvent(9, six + DAY_MS, eight + DAY_MS, "Supper", recurring = false, original = 5L to six)
        assertTrue(dinner.isFor(changed))
        assertFalse(dinner.isFor(changed.copy(original = 5L to six + 7 * DAY_MS)))
        assertEquals(9L, dinner.follow(EventNow(9, six + DAY_MS, eight + DAY_MS, "Supper"), agreed).eventId)
    }

    @Test
    fun aTimeOfARepeatingEventIsFoundAgainWhenEveryTimeOfItMoved() {
        fun daily(shift: Long) = (-1..1).map { six + it * DAY_MS + shift to eight + it * DAY_MS + shift }
        assertEquals(agreed, occurrenceFor(six, daily(0), allDay = false))
        assertEquals(six + hour to eight + hour, occurrenceFor(six, daily(hour), allDay = false))
        // Deleted: the days before and after are not it.
        assertNull(occurrenceFor(six, daily(0) - agreed, allDay = false))
    }

    @Test
    fun allDayEventsStartOnTheLocalDay() {
        val utc = LocalDateTime.parse("2026-11-20T00:00:00").toInstant(ZoneOffset.UTC).toEpochMilli()
        val rome = localDay(utc, ZoneId.of("Europe/Rome"))
        val la = localDay(utc, ZoneId.of("America/Los_Angeles"))
        assertEquals(utc - hour, rome)
        assertEquals(utc + 8 * hour, la)
        // The same day after a flight, but not the day after.
        assertTrue(sameTime(rome, la, allDay = true))
        assertFalse(sameTime(rome, rome + DAY_MS, allDay = true))
        assertFalse(sameTime(six, six + 1, allDay = false))
    }

    @Test
    fun aQuestionFollowsItsEventAndAnAnswerHoldsUntilItIsPutOff() {
        assertEquals(5L, EventAsks.eventId(EventAsks.key(5, six)))
        assertNull(EventAsks.eventId("g:WHATSAPP:$six"))
        val q = EventAsks.Entry(EventAsks.key(5, six), "Dinner w/ Aditi", six, eight, PlanKind.HANGOUT, listOf(EventAsks.Ask("Aditi", listOf(3, 4))))
        val now = eight + hour
        val same = event.copy(title = "Dinner w/ Aditi")
        assertEquals(q, q.follow(same, now))
        val earlier = same.copy(begin = six - hour, title = "Lunch w/ Aditi")
        assertEquals(q.copy(key = "e5:${six - hour}", at = six - hour, title = "Lunch w/ Aditi"), q.follow(earlier, now))
        assertTrue(q.copy(answered = true).follow(earlier, now).answered)
        // Answered under the key it was shown with, after the event was moved an hour; not another time of the event.
        val moved = q.follow(earlier, now)
        assertEquals(moved, EventAsks.asked(q.key, mapOf(moved.key to moved)))
        assertNull(EventAsks.asked(EventAsks.key(5, six - 7 * DAY_MS), mapOf(moved.key to moved)))
        assertNull(EventAsks.asked(EventAsks.key(6, six), mapOf(moved.key to moved)))
        assertFalse(q.copy(answered = true).follow(same.copy(begin = six + DAY_MS, end = eight + DAY_MS), now).answered)
    }
}
