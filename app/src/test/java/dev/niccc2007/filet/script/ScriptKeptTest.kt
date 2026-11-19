package dev.niccc2007.filet.script

import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.LocalProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * `store` keeps a script's values from one run to the next, its own and nobody else's, and
 * `filet.notify` posts under the script's name. Neither needs a header line.
 */
class ScriptKeptTest {

    private lateinit var tmp: File

    /** What AppFiles.keptFiles keeps on the phone, here a map. */
    private val kept = object : KeptFiles {
        val texts = HashMap<String, String>()
        override fun read(id: String) = texts[id]
        override fun write(id: String, text: String) { texts[id] = text }
        override fun delete(id: String) { texts.remove(id) }
    }
    private lateinit var engine: ScriptEngine
    private val posted = ArrayList<Triple<String, String, String>>()

    @Before fun setUp() {
        tmp = File(System.getProperty("java.io.tmpdir"), "filet-kept-" + System.nanoTime()).apply { mkdirs() }
        val notify = { script: String, title: String, text: String -> posted += Triple(script, title, text); true }
        engine = ScriptEngine(Vfs(listOf(LocalProvider(listOf(tmp)))), ScriptServices(kept, notify, MediaProbe.NONE))
    }

    @After fun tearDown() { tmp.deleteRecursively() }

    private suspend fun run(source: String, name: String = "Counter") = engine.run(source, ScriptPermissions(), name = name)

    private val counter = """
        local runs = (store.get("runs") or 0) + 1
        store.set("runs", runs)
        print(runs)
    """.trimIndent()

    @Test fun a_value_outlives_the_run() = runTest {
        assertEquals("1", run(counter).output.trim())
        assertEquals("2", run(counter).output.trim())
        assertEquals("3", run(counter).output.trim())
    }

    @Test fun each_script_keeps_its_own() = runTest {
        run(counter, name = "Counter")
        run(counter, name = "Counter")
        assertEquals("1", run(counter, name = "Another").output.trim())
        assertEquals("3", run(counter, name = "Counter").output.trim())
    }

    @Test fun strings_numbers_booleans_and_tables_come_back_as_they_went() = runTest {
        run(
            """
            store.set("name", "Pixel")
            store.set("pi", 3.25)
            store.set("on", true)
            store.set("seen", { "a.jpg", "b.jpg" })
            store.set("by", { size = 3, last = "c" })
            """.trimIndent(),
        )
        val r = run(
            """
            local seen, by = store.get("seen"), store.get("by")
            print(store.get("name"), store.get("pi"), store.get("on"), #seen, seen[2], by.size, by.last, store.get("nothing"))
            """.trimIndent(),
        )
        assertTrue(r.error ?: "", r.ok)
        assertEquals("Pixel\t3.25\ttrue\t2\tb.jpg\t3\tc\tnil", r.output.trim())
    }

    @Test fun nil_forgets_and_a_script_that_keeps_nothing_has_nothing_kept() = runTest {
        run("store.set(\"x\", 1)")
        assertEquals(setOf(ScriptKept.idOf("Counter")), kept.texts.keys)
        run("store.set(\"x\", nil)")
        assertEquals("nil", run("print(store.get(\"x\"))").output.trim())
        assertTrue(kept.texts.isEmpty())
    }

    @Test fun reading_alone_writes_nothing_and_a_damaged_copy_starts_empty() = runTest {
        run("print(store.get(\"x\"))")
        assertTrue(kept.texts.isEmpty())
        kept.texts[ScriptKept.idOf("Counter")] = "{ not json"
        assertEquals("1", run(counter).output.trim())
    }

    @Test fun an_id_is_a_safe_file_name_whatever_the_name() {
        for (name in listOf("Counter", "../../etc/passwd", "a/b\\c", "", "\u0000")) {
            assertTrue(name, Regex("[0-9a-f]{32}").matches(ScriptKept.idOf(name)))
        }
        assertFalse(ScriptKept.idOf("Counter") == ScriptKept.idOf("counter"))
    }

    @Test fun a_loop_of_sets_writes_once_and_a_failed_run_still_keeps_them() = runTest {
        val r = run("for i = 1, 5000 do store.set(\"i\", i) end\nerror(\"after the loop\")")
        assertFalse(r.ok)
        assertEquals("5000", run("print(store.get(\"i\"))").output.trim())
    }

    @Test fun too_much_is_refused_with_a_way_out() = runTest {
        val r = run("store.set(\"big\", string.rep(\"x\", 300 * 1024))")
        assertFalse(r.ok)
        assertTrue(r.error!!, r.error!!.contains("256 KB") && r.error!!.contains("fs.write"))
    }

    @Test fun deleting_a_script_forgets_what_it_kept() = runTest {
        run(counter)
        ScriptKept.forget(kept, "Counter")
        assertEquals("1", run(counter).output.trim())
    }

    @Test fun a_notification_goes_out_under_the_scripts_name() = runTest {
        val r = run("print(filet.notify(\"Sorted\", \"12 photos moved\"))\nfilet.notify(\"Only a title\")", name = "Photo sorter")
        assertTrue(r.error ?: "", r.ok)
        assertEquals("true", r.output.trim())
        assertEquals(
            listOf(Triple("Photo sorter", "Sorted", "12 photos moved"), Triple("Photo sorter", "Only a title", "")),
            posted,
        )
    }

    @Test fun with_no_app_around_it_both_say_so() = runTest {
        val bare = ScriptEngine(Vfs(listOf(LocalProvider(listOf(tmp)))))
        val stored = bare.run("store.set(\"a\", 1)", ScriptPermissions())
        assertFalse(stored.ok)
        assertTrue(stored.error!!, stored.error!!.contains("store is not available here"))
        val notified = bare.run("filet.notify(\"a\", \"b\")", ScriptPermissions())
        assertFalse(notified.ok)
        assertTrue(notified.error!!, notified.error!!.contains("filet.notify is not available here"))
    }
}
