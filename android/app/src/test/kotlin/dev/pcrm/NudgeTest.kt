package dev.pcrm

import dev.pcrm.notif.Nudges
import dev.pcrm.notif.Nudges.Fate
import org.junit.Assert.assertEquals
import org.junit.Test

class NudgeTest {
    @Test fun `a reminder is shown when the person exists and notifications are allowed`() =
        assertEquals(Fate.SHOW, Nudges.fate(personExists = true, allowed = true))

    @Test fun `a reminder waits, not used up, while notifications are off`() =
        assertEquals(Fate.WAIT, Nudges.fate(personExists = true, allowed = false))

    @Test fun `a reminder for a removed person is finished either way`() {
        assertEquals(Fate.DROP, Nudges.fate(personExists = false, allowed = true))
        assertEquals(Fate.DROP, Nudges.fate(personExists = false, allowed = false))
    }
}
