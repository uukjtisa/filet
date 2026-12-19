package dev.niccc2007.filet.nearby

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** The zips the sharing server hands out: every folder in them, and never one that looks whole and is not. */
class ShareZipTest {

    private val tree = HashMap<String, List<VNode>>()
    private val text = HashMap<String, String>()

    private fun p(s: String) = VPath.of("local", s)
    private fun dir(s: String, vararg kids: VNode) = VNode(p(s), isDir = true, size = -1, mtime = 0).also { tree[p(s).toString()] = kids.toList() }
    private fun file(s: String, t: String = s) = VNode(p(s), isDir = false, size = t.length.toLong(), mtime = 0).also { text[p(s).toString()] = t }

    private fun zip(
        open: (VPath) -> InputStream = { ByteArrayInputStream((text[it.toString()] ?: throw IOException("no")).toByteArray()) },
        fill: (ShareZip, ZipOutputStream) -> ShareZip.Made,
    ): Pair<Map<String, String>, ShareZip.Made> {
        val bytes = ByteArrayOutputStream()
        val z = ZipOutputStream(bytes)
        val made = fill(ShareZip({ tree[it.toString()] ?: throw IOException("no folder") }, open), z)
        z.finish()
        val got = LinkedHashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes.toByteArray())).use { i ->
            while (true) { val e = i.nextEntry ?: break; got[e.name] = i.readBytes().decodeToString() }
        }
        return got to made
    }

    @Test fun several_items_keep_the_folders_among_them() {
        val trip = dir("/a/Trip", file("/a/Trip/one.txt", "1"), dir("/a/Trip/in", file("/a/Trip/in/two.txt", "2")))
        val (got, made) = zip { s, z -> s.items(z, listOf(file("/a/note.txt", "n"), trip)) }
        assertEquals(mapOf("note.txt" to "n", "Trip/one.txt" to "1", "Trip/in/two.txt" to "2"), got)
        assertEquals(ShareZip.Made(3, 0), made)
    }

    @Test fun one_folder_is_its_contents_with_the_tree_inside() {
        val trip = dir("/a/Trip", file("/a/Trip/one.txt", "1"), dir("/a/Trip/in", file("/a/Trip/in/two.txt", "2")), dir("/a/Trip/empty"))
        val (got, _) = zip { s, z -> s.folder(z, trip) }
        assertEquals(setOf("one.txt", "in/two.txt", "empty/"), got.keys)
    }

    @Test fun an_empty_folder_is_still_a_zip() {
        val (got, _) = zip { s, z -> s.folder(z, dir("/a/Nothing")) }
        assertEquals(setOf("Nothing/"), got.keys)
    }

    @Test fun two_items_with_one_name_both_arrive() {
        val (got, _) = zip { s, z -> s.items(z, listOf(file("/a/x.txt", "a"), file("/b/X.txt", "b"))) }
        assertEquals(mapOf("x.txt" to "a", "X (2).txt" to "b"), got)
    }

    @Test fun a_file_that_cannot_be_opened_is_left_out_and_counted() {
        val gone = VNode(p("/a/T/gone"), isDir = false, size = 5, mtime = 0)
        val (got, made) = zip { s, z -> s.folder(z, dir("/a/T", file("/a/T/ok", "k"), gone)) }
        assertEquals(setOf("ok"), got.keys)
        assertEquals(" (1 left out)", made.words)
    }

    @Test fun a_read_that_breaks_off_is_thrown_never_a_short_file() {
        val broken = object : InputStream() {
            var n = 0
            override fun read(): Int = if (n++ < 3) 1 else throw IOException("cut")
        }
        assertThrows(IOException::class.java) { zip(open = { broken }) { s, z -> s.folder(z, dir("/a/T", file("/a/T/f"))) } }
    }

    @Test fun a_folder_that_cannot_be_read_at_all_is_thrown() {
        val lost = VNode(p("/lost"), isDir = true, size = -1, mtime = 0)
        assertThrows(IOException::class.java) { zip { s, z -> s.folder(z, lost) } }
        assertThrows(IOException::class.java) { zip { s, z -> s.items(z, listOf(lost)) } }
    }
}
