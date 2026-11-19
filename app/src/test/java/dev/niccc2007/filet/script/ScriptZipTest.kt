package dev.niccc2007.filet.script

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import dev.niccc2007.filet.vfs.provider.LocalProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The `zip` table: made, listed and extracted through the browser's own archive readers and
 * writers, under the same grants as every other call, and never leaving half of anything behind.
 */
class ScriptZipTest {

    private lateinit var tmp: File
    private lateinit var src: File
    private lateinit var out: File
    private lateinit var engine: ScriptEngine

    private fun vpath(f: File) = VPath.of("local", f.absolutePath.replace(File.separatorChar, '/'))

    @Before fun setUp() {
        tmp = File(System.getProperty("java.io.tmpdir"), "filet-zip-" + System.nanoTime())
        src = File(tmp, "src").apply { mkdirs() }
        out = File(tmp, "out").apply { mkdirs() }
        File(src, "a.txt").writeText("alpha")
        File(src, "sub/b.txt").apply { parentFile!!.mkdirs() }.writeText("beta")
        File(src, "empty").mkdirs()
        engine = ScriptEngine(Vfs(listOf(LocalProvider(listOf(tmp)), ArchiveProvider())))
    }

    @After fun tearDown() { tmp.deleteRecursively() }

    private suspend fun run(source: String, vararg args: File, read: List<File> = listOf(src), write: List<File> = listOf(out)) =
        engine.run(
            source,
            ScriptPermissions(read = read.map { vpath(it) }, write = write.map { vpath(it) }),
            args = args.map { vpath(it).toString() },
        )

    @Test fun made_listed_read_and_extracted_twice() = runTest {
        val r = run(
            """
            local made, n = zip.make(args[1], fs.join(args[2], "pack.zip"))
            print("made", fs.name(made), n)
            local names = {}
            for _, e in ipairs(zip.list(made)) do
              names[#names + 1] = e.inner .. (e.dir and "/" or "")
              if e.inner == "src/a.txt" then print("member", fs.read(e.path)) end
            end
            table.sort(names)
            print(table.concat(names, ","))
            local dir, files = zip.extract(made, args[2])
            print("into", fs.name(dir), files)
            print("again", fs.name((zip.extract(made, args[2]))))
            """.trimIndent(),
            src, out,
        )
        assertTrue(r.error + "\n" + r.output, r.ok)
        val lines = r.output.lines()
        assertEquals("made\tpack.zip\t2", lines[0])
        // Read through the member's own path, on the strength of the archive's grant.
        assertTrue(r.output, lines.contains("member\talpha"))
        // The empty folder survives the trip: it has an entry of its own.
        assertTrue(r.output, lines.contains("src/,src/a.txt,src/empty/,src/sub/,src/sub/b.txt"))
        assertTrue(r.output, lines.contains("into\tpack\t2"))
        // A second extraction never lands on the first: it is numbered, as Filet's Extract is.
        assertTrue(r.output, lines.contains("again\tpack (2)"))
        assertEquals("beta", File(out, "pack/src/sub/b.txt").readText())
        assertTrue(File(out, "pack/src/empty").isDirectory)
        assertEquals("alpha", File(out, "pack (2)/src/a.txt").readText())
    }

    @Test fun a_tar_gz_is_made_by_its_name() = runTest {
        val r = run(
            """
            local made = zip.make({ fs.join(args[1], "a.txt"), fs.join(args[1], "sub") }, fs.join(args[2], "two.tar.gz"))
            for _, e in ipairs(zip.list(made)) do print(e.inner) end
            """.trimIndent(),
            src, out,
        )
        assertTrue(r.error + "\n" + r.output, r.ok)
        assertEquals(setOf("a.txt", "sub", "sub/b.txt"), r.output.lines().filter { it.isNotBlank() }.toSet())
    }

    @Test fun an_archive_already_there_is_not_replaced() = runTest {
        File(out, "keep.zip").writeText("not mine to replace")
        val r = run("zip.make(args[1], fs.join(args[2], \"keep.zip\"))", src, out)
        assertFalse(r.ok)
        assertTrue(r.error!!, r.error!!.contains("already there"))
        assertEquals("not mine to replace", File(out, "keep.zip").readText())
    }

    @Test fun an_archive_cannot_go_inside_what_it_is_made_from() = runTest {
        val r = run("zip.make(args[1], fs.join(args[1], \"self.zip\"))", src, write = listOf(src))
        assertFalse(r.ok)
        assertTrue(r.error!!, r.error!!.contains("cannot go inside"))
        assertFalse(File(src, "self.zip").exists())
    }

    @Test fun only_the_types_a_stream_can_carry_are_made() = runTest {
        for (name in listOf("a.7z", "a.rar", "a.txt")) {
            val r = run("zip.make(args[1], fs.join(args[2], \"$name\"))", src, out)
            assertFalse(name, r.ok)
            assertFalse(name, File(out, name).exists())
        }
    }

    @Test fun making_needs_write_where_it_goes_and_extracting_needs_it_too() = runTest {
        val made = run("zip.make(args[1], fs.join(args[2], \"p.zip\"))", src, src, write = emptyList())
        assertFalse(made.ok)
        assertTrue(made.error!!, made.error!!.startsWith("Denied"))

        File(src, "ready.zip").let { z -> ZipOutputStream(z.outputStream()).use { it.putNextEntry(ZipEntry("x.txt")); it.write("x".toByteArray()) } }
        val extracted = run("zip.extract(args[1], args[2])", File(src, "ready.zip"), out, write = emptyList())
        assertFalse(extracted.ok)
        assertTrue(extracted.error!!, extracted.error!!.startsWith("Denied"))
        assertTrue(out.list()!!.isEmpty())
    }

    @Test fun listing_needs_read_on_the_archive() = runTest {
        File(out, "o.zip").let { z -> ZipOutputStream(z.outputStream()).use { it.putNextEntry(ZipEntry("x.txt")); it.write("x".toByteArray()) } }
        val r = run("zip.list(args[1])", File(out, "o.zip"), read = listOf(src), write = emptyList())
        assertFalse(r.ok)
        assertTrue(r.error!!, r.error!!.startsWith("Denied"))
    }

    @Test fun a_file_that_is_not_an_archive_says_so() = runTest {
        val r = run("zip.list(args[1])", File(src, "a.txt"))
        assertFalse(r.ok)
        assertTrue(r.error!!, r.error!!.contains("is not an archive"))
    }

    /**
     * A member named to climb out of the folder it is extracted into. Whether the reader drops the
     * climb or the extraction refuses it, nothing lands outside, and a refusal leaves no folder.
     */
    @Test fun a_member_that_climbs_out_never_lands_outside() = runTest {
        val evil = File(src, "evil.zip")
        ZipOutputStream(evil.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("../../escaped.txt"))
            z.write("out".toByteArray())
            z.putNextEntry(ZipEntry("fine.txt"))
            z.write("in".toByteArray())
        }
        val r = run("print(zip.extract(args[1], args[2]))", evil, out)
        assertFalse(File(tmp, "escaped.txt").exists())
        assertFalse(File(out, "escaped.txt").exists())
        assertFalse(File(tmp.parentFile, "escaped.txt").exists())
        if (!r.ok) assertTrue(out.list()!!.isEmpty())
    }
}
