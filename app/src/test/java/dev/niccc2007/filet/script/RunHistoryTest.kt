package dev.niccc2007.filet.script

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The run history: what is kept, for how long, and how an error's line is found. */
class RunHistoryTest {

    private fun run(id: Long, out: String = "", end: RunEnd = RunEnd.DONE) =
        ScriptRun(id, "s", "Script", RUN_FROM_LIST, startedAt = id, end = end, output = out)

    @Test fun newest_first_the_same_run_replaced_and_the_oldest_dropped() {
        var list = emptyList<ScriptRun>()
        for (i in 1L..60L) list = RunHistory.adding(list, run(i))
        assertEquals(RunHistory.KEEP, list.size)
        assertEquals(60L, list.first().id)
        assertEquals(11L, list.last().id)
        val again = RunHistory.adding(list, run(60, out = "done"))
        assertEquals(RunHistory.KEEP, again.size)
        assertEquals("done", again.first().output)
    }

    @Test fun a_long_output_keeps_its_end_and_says_so() {
        val long = (1..20_000).joinToString("\n") { "line $it" }
        val kept = RunHistory.kept(run(1, out = long))
        assertTrue(kept.clipped)
        assertTrue(kept.output.length <= RunHistory.OUTPUT_KEPT)
        assertTrue(kept.output.endsWith("line 20000"))
        assertTrue("starts on a whole line", kept.output.startsWith("line "))
        assertFalse(RunHistory.kept(run(2, out = "short")).clipped)
    }

    @Test fun the_line_an_error_names() {
        assertEquals(12, RunHistory.lineOf("script:12 attempt to index ? (a nil value)"))
        assertEquals(4, RunHistory.lineOf("[string \"script\"]:4: oops"))
        assertNull(RunHistory.lineOf("Denied: the script tried to read /a"))
    }

    @Test fun the_history_survives_a_round_trip_and_a_run_cut_off_reads_as_stopped() {
        val list = listOf(run(2, out = "a\nb", end = RunEnd.FAILED).copy(error = "bad"), run(1, end = RunEnd.RUNNING))
        val back = RunHistory.fromJson(RunHistory.toJson(list))
        assertEquals(2, back.size)
        assertEquals("a\nb", back[0].output)
        assertEquals("bad", back[0].error)
        assertEquals(RunEnd.FAILED, back[0].end)
        assertEquals(RunEnd.STOPPED, back[1].end)
        assertNull(back[1].error)
    }

    @Test fun a_damaged_file_costs_nothing_but_itself() {
        assertTrue(RunHistory.fromJson("not json").isEmpty())
        val back = RunHistory.fromJson("""[{"id":1},{"id":2,"script":"s","at":2}]""")
        assertEquals(listOf(2L), back.map { it.id })
    }

    @Test fun times_read_as_people_say_them() {
        assertEquals("420 ms", RunTime.of(420))
        assertEquals("1.5 s", RunTime.of(1_500))
        assertEquals("2 min 5 s", RunTime.of(125_000))
        assertEquals("just now", RunTime.ago(1_000, 5_000))
        assertEquals("3 min ago", RunTime.ago(0, 180_000))
    }
}
