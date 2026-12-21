package dev.niccc2007.filet.ops

import dev.niccc2007.filet.clash.ClashWords
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.vfs.VNode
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

/** The rules of a taken name and the one-per-job policy that asks about it. */
class ClashesTest {

    private lateinit var tmp: File
    private lateinit var vfs: Vfs

    @Before fun setUp() {
        tmp = File(System.getProperty("java.io.tmpdir"), "filet-clash-" + System.nanoTime())
        check(tmp.mkdirs())
        vfs = Vfs(listOf(LocalProvider(listOf(tmp))))
    }

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun node(name: String, size: Long = 10, mtime: Long = 1_000_000L, dir: Boolean = false) =
        VNode(VPath.of("local", "/x/$name"), dir, size, mtime)

    private fun local(f: File): VPath = VPath.of("local", f.absolutePath.replace(File.separatorChar, '/'))

    private suspend fun stat(f: File) = vfs.stat(local(f))!!

    @Test fun dates_two_seconds_apart_are_one_date() {
        assertEquals(-1, ClashRules.newer(node("a", mtime = 10_000), node("b", mtime = 11_500)))
        assertEquals(0, ClashRules.newer(node("a", mtime = 20_000), node("b", mtime = 10_000)))
        assertEquals(1, ClashRules.newer(node("a", mtime = 10_000), node("b", mtime = 20_000)))
        assertEquals(-1, ClashRules.newer(node("a", mtime = 0), node("b", mtime = 20_000)))
    }

    @Test fun a_small_file_is_compared_whole_and_a_large_one_at_both_ends() {
        assertTrue(ClashRules.samples(0).isEmpty())
        assertEquals(listOf(0L until 100L), ClashRules.samples(100))
        val big = 10L * ClashRules.SAMPLE
        assertEquals(listOf(0L until ClashRules.SAMPLE.toLong(), (big - ClashRules.SAMPLE) until big), ClashRules.samples(big))
    }

    @Test fun same_means_same_bytes_not_same_date() = runTest {
        val a = File(tmp, "a.txt").apply { writeText("hello world") }
        val b = File(tmp, "b.txt").apply { writeText("hello world"); setLastModified(a.lastModified() - 86_400_000) }
        val c = File(tmp, "c.txt").apply { writeText("hello worlD") }
        assertTrue(ClashRules.same(vfs, stat(a), stat(b)))
        assertFalse("one size, other bytes", ClashRules.same(vfs, stat(a), stat(c)))
        val d = File(tmp, "d").apply { mkdirs() }
        assertFalse(ClashRules.same(vfs, stat(d), stat(d)))
    }

    @Test fun a_large_file_differing_only_in_its_last_bytes_is_not_the_same() = runTest {
        val body = ByteArray(5 * ClashRules.SAMPLE) { (it % 251).toByte() }
        val a = File(tmp, "a.bin").apply { writeBytes(body) }
        val b = File(tmp, "b.bin").apply { writeBytes(body.copyOf().also { it[it.size - 1] = 7 }) }
        assertFalse(ClashRules.same(vfs, stat(a), stat(b)))
        val c = File(tmp, "c.bin").apply { writeBytes(body) }
        assertTrue(ClashRules.same(vfs, stat(a), stat(c)))
    }

    private class Asker(vararg replies: ClashReply?) : ClashAsker {
        val asked = ArrayList<ClashQuestion>()
        private val queue = ArrayDeque(replies.toList())
        override suspend fun ask(q: ClashQuestion): ClashReply? { asked += q; return queue.removeFirstOrNull() }
    }

    private val into = VPath.of("local", "/into")

    private suspend fun Clashes.on(item: ClashItem, level: List<ClashItem> = listOf(item), counted: IntArray = IntArray(1)) =
        decide(item, 7, JobKind.COPY, into, null) { counted[0]++; level }

    @Test fun a_fixed_choice_never_asks() = runTest {
        assertEquals(CollisionChoice.OVERWRITE, Clashes.always(CollisionChoice.OVERWRITE).on(ClashItem(node("a"), node("a"))))
    }

    @Test fun nobody_to_ask_keeps_both() = runTest {
        assertEquals(CollisionChoice.KEEP_BOTH, Clashes.asking(null).on(ClashItem(node("a"), node("a"))))
        assertEquals(CollisionChoice.KEEP_BOTH, Clashes.asking(Asker(null)).on(ClashItem(node("a"), node("a"))))
    }

    @Test fun do_this_for_all_is_asked_once() = runTest {
        val a = Asker(ClashReply.One(CollisionChoice.SKIP, forAll = true))
        val c = Clashes.asking(a)
        val one = ClashItem(node("one"), node("one"))
        val two = ClashItem(node("two"), node("two"))
        assertEquals(CollisionChoice.SKIP, c.on(one, listOf(one, two)))
        assertEquals(CollisionChoice.SKIP, c.on(two, listOf(one, two)))
        assertEquals(1, a.asked.size)
        assertEquals(2, a.asked.single().items.size)
    }

    @Test fun this_one_only_asks_again_for_the_next() = runTest {
        val a = Asker(ClashReply.One(CollisionChoice.SKIP, forAll = false), ClashReply.One(CollisionChoice.OVERWRITE, forAll = false))
        val c = Clashes.asking(a)
        val one = ClashItem(node("one"), node("one"))
        val two = ClashItem(node("two"), node("two"))
        val counted = IntArray(1)
        assertEquals(CollisionChoice.SKIP, c.on(one, listOf(one, two), counted))
        assertEquals(CollisionChoice.OVERWRITE, c.on(two, listOf(one, two), counted))
        assertEquals("the second question says it is the second", 1, a.asked[1].at)
        assertEquals("the folder is listed once", 1, counted[0])
    }

    @Test fun the_list_answers_every_item_in_it() = runTest {
        val one = ClashItem(node("one"), node("one"))
        val two = ClashItem(node("two"), node("two"))
        val a = Asker(ClashReply.Each(mapOf(one.from.path to CollisionChoice.KEEP_BOTH, two.from.path to CollisionChoice.SKIP)))
        val c = Clashes.asking(a)
        assertEquals(CollisionChoice.KEEP_BOTH, c.on(one, listOf(one, two)))
        assertEquals(CollisionChoice.SKIP, c.on(two, listOf(one, two)))
        assertEquals(1, a.asked.size)
    }

    @Test fun the_question_carries_the_jobs_own_words() = runTest {
        val a = Asker(null)
        val c = Clashes.asking(a).apply { count = 3; doing = "Restoring"; source = "Bin" }
        c.on(ClashItem(node("a"), node("a")))
        val q = a.asked.single()
        assertEquals("Restoring", ClashWords.doing(q))
        assertEquals("from Bin", ClashWords.from(q, q.items.first()))
        assertEquals(3, q.count)
    }

    @Test fun the_words() {
        assertEquals("a.jpg is in Camera already", ClashWords.title("a.jpg", "Camera"))
        assertEquals("1 of 12 names taken · Copying 40 items", ClashWords.sub("Copying", 0, 12, 40, null))
        assertEquals("Moving 1 item", ClashWords.sub("Moving", 0, 1, 1, null))
        assertEquals("Copying Trip into Trip", ClashWords.sub("Copying", 0, 1, 1, "Trip"))
        assertEquals("12 names are taken in Camera", ClashWords.many(12, "Camera"))
        assertEquals("Moving", ClashWords.doing(JobKind.MOVE))
        assertEquals("Copying", ClashWords.doing(JobKind.COPY))
    }
}
