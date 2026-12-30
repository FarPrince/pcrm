package dev.pcrm

import dev.pcrm.data.Op
import dev.pcrm.data.MATERIALIZE_ORDER
import dev.pcrm.data.readNewOps
import dev.pcrm.data.rewrittenWith
import dev.pcrm.data.withPhoto
import dev.pcrm.data.Person
import dev.pcrm.data.PendingKind
import dev.pcrm.data.SyncEntity
import dev.pcrm.data.SyncState
import dev.pcrm.data.dateKey
import dev.pcrm.data.epochLine
import dev.pcrm.data.epochOf
import dev.pcrm.data.needsFullWrite
import dev.pcrm.data.dateLine
import dev.pcrm.data.dateRowText
import dev.pcrm.data.encodeDates
import dev.pcrm.data.upcomingDates
import dev.pcrm.data.daysToBirthday
import dev.pcrm.data.pendingItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SyncTest {
    private fun values(st: SyncState) = st.entities.mapValues { (_, e) -> e.fields.mapValues { it.value.first } to (e.deleted != null) }

    @Test
    fun folderGetsEverythingWhenNewOrEmptied() {
        assertTrue(needsFullWrite(hasData = true, folderChosen = true, fileExists = true, fileBytes = 500))
        assertTrue(needsFullWrite(hasData = true, folderChosen = false, fileExists = false, fileBytes = 0))
        assertTrue(needsFullWrite(hasData = true, folderChosen = false, fileExists = true, fileBytes = 0))
        assertFalse(needsFullWrite(hasData = true, folderChosen = false, fileExists = true, fileBytes = 500))
        assertFalse(needsFullWrite(hasData = false, folderChosen = true, fileExists = false, fileBytes = 0))
    }

    @Test
    fun partlyWrittenFileIsRepairedOnceAfterUpdating() {
        // 708 bytes: exists and is not empty, so only the one-time repair (not yet done = folderChosen) rewrites it.
        assertTrue(needsFullWrite(hasData = true, folderChosen = true, fileExists = true, fileBytes = 708))
        // Once repaired, a file of that size is left alone.
        assertFalse(needsFullWrite(hasData = true, folderChosen = false, fileExists = true, fileBytes = 708))
    }

    @Test
    fun snapshotRestoresEverythingIntoAnEmptyState() {
        val st = SyncState()
        listOf(
            Op(100, "phone-a", "p:1", mapOf("name" to "Hana", "note" to "x")),
            Op(200, "phone-a", "p:1", mapOf("note" to "y")),
            Op(150, "phone-a", "t:1", mapOf("name" to "Friends")),
            Op(300, "phone-a", "t:2", del = true),
        ).forEach { st.apply(it) }
        val restored = SyncState().also { r -> st.snapshot().map { Op.parse(it.toJson())!! }.forEach { r.apply(it) } }
        assertEquals(values(st), values(restored))
    }

    @Test
    fun newestValueWinsWhateverTheOrder() {
        val ops = listOf(
            Op(100, "phone-a", "p:1", mapOf("note" to "old", "tier" to "t:1")),
            Op(200, "desktop", "p:1", mapOf("note" to "new")),
            Op(150, "phone-a", "p:1", mapOf("note" to "middle", "ig" to "hana")),
            Op(300, "desktop", "t:9", del = true),
            Op(250, "phone-a", "t:9", mapOf("name" to "Friends")),
        )
        val a = SyncState().also { st -> ops.forEach { st.apply(it) } }
        val b = SyncState().also { st -> ops.reversed().forEach { st.apply(it) } }
        val c = SyncState().also { st -> (ops + ops.shuffled()).forEach { st.apply(it) } }
        assertEquals(values(a), values(b))
        assertEquals(values(a), values(c))
        assertEquals("new", a.entities["p:1"]!!.value("note"))
        assertEquals("hana", a.entities["p:1"]!!.value("ig"))
        assertTrue(a.entities["t:9"]!!.deleted != null)
    }

    @Test
    fun sameTimeIsSettledByDeviceName() {
        val a = SyncState()
        a.apply(Op(100, "phone-a", "p:1", mapOf("note" to "phone")))
        a.apply(Op(100, "desktop", "p:1", mapOf("note" to "desktop")))
        val b = SyncState()
        b.apply(Op(100, "desktop", "p:1", mapOf("note" to "desktop")))
        b.apply(Op(100, "phone-a", "p:1", mapOf("note" to "phone")))
        assertEquals(a.entities["p:1"]!!.value("note"), b.entities["p:1"]!!.value("note"))
    }

    @Test
    fun applyingTwiceChangesNothing() {
        val st = SyncState()
        val op = Op(100, "desktop", "p:1", mapOf("note" to "x"))
        assertTrue(st.apply(op))
        assertFalse(st.apply(op))
    }

    @Test
    fun diffPublishesOnlyWhatChanged() {
        val st = SyncState()
        val first = st.diff(mapOf("p:1" to mapOf("name" to "Hana", "note" to "")), 1000, "phone-a") { false }
        assertEquals(1, first.size)
        first.forEach { st.apply(it) }
        assertTrue(st.diff(mapOf("p:1" to mapOf("name" to "Hana", "note" to "")), 2000, "phone-a") { false }.isEmpty())

        val second = st.diff(mapOf("p:1" to mapOf("name" to "Hana", "note" to "gym")), 3000, "phone-a") { false }
        assertEquals(mapOf<String, Any?>("note" to "gym"), second.single().fields)
    }

    @Test
    fun diffPublishesDeletionsOnlyForDeletableRecords() {
        val st = SyncState()
        st.apply(Op(1, "phone-a", "t:1", mapOf("name" to "Friends")))
        st.apply(Op(1, "phone-a", "p:1", mapOf("name" to "Hana")))
        val ops = st.diff(emptyMap(), 10, "phone-a") { it.startsWith("t:") }
        assertEquals(listOf("t:1"), ops.map { it.id })
        assertTrue(ops.single().del)
        ops.forEach { st.apply(it) }
        assertTrue(st.diff(emptyMap(), 20, "phone-a") { it.startsWith("t:") }.isEmpty())
    }

    @Test
    fun aRewrittenFileIsToldApartByItsEpochLine() {
        assertEquals("a1b2", epochOf(epochLine("a1b2")))
        assertNull(epochOf(Op(5, "phone-a", "p:x", mapOf("note" to "one")).toJson()))
        assertNull(epochOf(""))
        // The line is not a change, so a reader that does not know about it skips it.
        assertNull(Op.parse(epochLine("a1b2")))
    }

    @Test
    fun aSnapshotInPlaceOfALongFileGivesTheSameState() {
        val long = SyncState()
        val lines = (1..50).map { Op(it.toLong(), "phone-a", "p:x", mapOf("note" to "v$it")) } + Op(60, "phone-a", "i:y", del = true)
        lines.forEach { long.apply(it) }
        val short = SyncState()
        long.snapshot().forEach { short.apply(Op.parse(it.toJson())!!) }
        assertEquals(values(long), values(short))
        assertTrue(long.snapshot().size < lines.size)
    }

    @Test
    fun localEditBeatsTheValueItReplacedEvenWithASlowClock() {
        val st = SyncState()
        st.apply(Op(5000, "desktop", "p:1", mapOf("note" to "from desktop")))
        // This device's clock says 1000, earlier than the value it is replacing.
        val op = st.diff(mapOf("p:1" to mapOf("note" to "from phone")), 1000, "phone-a") { false }.single()
        assertTrue(st.apply(op))
        assertEquals("from phone", st.entities["p:1"]!!.value("note"))
    }

    @Test
    fun changeLinesSurviveARoundTrip() {
        val op = Op(1763200000000, "phone-a1b2", "a:7", mapOf("name" to "Maya \"M\" O", "count" to 3L, "isGroup" to false, "person" to null))
        assertEquals(op, Op.parse(op.toJson()))
        assertEquals(Op(5, "desktop", "t:1", del = true), Op.parse(Op(5, "desktop", "t:1", del = true).toJson()))
        assertNull(Op.parse("{\"ts\":1,\"dev\":\"x\",\"id\":\"p:1\",\"f\":{\"no"))
        assertNull(Op.parse(""))

        val st = SyncState()
        st.apply(op)
        st.apply(Op(9, "desktop", "a:7", del = true))
        val back = SyncEntity.parse(st.entities["a:7"]!!.toJson())
        assertEquals(3L, back.value("count"))
        assertEquals(false, back.value("isGroup"))
        assertNull(back.value("person"))
        assertEquals(9L, back.deleted!!.ts)
    }

    // ---- Birthdays ----

    private val zone = ZoneId.of("UTC")
    private fun at(date: String) = LocalDate.parse(date).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun dateFormats() {
        assertEquals("1990-04-17", dateKey("1990-04-17"))
        assertEquals("04-17", dateKey("--04-17"))
        assertEquals("04-17", dateKey("1604-04-17")) // placeholder year some apps write for "no year"
        assertEquals("2000-02-29", dateKey("2000-02-29"))
        assertNull(dateKey("17 April"))
        assertNull(dateKey(null))
    }

    @Test
    fun ageAndOtherDates() {
        val p = Person(
            id = 1, name = "Hana", birthday = "1990-04-17", lastContactAt = at("2026-04-01"),
            dates = encodeDates(listOf("Anniversary" to "2016-04-16", "Graduation" to "06-30", "First met" to "2012-04-18")),
        )
        val up = upcomingDates(p, at("2026-04-15"), zone)
        assertEquals(listOf("Birthday", "Graduation", "First met", "Anniversary"), up.map { it.entry.label })
        assertEquals("Turns 36 in 2 days", dateLine(up[0]))
        assertEquals("Birthday · in 2 days · turns 36", dateRowText(up[0]))
        assertEquals("Anniversary tomorrow · 10 years", dateLine(up[3]))
        assertEquals("Graduation in 76 days", dateLine(up[1]))
        // Without a year there is no age.
        assertEquals("Birthday today", dateLine(upcomingDates(p.copy(birthday = "04-17"), at("2026-04-17"), zone)[0]))
        // After the birthday the count is for next year's.
        assertEquals(37, upcomingDates(p, at("2026-04-18"), zone)[0].years)

        val items = pendingItems(listOf(p), emptyMap(), emptyMap(), emptyMap(), at("2026-04-15"), zone)
        // Two other dates in the same few days each get their own reminder, nearest first.
        assertEquals(listOf("Birthday", "Anniversary", "First met"), items.map { it.date!!.entry.label })
        // Dismissing the anniversary leaves the birthday and the other date, and it returns next year.
        val marks = mapOf(dev.pcrm.data.MarkKey(1, PendingKind.DATE, "04-16") to dev.pcrm.data.PendingMark(1, PendingKind.DATE, dismissedAt = at("2026-04-15"), ref = "04-16"))
        fun labels(day: String) = pendingItems(listOf(p), emptyMap(), emptyMap(), marks, at(day), zone).map { it.date!!.entry.label }
        assertEquals(listOf("Birthday", "First met"), labels("2026-04-16"))
        assertEquals(listOf("Birthday", "Anniversary", "First met"), labels("2027-04-15"))
    }

    @Test
    fun birthdayCountdown() {
        val p = Person(id = 1, name = "Hana", birthday = "04-17")
        assertEquals(0, daysToBirthday(p, at("2026-04-17"), zone))
        assertEquals(2, daysToBirthday(p, at("2026-04-15"), zone))
        assertEquals(364, daysToBirthday(p, at("2026-04-18"), zone))
        // 29 February is kept on the 28th in a short year.
        assertEquals(0, daysToBirthday(Person(id = 2, name = "Leap", birthday = "02-29"), at("2027-02-28"), zone))
    }

    @Test
    fun birthdayIsPendingForThreeDaysAndStaysDismissedUntilNextYear() {
        val p = Person(id = 1, name = "Hana", birthday = "04-17", lastContactAt = at("2026-04-01"))
        fun kinds(day: String, marks: Map<dev.pcrm.data.MarkKey, dev.pcrm.data.PendingMark> = emptyMap()) =
            pendingItems(listOf(p), emptyMap(), emptyMap(), marks, at(day), zone).map { it.kind }
        assertEquals(emptyList<PendingKind>(), kinds("2026-04-13"))
        assertEquals(listOf(PendingKind.BIRTHDAY), kinds("2026-04-14"))
        assertEquals(listOf(PendingKind.BIRTHDAY), kinds("2026-04-17"))
        assertEquals(emptyList<PendingKind>(), kinds("2026-04-18"))

        val dismissed = mapOf(dev.pcrm.data.MarkKey(1L, PendingKind.BIRTHDAY) to dev.pcrm.data.PendingMark(1, PendingKind.BIRTHDAY, dismissedAt = at("2026-04-15")))
        assertEquals(emptyList<PendingKind>(), kinds("2026-04-16", dismissed))
        assertEquals(listOf(PendingKind.BIRTHDAY), kinds("2027-04-16", dismissed))
    }
}

class SyncDataLossTest {
    private fun line(n: Int) = Op(n.toLong(), "d", "p:$n", mapOf("name" to "n$n")).toJson()

    @Test
    fun unreadableMiddleLineDoesNotBlockLaterLines() {
        val (ops, read) = readNewOps(listOf(line(1), "{garbage", line(3)), 0)
        assertEquals(listOf("p:1", "p:3"), ops.map { it.id })
        assertEquals(3, read)
    }

    @Test
    fun halfWrittenLastLineIsRetried() {
        val (ops, read) = readNewOps(listOf(line(1), line(2).dropLast(5)), 0)
        assertEquals(1, ops.size)
        assertEquals(1, read)
        val (more, read2) = readNewOps(listOf(line(1), line(2)), read)
        assertEquals(listOf("p:2"), more.map { it.id })
        assertEquals(2, read2)
    }

    @Test
    fun epochLinesAreSkippedButCounted() {
        val (ops, read) = readNewOps(listOf(epochLine("e1"), line(1)), 0)
        assertEquals(1, ops.size)
        assertEquals(2, read)
    }

    @Test
    fun failedReadNeverTruncatesTheFile() {
        val text = "new\n".toByteArray()
        assertEquals("old\nnew\n", String(rewrittenWith("old\n".toByteArray(), text, "x")))
        try {
            rewrittenWith(null, text, "x")
            org.junit.Assert.fail("must throw")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("x"))
        }
    }

    @Test
    fun unreadablePhotosAreLeftOutNotNull() {
        val f = mapOf<String, Any?>("name" to "Hana")
        assertFalse(withPhoto(f, null, "k").containsKey("photo"))
        assertTrue(withPhoto(f, emptyMap(), "k").containsKey("photo")) // readable but gone: published as removed
        assertEquals("abc", withPhoto(f, mapOf("k" to "abc"), "k")["photo"])
    }

    @Test
    fun remindersMaterializeAfterTheirPeopleAndEveryKindIsCovered() {
        val order = MATERIALIZE_ORDER
        assertTrue(order.indexOf("t") < order.indexOf("p"))
        assertTrue(order.indexOf("p") < order.indexOf("r"))
        assertTrue(order.indexOf("p") < order.indexOf("e"))
        assertEquals(setOf("t", "p", "a", "i", "m", "e", "r", "s"), order.toSet())
    }

    @Test
    fun linkSurvivesWhenRecordsArriveInDifferentBatches() {
        val st = SyncState()
        st.apply(Op(5, "o", "p:1", mapOf("name" to "Hana", "tier" to "t1")))
        st.apply(Op(6, "o", "t:t1", mapOf("name" to "Friends")))
        val published = st.diff(mapOf("p:1" to mapOf("name" to "Hana", "tier" to "t1"), "t:t1" to mapOf("name" to "Friends")), 10, "me") { false }
        assertTrue(published.isEmpty())
    }
}
