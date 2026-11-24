package dev.pcrm

import dev.pcrm.data.PERSON_TABLES
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class PersonTablesTest {
    /** Merging two copies of someone moves every row that points at them; a new such table must be added there too. */
    @Test fun everyTableThatPointsAtAPersonIsMerged() {
        // Room keeps the @Database annotation out of the running app, so the list of tables is read from the source.
        val src = File("src/main/kotlin/dev/pcrm/data/Db.kt").readText()
        val entities = Regex("""entities = \[([^\]]*)]""").find(src)!!.groupValues[1].split(',').map { it.trim().removeSuffix("::class") }
        val withPerson = entities.filter { n -> Class.forName("dev.pcrm.data.$n").declaredFields.any { it.name == "personId" } }.toSet()
        assertEquals(withPerson, PERSON_TABLES)
    }
}
