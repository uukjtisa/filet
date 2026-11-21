package dev.niccc2007.filet.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a finished row records about what its work made, for Open, Open folder and Open location. */
class JobLandedTest {

    private fun ledger(): Pair<JobLedger, Long> {
        val l = JobLedger()
        return l to l.start("Copying 2 item(s)", opened = "local:///d", kind = JobKind.COPY)
    }

    @Test
    fun `one folder made becomes the row's result, marked a folder`() {
        val (l, id) = ledger()
        l.landed(id, "local:///d", listOf("local:///d/photos" to true))
        val j = l.jobs.value.single { it.id == id }
        assertEquals("local:///d/photos", j.opened)
        assertTrue(j.openedDir)
        assertEquals(listOf("local:///d/photos"), j.made)
    }

    @Test
    fun `several made keep their folder as the result and every name for selecting`() {
        val (l, id) = ledger()
        l.landed(id, "local:///d", listOf("local:///d/a.jpg" to false, "local:///d/b (1).jpg" to false))
        val j = l.jobs.value.single { it.id == id }
        assertEquals("local:///d", j.opened)
        assertEquals(listOf("local:///d/a.jpg", "local:///d/b (1).jpg"), j.made)
    }

    @Test
    fun `nothing made leaves the row as it was`() {
        val (l, id) = ledger()
        l.landed(id, "local:///d", emptyList())
        val j = l.jobs.value.single { it.id == id }
        assertEquals("local:///d", j.opened)
        assertTrue(j.made.isEmpty())
    }

    @Test
    fun `a row that made something in the Locker counts as private`() {
        val j = Job(1, "Copying", opened = "local:///d", made = listOf(dev.niccc2007.filet.locker.LockerPaths.ROOT.child("a").toString()))
        assertTrue(JobLedger.private(j))
    }
}
