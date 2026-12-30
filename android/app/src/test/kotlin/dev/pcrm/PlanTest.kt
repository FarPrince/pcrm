package dev.pcrm

import dev.pcrm.data.CADENCE_AUTO
import dev.pcrm.data.Channel
import dev.pcrm.data.DAY_MS
import dev.pcrm.data.PendingKind
import dev.pcrm.data.Person
import dev.pcrm.data.Plan
import dev.pcrm.data.PlanKind
import dev.pcrm.data.PlanState
import dev.pcrm.data.QuickMode
import dev.pcrm.data.Tier
import dev.pcrm.data.autoCadence
import dev.pcrm.data.cadenceDays
import dev.pcrm.data.matchEvent
import dev.pcrm.data.eventPeople
import dev.pcrm.data.CallNote
import dev.pcrm.data.callNote
import dev.pcrm.data.isGroupCall
import dev.pcrm.data.parseQuickLog
import dev.pcrm.data.pendingItems
import dev.pcrm.data.planTitle
import dev.pcrm.data.rhythmDays
import dev.pcrm.data.searchHit
import dev.pcrm.data.upcomingPlans
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class PlanTest {
    private val zone = ZoneId.of("UTC")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    /** A Monday, mid-afternoon. */
    private val now = at("2026-11-16T15:00:00")
    private val weekly = Tier(id = 1, name = "Inner", cadenceDays = 7)
    private val hana = Person(id = 1, name = "Hana Sato", tierId = 1, lastContactAt = now - 20 * DAY_MS)
    private val omar = Person(id = 2, name = "Omar Haddad", tierId = 1)
    private val hanaK = Person(id = 3, name = "Hana Kim")
    private val mum = Person(id = 4, name = "Mum", tierId = 1)
    private val people = listOf(hana, omar, hanaK, mum)

    @Test
    fun titlesUseTheFirstName() {
        assertEquals("Call Hana", planTitle(PlanKind.CALL, "Hana Sato"))
        assertEquals("Hang w/ Omar", planTitle(PlanKind.HANGOUT, " Omar Haddad"))
    }

    @Test
    fun aPlanHoldsBackReachOutThenAsksIfItHappened() {
        val tiers = mapOf(1L to weekly)
        fun kinds(plans: List<Plan>, t: Long = now) = pendingItems(listOf(hana), tiers, emptyMap(), emptyMap(), t, zone, plans).map { it.kind }
        assertEquals(listOf(PendingKind.REACH_OUT), kinds(emptyList()))
        val plan = Plan(id = 1, personId = 1, kind = PlanKind.CALL, at = now + DAY_MS, endAt = now + DAY_MS + 1_800_000, title = "Call Hana")
        assertEquals(emptyList<PendingKind>(), kinds(listOf(plan)))
        assertEquals(listOf(plan), upcomingPlans(listOf(plan), now))
        // Once it has ended it is a question, not a reminder to reach out.
        assertEquals(listOf(PendingKind.PLAN), kinds(listOf(plan), now + 2 * DAY_MS))
        assertTrue(upcomingPlans(listOf(plan), now + 2 * DAY_MS).isEmpty())
        // Answered either way, or long past, it is gone and reach-out is back.
        assertEquals(listOf(PendingKind.REACH_OUT), kinds(listOf(plan.copy(state = PlanState.NO)), now + 2 * DAY_MS))
        assertEquals(listOf(PendingKind.REACH_OUT), kinds(listOf(plan), now + 30 * DAY_MS))
    }

    @Test
    fun calendarEventsAreMatchedOnlyWhenClear() {
        assertEquals(hana, matchEvent("Call Hana", emptyList(), 0, people)?.person) // the Hana in a tier
        assertEquals(PlanKind.CALL, matchEvent("Call Hana", emptyList(), 0, people)?.kind)
        assertEquals(hanaK, matchEvent("Dinner with Hana Kim", emptyList(), 0, people)?.person)
        assertEquals(PlanKind.HANGOUT, matchEvent("Hang w/ Omar", emptyList(), 0, people)?.kind)
        assertEquals(mum, matchEvent("call mum", emptyList(), 0, people)?.person)
        assertNull(matchEvent("Dinner", emptyList(), 0, people))
        assertNull(matchEvent("Call the bank", emptyList(), 0, people))
        assertNull(matchEvent("Hana Sato and Omar Haddad", emptyList(), 0, people))
        // A guest: only when they are the single other guest and in a tier.
        assertEquals(omar, matchEvent("Catch up", listOf(2), 2, people)?.person)
        assertNull(matchEvent("Sprint planning", listOf(2), 9, people))
        assertNull(matchEvent("Catch up", listOf(3), 2, people))
        assertNull(matchEvent("Call Hana", emptyList(), 0, listOf(hana.copy(skipped = true))))
    }

    @Test
    fun rhythmIsTheMiddleGapBetweenDaysYouTalked() {
        fun daysAgo(vararg d: Int) = d.map { now - it * DAY_MS }
        assertNull(rhythmDays(daysAgo(1, 8, 15), now, zone))
        assertEquals(7, rhythmDays(daysAgo(1, 8, 15, 22, 60), now, zone))
        // Several contacts on one day count once; anything over a year old is ignored.
        assertEquals(7, rhythmDays(daysAgo(1, 1, 8, 15, 22, 500), now, zone))
        assertEquals(11, autoCadence(7))
        assertEquals(3, autoCadence(1))
        val auto = hana.copy(cadenceDays = CADENCE_AUTO)
        assertEquals(7, cadenceDays(auto, weekly)) // no history yet: the tier's
        assertEquals(15, cadenceDays(auto.copy(rhythmDays = 10), weekly))
        assertEquals(30, cadenceDays(hana.copy(cadenceDays = 30, rhythmDays = 10), weekly))
    }

    @Test
    fun typedPhrases() {
        fun parse(text: String) = parseQuickLog(text, people, now, zone)
        parse("called Hana yesterday")!!.let {
            assertEquals(QuickMode.LOG, it.mode)
            assertEquals(Channel.CALL, it.channel)
            assertEquals(listOf(hana, hanaK), it.people) // the one in a tier first
            assertEquals(at("2026-11-15T12:00:00"), it.at)
        }
        parse("whatsapp omar 2 days ago")!!.let {
            assertEquals(Channel.WHATSAPP, it.channel)
            assertEquals(listOf(omar), it.people)
            assertEquals(at("2026-11-14T12:00:00"), it.at)
        }
        parse("had lunch with Hana Kim on friday")!!.let {
            assertEquals(QuickMode.LOG, it.mode)
            assertEquals(Channel.IN_PERSON, it.channel)
            assertEquals(listOf(hanaK), it.people)
            assertEquals(at("2026-11-13T12:00:00"), it.at)
        }
        parse("texted mum")!!.let {
            assertEquals(now, it.at)
            assertEquals(Channel.SMS, it.channel)
        }
        parse("need to reply to omar on insta")!!.let {
            assertEquals(QuickMode.REPLY, it.mode)
            assertEquals(Channel.INSTAGRAM, it.channel)
            assertEquals(listOf(omar), it.people)
        }
        parse("call Hana tomorrow 6pm")!!.let {
            assertEquals(QuickMode.PLAN, it.mode)
            assertEquals(PlanKind.CALL, it.planKind)
            assertEquals(at("2026-11-17T18:00:00"), it.at)
        }
        parse("dinner with omar friday")!!.let {
            assertEquals(QuickMode.PLAN, it.mode)
            assertEquals(PlanKind.HANGOUT, it.planKind)
            assertEquals(at("2026-11-20T19:00:00"), it.at)
        }
        parse("call mum tonight")!!.let { assertEquals(at("2026-11-16T20:00:00"), it.at) }
        parse("called oma")!!.let { assertEquals(listOf(omar), it.people) } // still typing the name
        assertNull(parse("Hana"))        // a plain search
        assertNull(parse("hana sato"))
        assertNull(parse("called nobody yesterday"))
    }

    @Test
    fun searchLooksInNotesToo() {
        val p = hana.copy(note = "Met at the climbing gym.\nSister is Yuki.", nextTime = "Ask about the move to Osaka")
        assertEquals("", searchHit(p, "han"))
        assertEquals("", searchHit(p, " "))
        assertEquals("Next time: Ask about the move to Osaka", searchHit(p, "osaka"))
        assertTrue(searchHit(p, "yuki")!!.startsWith("Note: "))
        assertTrue(searchHit(p, "yuki")!!.contains("Sister is Yuki"))
        assertNull(searchHit(p, "berlin"))
    }

    @Test
    fun calendarEventsNameEveryoneThere() {
        val sudhi = Person(id = 5, name = "Sudhigna Lingareddy", nickname = "Sudhi", tierId = 1)
        val dad = Person(id = 6, name = "Vijay Kumar", nickname = "Dad/Appa", tierId = 1)
        val prithvi = Person(id = 7, name = "Prithvi Raaj")
        val all = people + listOf(sudhi, dad, prithvi)
        fun who(title: String, desc: String = "") = eventPeople(title, desc, emptyList(), 0, all)?.people?.map { it.id }
        // The description's "w/" list, alongside an ordinary title.
        assertEquals(listOf(7L, 2L), who("Dinner", "w/ Prithvi, Omar"))
        // Several names in the title, nicknames, and "X visit".
        assertEquals(listOf(5L, 2L), who("Call Sudhi & Omar"))
        assertEquals(PlanKind.CALL, eventPeople("Call appa", "", emptyList(), 0, all)?.kind)
        assertEquals(listOf(6L), who("Call appa"))
        assertEquals(listOf(7L), who("Prithvi visit"))
        // HTML, links and seat numbers after the list are not names; a guess with "?" is left out.
        assertEquals(listOf(7L, 5L), who("Movie", "w/ Prithvi, Sudhi Aud 5 F8"))
        assertEquals(listOf(2L), who("Lunch", "w/ <span>Omar, </span>Yan?<br>https://maps.example"))
        fun asks(title: String, desc: String = "") = eventPeople(title, desc, emptyList(), 0, all)?.asks?.map { it.name to it.candidates.map { p -> p.id } }
        // Unclear names become questions: a guess, a name two people share (tier first), a stranger in a "w/" list.
        assertEquals(listOf("Yan?" to emptyList<Long>()), asks("Lunch", "w/ Omar, Yan?"))
        assertEquals(listOf("Hana" to listOf(1L, 3L)), asks("Coffee", "w/ Hana"))
        assertEquals(emptyList<Long>(), who("Coffee", "w/ Hana"))
        assertEquals(listOf("Abi" to emptyList<Long>()), asks("Taco Bell", "w/ Abi, Prithvi"))
        // A name already settled by the title is not asked again; a place after "Visit" is not a question.
        assertEquals(emptyList<Pair<String, List<Long>>>(), asks("Call Hana", "w/ Hana"))
        assertNull(who("Visit Philadelphia"))
        assertNull(who("Dinner", "Jeevaa birthday"))
    }

    @Test
    fun appCallNotificationsAreReadAsCalls() {
        assertEquals(CallNote.RINGING, callNote(true, false, "Hana Sato", "Incoming voice call", false, listOf("Decline", "Answer")))
        assertEquals(CallNote.CONNECTED, callNote(true, false, "Hana Sato", "Ongoing voice call", true, listOf("Hang up")))
        assertEquals(CallNote.CALLING, callNote(true, false, "Hana Sato", "Ringing…", false, listOf("Hang up")))
        assertEquals(CallNote.MISSED, callNote(false, false, "Hana Sato", "Missed voice call", false, emptyList()))
        // A chat message that mentions a call is a message; summaries are skipped.
        assertNull(callNote(false, true, "Hana Sato", "sorry I missed your call", false, emptyList()))
        assertNull(callNote(false, false, "3 missed calls", "Hana, Omar", false, emptyList()))
        // Group calls are calls too, told apart so the app asks who was on them.
        assertEquals(CallNote.CONNECTED, callNote(true, false, "Family", "Ongoing group voice call", true, emptyList()))
        assertTrue(isGroupCall("Family", "Ongoing group voice call"))
        assertTrue(!isGroupCall("Hana Sato", "Ongoing voice call"))
        assertNull(callNote(false, false, "Hana Sato", "See you soon", false, emptyList()))
        // Android's incoming-call mark counts in any language.
        assertEquals(CallNote.RINGING, callNote(true, false, "Hana Sato", "Chiamata vocale in arrivo", false, emptyList(), incoming = true))
        // WhatsApp's message count is not part of a chat's name.
        assertEquals("Family", dev.pcrm.data.chatName("Family (9 messages)"))
        assertEquals("Hana Sato", dev.pcrm.data.chatName("Hana Sato (1 message)"))
        assertEquals("Book club (2020)", dev.pcrm.data.chatName("Book club (2020)"))
    }
}

class TimeWinnerTest {
    private val base = 100L to 200L

    @Test
    fun calendarEditUpdatesThePlan() =
        assertEquals(dev.pcrm.data.TimeWinner.EVENT, dev.pcrm.data.timeWinner(100, 200, 150, 250, base, true))

    @Test
    fun planMovedElsewhereMovesTheEventWhenTheAppMayWriteIt() =
        assertEquals(dev.pcrm.data.TimeWinner.PLAN, dev.pcrm.data.timeWinner(300, 400, 100, 200, base, true))

    @Test
    fun planMovedElsewhereLosesWhenTheEventIsNotTheApps() =
        assertEquals(dev.pcrm.data.TimeWinner.EVENT, dev.pcrm.data.timeWinner(300, 400, 100, 200, base, false))

    @Test
    fun bothMovedOrNothingRecordedLeavesTheCalendarInCharge() {
        assertEquals(dev.pcrm.data.TimeWinner.EVENT, dev.pcrm.data.timeWinner(300, 400, 150, 250, base, true))
        assertEquals(dev.pcrm.data.TimeWinner.EVENT, dev.pcrm.data.timeWinner(300, 400, 100, 200, null, true))
    }
}
