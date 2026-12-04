package dev.niccc2007.filet.transfer

import dev.niccc2007.filet.jobs.Job
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.jobs.JobState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which ended jobs leave a note in the shade, and what it says. */
class DoneNoteTest {

    private fun job(state: JobState, kind: JobKind = JobKind.COPY, detail: String = "", error: String? = null) =
        Job(id = 7, title = "Copying 3 files", state = state, kind = kind, detail = detail, error = error)

    @Test
    fun `a long job that ends with Filet away leaves a note, done or failed`() {
        assertTrue(DoneNote.wanted(job(JobState.DONE), onScreen = false, private = false))
        assertTrue(DoneNote.wanted(job(JobState.FAILED), onScreen = false, private = false))
    }

    @Test
    fun `none on screen, none for a stopped job, the Locker or quick work`() {
        assertFalse(DoneNote.wanted(job(JobState.DONE), onScreen = true, private = false))
        assertFalse(DoneNote.wanted(job(JobState.CANCELLED), onScreen = false, private = false))
        assertFalse(DoneNote.wanted(job(JobState.DONE), onScreen = false, private = true))
        assertFalse(DoneNote.wanted(job(JobState.DONE, kind = JobKind.INDEX), onScreen = false, private = false))
    }

    @Test
    fun `it says the job and how it ended`() {
        assertEquals("Copying 3 files" to "Done", DoneNote.words(job(JobState.DONE)))
        assertEquals("Copying 3 files" to "Done · 3 files, 1.2 GB", DoneNote.words(job(JobState.DONE, detail = "3 files, 1.2 GB")))
        assertEquals("Copying 3 files" to "Failed: No room left", DoneNote.words(job(JobState.FAILED, error = "No room left")))
        assertEquals("Copying 3 files" to "Failed", DoneNote.words(job(JobState.FAILED)))
    }
}
