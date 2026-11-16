package dev.niccc2007.filet.script

import dev.niccc2007.filet.vfs.VPath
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
 * The calls added to widen what a script can do, held to the same sandbox as the rest: a pick
 * grants only what the header asked for, `filet` calls are checked before they reach the app, and
 * waiting for a person does not count against the time limit.
 */
class ScriptWideningTest {

    private lateinit var tmp: File
    private lateinit var allowed: File
    private lateinit var secret: File
    private lateinit var engine: ScriptEngine

    private fun vpath(f: File) = VPath.of("local", f.absolutePath.replace(File.separatorChar, '/'))

    @Before fun setUp() {
        tmp = File(System.getProperty("java.io.tmpdir"), "filet-wide-" + System.nanoTime())
        allowed = File(tmp, "allowed").apply { mkdirs() }
        secret = File(tmp, "secret").apply { mkdirs() }
        File(allowed, "a.txt").writeText("hello")
        File(allowed, "B.JPG").writeText("x")
        File(allowed, "deep/c.jpg").apply { parentFile!!.mkdirs() }.writeText("y")
        File(secret, "picked.txt").writeText("chosen")
        engine = ScriptEngine(Vfs(listOf(LocalProvider(listOf(tmp)))))
    }

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun reading(vararg dirs: File, pick: PickGrant = PickGrant.NONE, timeoutMs: Long = 5_000) =
        ScriptPermissions(read = dirs.map { vpath(it) }, timeoutMs = timeoutMs, pick = pick)

    /** A host that answers every question at once, or after a wait. */
    private class Host(private val answer: ScriptAnswer, private val waitMs: Long = 0) : ScriptHost {
        val said = ArrayList<String>()
        override suspend fun toast(text: String) { said += "toast:$text" }
        override suspend fun open(path: VPath) { said += "open:$path" }
        override suspend fun go(path: VPath) { said += "go:$path" }
        override suspend fun share(paths: List<VPath>) { said += "share:${paths.size}" }
        override suspend fun copy(text: String) { said += "copy:$text" }
        override suspend fun refresh() { said += "refresh" }
        override suspend fun ask(q: ScriptQuestion): ScriptAnswer {
            if (waitMs > 0) Thread.sleep(waitMs)
            return answer
        }
    }

    @Test fun stat_find_and_hash() = runTest {
        val a = vpath(File(allowed, "a.txt"))
        val r = engine.run(
            """
            local e = fs.stat("$a")
            print(e.name, e.size, e.dir)
            print(fs.stat("$a.missing") == nil)
            local found = fs.find("${vpath(allowed)}", "*.jpg")
            local names = {}
            for _, f in ipairs(found) do names[#names + 1] = f.name end
            table.sort(names)
            print(table.concat(names, ","))
            print(fs.hash("$a", "md5"))
            print(fs.hash("$a"))
            """.trimIndent(),
            reading(allowed),
        )
        assertTrue(r.error ?: "", r.ok)
        val lines = r.output.trim().lines()
        assertEquals("a.txt\t5\tfalse", lines[0])
        assertEquals("true", lines[1])
        assertEquals("B.JPG,c.jpg", lines[2])
        assertEquals("5d41402abc4b2a76b9719d911017c592", lines[3])
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", lines[4])
    }

    @Test fun find_outside_the_grant_is_refused_not_empty() = runTest {
        val r = engine.run("fs.find('${vpath(secret)}', '*')", reading(allowed))
        assertFalse(r.ok)
        assertTrue(r.error!!, r.error!!.startsWith("Denied"))
    }

    @Test fun json_round_trips() = runTest {
        val r = engine.run(
            """
            local t = json.decode('{"n": 3, "names": ["a", "b"], "ok": true, "none": null}')
            print(t.n, t.names[2], t.ok, t.none == nil)
            print(json.encode({ 1, 2, "x" }))
            print(json.encode({ b = 1, a = "q" }))
            """.trimIndent(),
            ScriptPermissions(),
        )
        assertTrue(r.error ?: "", r.ok)
        val lines = r.output.trim().lines()
        assertEquals("3\tb\ttrue\ttrue", lines[0])
        assertEquals("[1,2,\"x\"]", lines[1])
        assertEquals("{\"a\":\"q\",\"b\":1}", lines[2])
    }

    @Test fun the_known_folders_are_internal_storage_paths() = runTest {
        val r = engine.run("print(paths.download) print(paths.camera)", ScriptPermissions())
        assertEquals(listOf("local:///storage/emulated/0/Download", "local:///storage/emulated/0/DCIM/Camera"), r.output.trim().lines())
    }

    @Test fun the_app_calls_say_so_where_there_is_no_app() = runTest {
        val r = engine.run("filet.toast('hi')", ScriptPermissions())
        assertFalse(r.ok)
        assertTrue(r.error!!, r.error!!.contains("not available"))
    }

    @Test fun opening_or_sharing_a_file_needs_a_read_grant_on_it() = runTest {
        val host = Host(ScriptAnswer.None)
        val r = engine.run("filet.open('${vpath(File(secret, "picked.txt"))}')", reading(allowed), host = host)
        assertFalse(r.ok)
        assertTrue(r.error!!, r.error!!.startsWith("Denied"))
        assertTrue("the app was never asked", host.said.isEmpty())

        val ok = engine.run("filet.share({ '${vpath(File(allowed, "a.txt"))}' }) filet.toast('done')", reading(allowed), host = host)
        assertTrue(ok.error ?: "", ok.ok)
        assertEquals(listOf("share:1", "toast:done"), host.said)
    }

    @Test fun a_pick_without_the_header_line_is_refused() = runTest {
        val host = Host(ScriptAnswer.Paths(listOf(vpath(File(secret, "picked.txt")))))
        val r = engine.run("print(ui.pickfile('x'))", reading(allowed), host = host)
        assertFalse(r.ok)
        assertTrue(r.error!!, r.error!!.contains("@pick"))
    }

    @Test fun a_pick_read_grants_reading_what_was_picked_and_nothing_more() = runTest {
        val picked = vpath(File(secret, "picked.txt"))
        val host = Host(ScriptAnswer.Paths(listOf(picked)))
        val r = engine.run(
            """
            local p = ui.pickfile("Choose")
            print(fs.read(p))
            fs.write(p, "changed")
            """.trimIndent(),
            reading(allowed, pick = PickGrant.READ),
            host = host,
        )
        assertEquals("chosen", r.output.trim())
        assertFalse("a read pick cannot write", r.ok)
        assertEquals("chosen", File(secret, "picked.txt").readText())
        // The sibling it did not pick stays out of reach.
        val other = engine.run("ui.pickfile() print(fs.read('${vpath(File(secret, "other.txt"))}'))", reading(allowed, pick = PickGrant.READ), host = host)
        assertFalse(other.ok)
    }

    @Test fun a_pick_write_grants_changing_it() = runTest {
        val picked = vpath(File(secret, "picked.txt"))
        val r = engine.run(
            "local p = ui.pickfile() fs.write(p, 'changed') print('ok')",
            reading(allowed, pick = PickGrant.WRITE),
            host = Host(ScriptAnswer.Paths(listOf(picked))),
        )
        assertTrue(r.error ?: "", r.ok)
        assertEquals("changed", File(secret, "picked.txt").readText())
    }

    @Test fun waiting_for_an_answer_does_not_count_against_the_time_limit() = runTest {
        val r = engine.run(
            "print(ui.confirm('Go on?'))",
            ScriptPermissions(timeoutMs = 1_000),
            host = Host(ScriptAnswer.Yes(true), waitMs = 2_500),
        )
        assertTrue(r.error ?: "", r.ok)
        assertEquals("true", r.output.trim())
    }

    @Test fun a_dismissed_question_is_nil() = runTest {
        val r = engine.run(
            "print(ui.ask('Name?', 'x') == nil, ui.choose('Which', { 'a', 'b' }) == nil, ui.confirm('ok?'))",
            ScriptPermissions(),
            host = Host(ScriptAnswer.None),
        )
        assertEquals("true\ttrue\tfalse", r.output.trim())
    }

    @Test fun printed_text_arrives_as_it_is_printed() = runTest {
        val seen = ArrayList<String>()
        val r = engine.run("print('one') print('two', 2)", ScriptPermissions(), onOutput = { synchronized(seen) { seen += it } })
        assertTrue(r.ok)
        assertEquals(listOf("one\n", "two\t2\n"), seen)
    }

    @Test fun sleep_counts_and_the_limit_still_holds() = runTest {
        val r = engine.run("sleep(5000)", ScriptPermissions(timeoutMs = 1_000))
        assertFalse(r.ok)
        assertTrue(r.timedOut)
    }

    @Test fun an_error_names_its_line() = runTest {
        val r = engine.run("local a = 1\nlocal b = nil\nprint(b.x)", ScriptPermissions())
        assertFalse(r.ok)
        assertEquals(3, RunHistory.lineOf(r.error!!))
    }

    @Test fun the_pick_line_parses_and_reads_in_plain_words() {
        assertEquals(PickGrant.READ, ScriptPermissions.parse("-- @pick read\n").second.pick)
        assertEquals(PickGrant.WRITE, ScriptPermissions.parse("-- @pick write\n").second.pick)
        assertEquals(PickGrant.NONE, ScriptPermissions.parse("-- @pick everything\n").second.pick)
        val words = ScriptPermissions(pick = PickGrant.WRITE).describe()
        assertTrue(words.any { it.contains("pick") && it.contains("change") })
        assertFalse(ScriptPermissions(pick = PickGrant.READ).isEmpty)
    }

    @Test fun glob_is_whole_name_and_ignores_case() {
        assertTrue(Glob.of("*.jpg").matches("A.JPG"))
        assertFalse(Glob.of("*.jpg").matches("a.jpg.txt"))
        assertTrue(Glob.of("IMG_????.png").matches("img_0001.png"))
        assertFalse(Glob.of("a.b").matches("axb"))
    }
}
