package dev.niccc2007.filet.script

import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.LocalProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The written-down API and the installed one are the same.
 *
 * [ScriptApi] feeds the API page, the AI prompt and the editor's suggestions. A call the engine
 * installs that the list lacks is one nobody can find; a call the list names that the engine
 * lacks is a promise that fails at run time. Either fails here.
 */
class ScriptApiTest {

    private val engine = ScriptEngine(Vfs(listOf(LocalProvider(listOf(File(System.getProperty("java.io.tmpdir")))))))

    /** Every table the reference page lists, so a table added there is checked here too. */
    private val tables = ScriptApi.TABLES.map { it.first }.filter { it.isNotEmpty() }

    private suspend fun installed(): Map<String, Set<String>> {
        val list = tables.joinToString(", ") { "\"$it\"" }
        val r = engine.run(
            """
            for _, t in ipairs({ $list }) do
              local names = {}
              for k in pairs(_G[t]) do names[#names + 1] = k end
              table.sort(names)
              print(t .. "=" .. table.concat(names, ","))
            end
            local g = {}
            for _, n in ipairs({ "print", "sleep", "args", "input" }) do
              if _G[n] ~= nil then g[#g + 1] = n end
            end
            print("=" .. table.concat(g, ","))
            """.trimIndent(),
            ScriptPermissions(),
        )
        assertTrue(r.error ?: "", r.ok)
        return r.output.lines().filter { it.contains('=') }.associate { line ->
            line.substringBefore('=') to line.substringAfter('=').split(',').filter { it.isNotEmpty() }.toSet()
        }
    }

    @Test fun every_table_the_engine_installs_is_written_down_and_nothing_else() = runTest {
        val got = installed()
        assertTrue(tables.containsAll(listOf("fs", "paths", "filet", "ui", "io", "net", "json", "zip", "media", "store")))
        for (table in tables) {
            assertEquals("table $table", ScriptApi.names(table), got[table])
        }
        assertEquals(setOf("print", "sleep", "args", "input"), got[""])
        assertEquals(ScriptApi.names(""), setOf("print", "sleep", "args", "input"))
    }

    @Test fun every_table_has_its_line_on_the_page() {
        val tables = ScriptApi.ENTRIES.map { it.table }.toSet()
        assertEquals(tables, ScriptApi.TABLES.map { it.first }.toSet())
    }

    @Test fun the_prompt_names_every_call() {
        for (e in ScriptApi.ENTRIES) {
            assertTrue("prompt lacks ${e.call}", ScriptPrompt.TEXT.contains(e.call))
        }
        assertTrue(ScriptPrompt.TEXT.contains("@pick"))
    }

    @Test fun every_entry_says_what_it_does_and_shows_it() {
        for (e in ScriptApi.ENTRIES) {
            assertTrue(e.qualified, e.doc.isNotBlank() && e.example.isNotBlank() && e.returns.isNotBlank())
        }
        assertEquals(ScriptApi.ENTRIES.size, ScriptApi.ENTRIES.map { it.qualified }.toSet().size)
    }

    @Test fun every_known_folder_is_a_value_and_documented() {
        assertEquals(ScriptEngine.WELL_KNOWN.map { it.first }.toSet(), ScriptApi.names("paths"))
        assertTrue(ScriptApi.of("paths").all { it.isValue })
    }
}
