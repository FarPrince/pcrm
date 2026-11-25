package dev.pcrm

import dev.pcrm.data.Channel
import dev.pcrm.data.igHandleOf
import dev.pcrm.data.morning
import dev.pcrm.data.PendingItem
import dev.pcrm.data.DateEntry
import dev.pcrm.data.Upcoming
import dev.pcrm.data.Direction
import dev.pcrm.data.bursts
import dev.pcrm.data.burstLabel
import dev.pcrm.data.DAY_MS
import dev.pcrm.data.Latest
import dev.pcrm.data.PendingKind
import dev.pcrm.data.PendingMark
import dev.pcrm.data.Person
import dev.pcrm.data.Tier
import dev.pcrm.data.daysLate
import dev.pcrm.data.isOccasion
import dev.pcrm.data.isOverdue
import dev.pcrm.data.matchEvent
import dev.pcrm.data.looksLikeNumber
import dev.pcrm.data.numberSuffix
import dev.pcrm.data.pendingItems
import dev.pcrm.data.queueOrder
import dev.pcrm.data.nameMatches
import dev.pcrm.data.nameWords
import dev.pcrm.data.suggestTier
import dev.pcrm.data.touchGap
import dev.pcrm.data.TIER_PRESETS
import dev.pcrm.data.argbToHsl
import dev.pcrm.data.customTierTones
import dev.pcrm.data.isCustomColor
import dev.pcrm.data.nameHit
import dev.pcrm.data.searchHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    private val now = 1_000 * DAY_MS
    private val weekly = Tier(id = 1, name = "Inner", cadenceDays = 7)
    private fun person(id: Long, name: String, lastDaysAgo: Int?, tier: Long? = 1) = Person(
        id = id, name = name, tierId = tier,
        lastContactAt = lastDaysAgo?.let { now - it * DAY_MS },
        queueStamp = lastDaysAgo?.let { now - it * DAY_MS } ?: 0,
    )

    @Test
    fun suffixMatchesFormattedAndPlainNumbers() {
        assertEquals(numberSuffix("+1 (555) 010-0188"), numberSuffix("5550100188"))
        assertEquals("12345", numberSuffix("12345"))
    }

    @Test
    fun numberDetection() {
        assertTrue(looksLikeNumber("+1 555 010 0188"))
        assertFalse(looksLikeNumber("Hana Sato"))
        assertFalse(looksLikeNumber("Flat 12"))
    }

    @Test
    fun queuePutsNeverContactedFirstThenOldest() {
        val q = queueOrder(listOf(person(1, "Recent", 1), person(2, "Old", 20), person(3, "Never", null)))
        assertEquals(listOf("Never", "Old", "Recent"), q.map { it.name })
    }

    @Test
    fun contactingSomeoneMovesThemToTheEnd() {
        val before = listOf(person(1, "A", 20), person(2, "B", 10), person(3, "C", 5))
        val after = before.map { if (it.id == 1L) it.copy(queueStamp = now, lastContactAt = now) else it }
        assertEquals(listOf("B", "C", "A"), queueOrder(after).map { it.name })
    }

    @Test
    fun overdueFollowsCadence() {
        assertTrue(isOverdue(person(1, "A", 8), weekly, now))
        assertFalse(isOverdue(person(1, "A", 6), weekly, now))
        assertFalse(isOverdue(person(1, "A", 60), weekly.copy(cadenceDays = 0), now))
        assertEquals(9, daysLate(person(1, "A", 16), weekly, now))
    }

    @Test
    fun missedCallIsPendingUntilYouContactThem() {
        val p = person(1, "A", 1)
        val missed = Latest(1, lastOut = now - 3 * DAY_MS, lastAnsweredCall = null, lastMissed = now - DAY_MS, lastTextIn = null)
        val items = pendingItems(listOf(p), mapOf(1L to weekly), mapOf(1L to missed), emptyMap(), now)
        assertEquals(listOf(PendingKind.CALL_BACK), items.map { it.kind })

        val replied = missed.copy(lastOut = now - DAY_MS / 2)
        assertTrue(pendingItems(listOf(p), mapOf(1L to weekly), mapOf(1L to replied), emptyMap(), now).isEmpty())
    }

    @Test
    fun incomingMessageIsTextBackAndDismissLastsUntilNextMessage() {
        val p = person(1, "A", 2)
        val l = Latest(1, lastOut = now - 2 * DAY_MS, lastAnsweredCall = null, lastMissed = null, lastTextIn = now - DAY_MS, lastTextInChannel = Channel.WHATSAPP)
        val tiers = mapOf(1L to weekly)
        assertEquals(PendingKind.TEXT_BACK, pendingItems(listOf(p), tiers, mapOf(1L to l), emptyMap(), now).single().kind)

        val dismissed = mapOf(dev.pcrm.data.MarkKey(1L, PendingKind.TEXT_BACK) to PendingMark(1, PendingKind.TEXT_BACK, dismissedAt = now - DAY_MS / 2))
        assertTrue(pendingItems(listOf(p), tiers, mapOf(1L to l), dismissed, now).isEmpty())

        val newer = l.copy(lastTextIn = now - DAY_MS / 4)
        assertEquals(1, pendingItems(listOf(p), tiers, mapOf(1L to newer), dismissed, now).size)
    }

    @Test
    fun snoozeHidesUntilItsTime() {
        val p = person(1, "A", 30)
        val snoozed = mapOf(dev.pcrm.data.MarkKey(1L, PendingKind.REACH_OUT) to PendingMark(1, PendingKind.REACH_OUT, snoozeUntil = now + DAY_MS))
        assertTrue(pendingItems(listOf(p), mapOf(1L to weekly), emptyMap(), snoozed, now).isEmpty())
        assertEquals(1, pendingItems(listOf(p), mapOf(1L to weekly), emptyMap(), snoozed, now + 2 * DAY_MS).size)
    }

    @Test
    fun ownCadencePauseSkipAndAFreshTier() {
        val tiers = mapOf(1L to weekly)
        fun due(p: Person) = pendingItems(listOf(p), tiers, emptyMap(), emptyMap(), now).any { it.kind == PendingKind.REACH_OUT }
        val never = person(1, "Never", null)
        assertTrue(due(never))
        // Never contacted: late one cadence after joining the tier, not at once.
        assertFalse(due(never.copy(tieredAt = now - DAY_MS)))
        assertTrue(due(never.copy(tieredAt = now - 8 * DAY_MS)))
        assertEquals(1, daysLate(never.copy(tieredAt = now - 8 * DAY_MS), weekly, now))
        val old = person(2, "Old", 10)
        assertTrue(due(old))
        assertFalse(due(old.copy(cadenceDays = 30)))
        assertFalse(due(old.copy(cadenceDays = 0)))
        assertFalse(due(old.copy(pausedUntil = now + DAY_MS)))
        assertFalse(due(old.copy(skipped = true)))
        // A cadence of their own works without a tier.
        assertTrue(due(person(3, "Loose", 10, tier = null).copy(cadenceDays = 7)))
        // Paused people go to the back of the queue.
        assertEquals(listOf("Recent", "Old"), queueOrder(listOf(old.copy(pausedUntil = now + DAY_MS), person(4, "Recent", 1)), now).map { it.name })
    }

    @Test
    fun needToReplyAddedByHandShowsUntilContact() {
        val p = person(1, "Hana", 1)
        val waiting = mapOf(1L to Latest(1, lastOut = now - DAY_MS, lastAnsweredCall = null, lastMissed = null, lastTextIn = now - 1000, lastTextInChannel = Channel.INSTAGRAM))
        assertEquals(listOf(PendingKind.TEXT_BACK), pendingItems(listOf(p), mapOf(1L to weekly), waiting, emptyMap(), now).map { it.kind })
        val answered = mapOf(1L to waiting.getValue(1).copy(lastOut = now))
        assertTrue(pendingItems(listOf(p), mapOf(1L to weekly), answered, emptyMap(), now).isEmpty())
    }

    @Test
    fun touchGapIsTheUsualGapOrTheTimeSinceLast() {
        val day = { d: Int -> now - d * DAY_MS }
        assertEquals(null, touchGap(listOf(day(1), day(3)), now))
        assertEquals(2, touchGap(listOf(day(1), day(3), day(5), day(7)), now))
        // Talked often long ago, nothing for 40 days: the gap is at least those 40 days.
        assertEquals(40, touchGap(listOf(day(40), day(41), day(42)), now))
    }

    @Test
    fun suggestsTheTierNearestHowOftenYouTalk() {
        val tiers = listOf(Tier(id = 1, name = "Weekly", cadenceDays = 7), Tier(id = 2, name = "Monthly", cadenceDays = 30), Tier(id = 3, name = "No cadence"))
        assertEquals("Weekly", suggestTier(1, tiers)?.name)
        assertEquals("Weekly", suggestTier(12, tiers)?.name)
        assertEquals("Monthly", suggestTier(18, tiers)?.name)
        assertEquals("Monthly", suggestTier(55, tiers)?.name)
        assertEquals(null, suggestTier(90, tiers))
        assertEquals(null, suggestTier(null, tiers))
        assertEquals(null, suggestTier(5, listOf(Tier(id = 3, name = "No cadence"))))
    }

    @Test
    fun matchesHandlesAndDecoratedNamesToContacts() {
        val hanaK = person(1, "Hana Kim", 3)
        val hanaS = person(2, "Hana Sato", 1, tier = null)
        val zoe = person(3, "Zoë Brandt", 5)
        val al = person(4, "Al Smith", 5)
        val all = listOf(hanaK, hanaS, zoe, al)
        assertEquals(listOf("hana", "k"), nameWords("hana.k_92"))
        assertEquals(listOf("hana", "sato"), nameWords("HanaSato"))
        assertEquals("Hana Sato", nameMatches("hana_sato", all).first().name)
        assertEquals("Hana Sato", nameMatches("Hana Sato 🌸", all).first().name)
        assertEquals("Hana Sato", nameMatches("sato.hana", all).first().name)
        assertEquals("Hana Kim", nameMatches("hana.k", all).first().name)
        assertEquals("Hana Kim", nameMatches("hanakim92", all).first().name)
        assertEquals("Zoë Brandt", nameMatches("zoe.b", all).first().name)
        // First name only: both Hanas, the one in a tier first.
        assertEquals(listOf("Hana Kim", "Hana Sato"), nameMatches("hana 💛", all).map { it.name })
        // Too short to guess from.
        assertEquals(emptyList<String>(), nameMatches("al", all).map { it.name })
        assertEquals(emptyList<String>(), nameMatches("random_guy", all).map { it.name })
        // A surname written in camel case stays one word; a brand that merely starts with a name is not a match.
        val more = all + listOf(person(9, "Ann McDonald", 1, tier = null), person(10, "Sam Ito", 1, tier = null))
        assertEquals("Ann McDonald", nameMatches("mcdonald.ann", more).first().name)
        assertEquals("Ann McDonald", nameMatches("AnnMcDonald", more).first().name)
        assertEquals(emptyList<String>(), nameMatches("Samsung Members", more).map { it.name })
        assertEquals(listOf("Sam Ito"), nameMatches("sammm_x", more).map { it.name })
    }

    @Test
    fun birthdaysInTheCalendarAreNotPlans() {
        val hana = person(1, "Hana Sato", 3)
        assertTrue(isOccasion("Hana Sato's birthday"))
        assertTrue(isOccasion("🎂 Hana Sato"))
        assertFalse(isOccasion("Dinner with Hana Sato"))
        assertEquals(null, matchEvent("Hana Sato's birthday", emptyList(), 0, listOf(hana)))
        assertEquals("Hana Sato", matchEvent("Dinner with Hana Sato", emptyList(), 0, listOf(hana))?.person?.name)
    }

    @Test
    fun searchFindsNicknames() {
        val bob = person(1, "Robert Jones", 3).copy(nickname = "Bobby")
        assertTrue(nameHit(bob, "bob"))
        assertTrue(nameHit(bob, "rob"))
        assertFalse(nameHit(bob, "ali"))
        assertEquals("Nickname: Bobby", searchHit(bob, "bobb"))
        assertEquals("", searchHit(bob, "Robert"))
        // A handle that spells out the nickname finds them too.
        assertEquals("Robert Jones", nameMatches("bobby_92", listOf(bob, person(2, "Bob Smith", 1))).first().name)
    }

    @Test
    fun pickedTierColoursKeepTheirHueInBothThemes() {
        assertFalse(isCustomColor(0))
        assertFalse(isCustomColor(4))
        assertTrue(TIER_PRESETS.all { isCustomColor(it) })
        assertEquals(12, TIER_PRESETS.toSet().size)
        for (c in TIER_PRESETS) {
            val hue = argbToHsl(c).first
            val (lightBg, lightFg) = customTierTones(c, dark = false)
            val (darkBg, darkFg) = customTierTones(c, dark = true)
            // Light: pale container, dark text. Dark: deep container, pale text. Same hue throughout.
            assertTrue(argbToHsl(lightBg).third > 0.8f && argbToHsl(lightFg).third < 0.2f)
            assertTrue(argbToHsl(darkBg).third < 0.35f && argbToHsl(darkFg).third > 0.85f)
            for (tone in listOf(lightBg, darkBg)) {
                val d = kotlin.math.abs(argbToHsl(tone).first - hue)
                assertTrue("hue drifted for ${Integer.toHexString(c)}", minOf(d, 360 - d) < 6)
            }
        }
    }

    @Test
    fun messagesWithinHalfAnHourOfEachOtherAreOneEntry() {
        val min = 60_000L
        // Newest first: (who, minute). Hana writes at 100, 80, 55 (a chain), then again at 10; Omar writes in between.
        val rows = listOf("hana" to 100L, "omar" to 90L, "hana" to 80L, "hana" to 55L, "call" to 50L, "hana" to 10L)
        val out = bursts(rows, { it.second * min }) { if (it.first == "call") null else it.first }
        assertEquals(listOf(listOf(100L, 80L, 55L), listOf(90L), listOf(50L), listOf(10L)), out.map { b -> b.map { it.second } })
        assertEquals("Incoming", burstLabel(listOf(Direction.IN), "Incoming"))
        assertEquals("3 incoming", burstLabel(List(3) { Direction.IN }, ""))
        assertEquals("Conversation · 2 in, 1 out", burstLabel(listOf(Direction.IN, Direction.OUT, Direction.IN), ""))
    }

    @org.junit.Test
    fun instagramHandleFromSenderName() {
        assertEquals("hana.k", igHandleOf("hana.k"))
        assertEquals("hana_k99", igHandleOf("@hana_k99"))
        assertEquals("hana.k", igHandleOf("Hana Kim (@hana.k)"))
        assertEquals(null, igHandleOf("Hana Kim"))
    }

    @Test
    fun morningSummaryIsOneNotificationWithALinePerKind() {
        val tiers = mapOf(1L to weekly)
        val hana = person(1, "Hana Sato", 20)
        val omar = person(2, "Omar Khan", 9)
        val sam = person(3, "Sam Lee", 3)
        val loose = person(4, "No Tier", 50, tier = null)
        val birthday = Upcoming(DateEntry("Birthday", "1994-11-25", isBirthday = true), java.time.LocalDate.of(2026, 11, 25), 0, 32)
        val pending = listOf(
            PendingItem(hana, PendingKind.REACH_OUT, 0),
            PendingItem(omar, PendingKind.REACH_OUT, 0),
            PendingItem(sam, PendingKind.CALL_BACK, now - DAY_MS, Channel.CALL),
            PendingItem(sam, PendingKind.BIRTHDAY, 0, date = birthday),
            PendingItem(loose, PendingKind.REACH_OUT, 0),
            PendingItem(loose, PendingKind.BIRTHDAY, 0, date = birthday),
        )
        val m = morning(pending, tiers, now)!!
        assertEquals("3 people waiting on you", m.title)
        assertEquals(
            listOf("Sam Lee · Turns 32 today", "Call back: Sam Lee", "Overdue: Hana Sato (13 days), Omar Khan (2 days)"),
            m.lines,
        )
        assertEquals(listOf(1L, 2L), m.overdue.map { it.person.id })

        val only = morning(listOf(PendingItem(sam, PendingKind.BIRTHDAY, 0, date = birthday)), tiers, now)!!
        assertEquals("Sam Lee: turns 32 today", only.title)
        assertEquals(null, morning(emptyList(), tiers, now))
        // Each part has its own switch: summary off, birthdays and overdue on.
        assertEquals(
            listOf("Sam Lee · Turns 32 today", "Overdue: Hana Sato (13 days), Omar Khan (2 days)"),
            morning(pending, tiers, now, waiting = false)!!.lines,
        )
        assertEquals(null, morning(pending, tiers, now, dates = false, waiting = false, overdue = false))
        assertEquals(null, morning(listOf(PendingItem(loose, PendingKind.REACH_OUT, 0)), tiers, now))
    }
}
