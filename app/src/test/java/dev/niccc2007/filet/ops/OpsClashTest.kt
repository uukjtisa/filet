package dev.niccc2007.filet.ops

import dev.niccc2007.filet.jobs.JobLedger
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.CollisionChoice
import dev.niccc2007.filet.vfs.provider.LocalProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** A copy or a move onto taken names: asked, merged, skipped, replaced, kept both. */
class OpsClashTest {

    private lateinit var tmp: File
    private lateinit var src: File
    private lateinit var dst: File
    private val asked = ArrayList<ClashQuestion>()
    private var reply: (ClashQuestion) -> ClashReply? = { null }

    private fun ops() = FileOperations(
        Vfs(listOf(LocalProvider(listOf(tmp)))), JobLedger(),
        clashAsker = { q -> asked += q; reply(q) },
    )

    @Before fun setUp() {
        tmp = File(System.getProperty("java.io.tmpdir"), "filet-opsclash-" + System.nanoTime())
        src = File(tmp, "src").apply { mkdirs() }
        dst = File(tmp, "dst").apply { mkdirs() }
    }

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun local(f: File): VPath = VPath.of("local", f.absolutePath.replace(File.separatorChar, '/'))
    private fun file(dir: File, name: String, body: String) = File(dir, name).apply { parentFile!!.mkdirs(); writeText(body) }
    private fun one(c: CollisionChoice, all: Boolean = false): (ClashQuestion) -> ClashReply? = { ClashReply.One(c, all) }

    @Test fun nothing_taken_asks_nothing() = runTest {
        val r = ops().copy(listOf(local(file(src, "a.txt", "new"))), local(dst))
        assertEquals(1, r.succeeded)
        assertTrue(asked.isEmpty())
    }

    @Test fun skip_leaves_what_is_there_and_is_no_failure() = runTest {
        file(dst, "a.txt", "old")
        reply = one(CollisionChoice.SKIP)
        val r = ops().copy(listOf(local(file(src, "a.txt", "new"))), local(dst))
        assertEquals("old", File(dst, "a.txt").readText())
        assertEquals(0, r.succeeded)
        assertEquals(1, r.skipped)
        assertTrue(r.failed.isEmpty())
    }

    @Test fun keep_both_gives_the_new_one_a_second_name() = runTest {
        file(dst, "a.txt", "old")
        reply = one(CollisionChoice.KEEP_BOTH)
        val r = ops().copy(listOf(local(file(src, "a.txt", "new"))), local(dst))
        assertEquals(1, r.succeeded)
        assertEquals("old", File(dst, "a.txt").readText())
        assertEquals(listOf("new"), dst.listFiles()!!.filter { it.name != "a.txt" }.map { it.readText() })
    }

    @Test fun replace_puts_the_new_one_there_and_leaves_nothing_aside() = runTest {
        file(dst, "a.txt", "old")
        reply = one(CollisionChoice.OVERWRITE)
        val r = ops().copy(listOf(local(file(src, "a.txt", "new"))), local(dst))
        assertEquals(1, r.succeeded)
        assertEquals("new", File(dst, "a.txt").readText())
        assertEquals(listOf("a.txt"), dst.list()!!.toList())
    }

    @Test fun a_move_that_replaces_takes_the_source_away() = runTest {
        file(dst, "a.txt", "old")
        val a = file(src, "a.txt", "new")
        reply = one(CollisionChoice.OVERWRITE)
        ops().move(listOf(local(a)), local(dst))
        assertEquals("new", File(dst, "a.txt").readText())
        assertFalse(a.exists())
    }

    @Test fun folders_of_one_name_merge_and_only_the_taken_file_is_asked() = runTest {
        file(dst, "Trip/one.jpg", "old one")
        file(src, "Trip/one.jpg", "new one")
        file(src, "Trip/two.jpg", "two")
        reply = one(CollisionChoice.SKIP)
        val r = ops().copy(listOf(local(File(src, "Trip"))), local(dst))
        assertEquals(1, asked.size)
        assertEquals("Trip", asked.single().merging)
        assertEquals("old one", File(dst, "Trip/one.jpg").readText())
        assertEquals("two", File(dst, "Trip/two.jpg").readText())
        assertFalse("no Trip (2)", File(dst, "Trip (2)").exists())
        assertTrue(r.failed.isEmpty())
    }

    @Test fun a_merging_move_keeps_a_folder_something_was_skipped_in() = runTest {
        file(dst, "Trip/one.jpg", "old one")
        file(src, "Trip/one.jpg", "new one")
        file(src, "Trip/two.jpg", "two")
        reply = one(CollisionChoice.SKIP)
        ops().move(listOf(local(File(src, "Trip"))), local(dst))
        assertTrue(File(src, "Trip/one.jpg").exists())
        assertFalse(File(src, "Trip/two.jpg").exists())
    }

    @Test fun a_merging_move_with_nothing_skipped_leaves_no_empty_folder() = runTest {
        file(dst, "Trip/one.jpg", "old one")
        file(src, "Trip/one.jpg", "new one")
        reply = one(CollisionChoice.OVERWRITE)
        ops().move(listOf(local(File(src, "Trip"))), local(dst))
        assertEquals("new one", File(dst, "Trip/one.jpg").readText())
        assertFalse(File(src, "Trip").exists())
    }

    @Test fun do_this_for_all_answers_the_rest_of_the_job() = runTest {
        for (n in listOf("a", "b", "c")) file(dst, "$n.txt", "old")
        reply = one(CollisionChoice.OVERWRITE, all = true)
        val r = ops().copy(listOf("a", "b", "c").map { local(file(src, "$it.txt", "new")) }, local(dst))
        assertEquals(1, asked.size)
        assertEquals(3, asked.single().items.size)
        assertEquals(3, r.succeeded)
        for (n in listOf("a", "b", "c")) assertEquals("new", File(dst, "$n.txt").readText())
    }

    @Test fun the_same_file_is_marked_same() = runTest {
        file(dst, "a.txt", "same body")
        file(dst, "b.txt", "old")
        reply = one(CollisionChoice.SKIP, all = true)
        ops().copy(listOf(local(file(src, "a.txt", "same body")), local(file(src, "b.txt", "new"))), local(dst))
        val items = asked.single().items.associate { it.from.name to it.same }
        assertEquals(mapOf("a.txt" to true, "b.txt" to false), items)
    }

    @Test fun pasted_into_its_own_folder_a_copy_is_a_second_one_never_a_question() = runTest {
        val a = file(dst, "a.txt", "body")
        val r = ops().copy(listOf(local(a)), local(dst))
        assertEquals(1, r.succeeded)
        assertTrue(asked.isEmpty())
        assertEquals(2, dst.list()!!.size)
    }

    @Test fun a_fixed_choice_never_asks() = runTest {
        file(dst, "a.txt", "old")
        val r = ops().copy(listOf(local(file(src, "a.txt", "new"))), local(dst), Clashes.always(CollisionChoice.SKIP))
        assertTrue(asked.isEmpty())
        assertEquals(1, r.skipped)
    }
}
