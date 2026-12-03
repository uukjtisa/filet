package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.browser.FolderTotal
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

/** The engine on a real folder tree on disk. See [SizeEngine]. */
class SizeEngineTest {

    private val root: File = Files.createTempDirectory("size-engine").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun clean() {
        scope.cancel()
        root.deleteRecursively()
    }

    private fun v(f: File) = VPath("local", f.absolutePath.replace('\\', '/').let { if (it.startsWith("/")) it else "/$it" })
    private fun file(p: VPath) = File(p.path.let { if (Regex("^/[A-Za-z]:").containsMatchIn(it)) it.substring(1) else it })

    private val reads = AtomicInteger()
    private val readDirs = java.util.Collections.synchronizedList(ArrayList<VPath>())

    /** Lists a real folder; [hook] runs first, for the tests that change the tree mid-measure. */
    private fun lister(hook: suspend (VPath) -> Unit = {}): suspend (VPath) -> SizeEngine.Listing = { path ->
        hook(path)
        reads.incrementAndGet()
        readDirs += path
        val dir = file(path)
        val kids = dir.listFiles()
        when {
            !dir.exists() -> SizeEngine.Listing.Gone
            kids == null -> SizeEngine.Listing.Refused
            else -> SizeEngine.Listing.Read(kids.map { DirFacts.Entry(it.name, it.isDirectory, if (it.isDirectory) 0 else it.length()) })
        }
    }

    /** A tree of [dirs] folders of [files] files each, two levels deep. */
    private fun tree(top: File, dirs: Int, files: Int, bytes: Int = 100) {
        for (d in 1..dirs) {
            val a = File(top, "d$d").apply { mkdirs() }
            for (i in 1..files) File(a, "f$i").writeBytes(ByteArray(bytes))
            val b = File(a, "inner").apply { mkdirs() }
            File(b, "x").writeBytes(ByteArray(bytes * 2))
        }
    }

    private fun bytesOn(f: File): Long = f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun engine(store: SizeStore = MemorySizeStore(), lister: suspend (VPath) -> SizeEngine.Listing = lister()) =
        SizeEngine(store, lister, scope, tickMs = 10).also { it.start() }

    private fun settle(e: SizeEngine) = runBlocking {
        withTimeout(20_000) {
            // Twice idle in a row, so a reader between its read and its write is not missed.
            var calm = 0
            while (calm < 2) {
                delay(20)
                calm = if (e.idle()) calm + 1 else 0
            }
        }
        e.refresh()
    }

    @Test fun `a folder on screen is measured to a settled total of what is on disk`() {
        tree(root, dirs = 5, files = 4)
        val e = engine()
        e.demand(SizeClass.VISIBLE, listOf(v(root)))
        settle(e)
        assertEquals(FolderTotal.Settled(bytesOn(root)), e.total(v(root)))
        assertEquals(FolderTotal.Settled(bytesOn(File(root, "d3"))), e.total(v(File(root, "d3"))))
    }

    @Test fun `a re-measure reads only its own subtree, and the folders above follow it`() {
        tree(root, dirs = 6, files = 3)
        val e = engine()
        e.demand(SizeClass.VISIBLE, listOf(v(root)))
        settle(e)
        e.demand(SizeClass.VISIBLE, emptyList())
        val d2 = File(root, "d2")
        File(d2, "new").writeBytes(ByteArray(5_000))
        File(d2, "inner/x").delete()
        reads.set(0)
        readDirs.clear()
        e.remeasure(v(d2))
        settle(e)
        assertEquals("d2 and d2/inner, nothing else", 2, reads.get())
        assertTrue(readDirs.all { v(d2).contains(it) })
        assertEquals(FolderTotal.Settled(bytesOn(d2)), e.total(v(d2)))
        assertEquals(FolderTotal.Settled(bytesOn(root)), e.total(v(root)))
    }

    @Test fun `a folder deleted while the measure runs cannot leave the total short or negative`() {
        tree(root, dirs = 8, files = 2)
        val doomed = File(root, "d7")
        val e = engine(lister = lister { path ->
            // d7 goes after its parent listed it and just before its own read, so the read finds
            // it gone. The deletion used to ride on d1's read; the reads run in parallel, and when
            // d7 was read first (as on CI's runner) its bytes were counted before it went, which
            // no engine can see without a watcher. The race was the test's, not the engine's.
            if (path.name == "d7" && doomed.exists()) doomed.deleteRecursively()
        })
        e.demand(SizeClass.VISIBLE, listOf(v(root)))
        settle(e)
        assertEquals(FolderTotal.Settled(bytesOn(root)), e.total(v(root)))
    }

    @Test fun `a read overtaken by a newer listing of the same folder is dropped`() {
        val d = File(root, "slow").apply { mkdirs() }
        File(d, "old").writeBytes(ByteArray(10))
        val gate = CompletableDeferred<Unit>()
        val reading = CompletableDeferred<Unit>()
        val e = engine(lister = { path ->
            val listed = lister()(path)
            if (path.name == "slow") {
                reading.complete(Unit)
                gate.await()
            }
            listed
        })
        e.demand(SizeClass.VISIBLE, listOf(v(d)))
        runBlocking { withTimeout(10_000) { reading.await() } }
        // The pane lists it meanwhile, after a new file arrived.
        File(d, "new").writeBytes(ByteArray(90))
        e.offer(v(d), SizeEngine.Listing.Read(d.listFiles()!!.map { DirFacts.Entry(it.name, false, it.length()) }))
        gate.complete(Unit)
        settle(e)
        assertEquals(FolderTotal.Settled(100), e.total(v(d)))
    }

    @Test fun `a refused folder makes a floor, and a row with no record breathes from zero`() {
        val e = engine(lister = { path ->
            if (path.name == "locked") SizeEngine.Listing.Refused
            else SizeEngine.Listing.Read(listOf(DirFacts.Entry("a", false, 50), DirFacts.Entry("locked", true, 0)))
        })
        val top = VPath("local", "/t")
        e.demand(SizeClass.VISIBLE, listOf(top))
        settle(e)
        assertEquals(FolderTotal.AtLeast(50), e.total(top))
    }

    @Test fun `a kept record is shown at once as last known, and one stat settles it when nothing changed`() {
        val store = MemorySizeStore()
        val top = VPath("local", "/k")
        store.restore(top, DirState.LISTED, DirFacts(0, 0, 2, mtime = 7), listedAt = System.currentTimeMillis())
        store.restore(top.child("same"), DirState.LISTED, DirFacts(40, 1, 0, mtime = 7), listedAt = System.currentTimeMillis())
        store.restore(top.child("moved"), DirState.LISTED, DirFacts(60, 1, 0, mtime = 7), listedAt = System.currentTimeMillis())
        val listed = java.util.Collections.synchronizedList(ArrayList<String>())
        val e = SizeEngine(
            store,
            lister = { path ->
                listed += path.name
                val entries = if (path == top) {
                    listOf(DirFacts.Entry("same", true, 0), DirFacts.Entry("moved", true, 0))
                } else {
                    listOf(DirFacts.Entry("n", false, 5))
                }
                SizeEngine.Listing.Read(entries, mtime = 8)
            },
            scope = scope,
            stat = { path -> DirCheck.Stat(if (path.name == "moved") 8 else 7, 0) },
            tickMs = 10,
        ).also { it.start() }
        assertEquals(FolderTotal.LastKnown(100, checking = false), e.total(top))
        e.demand(SizeClass.VISIBLE, listOf(top))
        settle(e)
        assertEquals("only the folder whose time moved is read", listOf("moved"), listed.toList())
        assertEquals(FolderTotal.Settled(45), e.total(top))

        listed.clear()
        e.remeasure(top)
        settle(e)
        assertEquals("a measure by hand reads everything again", setOf("k", "same", "moved"), listed.toSet())
    }
}
