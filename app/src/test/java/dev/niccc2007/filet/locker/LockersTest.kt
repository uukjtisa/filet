package dev.niccc2007.filet.locker

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.VfsException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

/** Several Lockers: their paths, their list, their records, and a backup looked inside. */
class LockersTest {

    // ── paths ──

    @Test
    fun `a Locker path carries its id first, and its own path after`() {
        val p = LockerPaths.of("ab12cd34", "/Trips/a.jpg")
        assertEquals("locker:///ab12cd34/Trips/a.jpg", p.toString())
        assertEquals("ab12cd34", LockerPaths.idOf(p))
        assertEquals("/Trips/a.jpg", LockerPaths.relOf(p))
        assertEquals(LockerPaths.rootOf("ab12cd34"), LockerPaths.of("ab12cd34", "/"))
        assertEquals("/", LockerPaths.relOf(LockerPaths.rootOf("ab12cd34")))
        assertTrue(LockerPaths.isTop(LockerPaths.rootOf("main")))
        assertFalse(LockerPaths.isTop(p))
        assertNull(LockerPaths.idOf(VPath(LockerPaths.SCHEME, "/")))
        assertNull(LockerPaths.idOf(VPath("local", "/main/x")))
    }

    @Test
    fun `only ids this phone makes are Locker ids`() {
        assertTrue(LockerPaths.validId("main"))
        assertTrue(LockerPaths.validId(LockerPaths.newId()))
        assertTrue(LockerPaths.isBackupId(LockerPaths.newId(backup = true)))
        assertFalse(LockerPaths.isBackupId(LockerPaths.newId()))
        assertFalse(LockerPaths.validId("Trips"))
        assertFalse(LockerPaths.validId("../etc"))
        assertFalse(LockerPaths.validId(null))
        assertTrue((1..50).map { LockerPaths.newId() }.none { it == LockerPaths.MAIN })
    }

    @Test
    fun `a saved tab at the bare top comes back in the first Locker`() {
        assertEquals(LockerPaths.ROOT, LockerPaths.upgraded(VPath(LockerPaths.SCHEME, "/")))
        val other = LockerPaths.of("ab12cd34", "/x")
        assertEquals(other, LockerPaths.upgraded(other))
    }

    @Test
    fun `what is read out of a Locker is known by its Locker, in a path or in the cache`() {
        assertEquals("ab12cd34", LockerPaths.idIn("locker:///ab12cd34/Trips/a.jpg"))
        assertEquals("main", LockerPaths.idIn("archive://locker:///main/x.zip!/a.txt"))
        val cache = "/data/user/0/dev.niccc2007.filet/cache/" + dev.niccc2007.filet.data.FiletStore.PRIVATE_FOLDER + "/ab12cd34/zips/x.zip"
        assertEquals("ab12cd34", LockerPaths.idIn(cache))
        assertNull(LockerPaths.idIn("local:///storage/emulated/0/a.jpg"))
        val root = File("/tmp/private")
        assertEquals(File(root, "ab12cd34"), dev.niccc2007.filet.data.FiletStore.lockerScratchFor(root, "locker:///ab12cd34/a"))
        assertEquals(File(root, "main"), dev.niccc2007.filet.data.FiletStore.lockerScratchFor(root, "local:///a"))
    }

    // ── the list ──

    @Test
    fun `a phone from before has its one Locker, keeping its count setting`() {
        val r = LockerRoster.decode(null, showCountBefore = true)
        assertEquals(listOf(LockerRoster.Entry("main", "Locker", showCount = true)), r.entries)
        assertEquals(r, LockerRoster.decode("not json", showCountBefore = true))
    }

    @Test
    fun `asking for the password to erase is kept per Locker, and off until turned on`() {
        val r = LockerRoster.decode(null)
        assertEquals(false, r.of("main")!!.eraseAsks)
        val on = r.eraseAsks("main", true)
        assertEquals(true, LockerRoster.decode(on.encode()).of("main")!!.eraseAsks)
        assertEquals(false, LockerRoster.decode(on.eraseAsks("main", false).encode()).of("main")!!.eraseAsks)
    }

    @Test
    fun `the list reads back as it was written, leaving out what does not read`() {
        val r = LockerRoster.decode(null).rename("main", "Work").showCount("main", true)
        assertEquals(r, LockerRoster.decode(r.encode()))
        val junk = """[{"id":"main","name":"Locker"},{"id":"../x","name":"Bad"},{"id":"ab12cd34"},{"id":"zz99zz99","name":"Old"}]"""
        assertEquals(listOf("main", "zz99zz99"), LockerRoster.decode(junk).ids)
    }

    @Test
    fun `erasing the Locker leaves it unmade, under the first name, to set up again`() {
        val r = LockerRoster.decode(null).rename("main", "Work")
        assertEquals(listOf(LockerRoster.Entry("main", "Locker")), r.remove("main").entries)
    }

    @Test
    fun `names are tidied, and a blank one is refused`() {
        val r = LockerRoster.decode(null).rename("main", "Work")
        assertEquals("Work stuff", LockerRoster.clean("  Work   stuff "))
        assertNull(LockerRoster.clean("   "))
        assertEquals(LockerRoster.MAX_NAME, LockerRoster.clean("x".repeat(90))!!.length)
        assertNotNull(LockerRoster.refusal(r, " ", self = "main"))
        assertNull(LockerRoster.refusal(r, "work", self = "main"))
        assertNull(LockerRoster.refusal(r, "Photos", self = "main"))
    }

    // ── its record ──

    @Test
    fun `a record from before ids moves its share paths over once`() {
        val shared = """[{"path":"locker:\/\/\/Bank\/march.pdf","n":1},{"path":"local:///x"}]"""
        val old = LockerMeta.DEFAULT.withShared(shared)
        val up = old.upgraded("main")
        assertTrue(up.shared!!.contains("locker:///main/Bank/march.pdf") || up.shared!!.contains("locker:\\/\\/\\/main\\/Bank\\/march.pdf"))
        assertFalse(up.shared!!.contains("locker:///Bank"))
        // Once: a folder called "main" at the top is not moved again.
        assertEquals(up, up.upgraded("main"))
    }

    @Test
    fun `rules, view and name travel in the record, and an added backup leaves its shares behind`() {
        val r = LockerMeta.Rules(lockOnLeave = false, holdMode = HoldMode.EVERYWHERE, holdMs = 60_000)
        val m = LockerMeta.DEFAULT.withRules(r).withView("""{"show":"grid"}""").withName("Work").withShared("[1]").withFast("[2]")
        val back = LockerMeta.decode(m.encode())
        assertEquals(r, back.rules)
        assertTrue(back.hasRules)
        assertEquals("""{"show":"grid"}""", back.view)
        assertEquals("Work", back.name)
        val added = back.forAdded()
        assertNull(added.shared)
        assertNull(added.fast)
        assertEquals("Work", added.name)
        assertEquals(LockerMeta.Rules(), LockerMeta.DEFAULT.rules)
        assertFalse(LockerMeta.DEFAULT.hasRules)
    }

    // ── the shade ──

    @Test
    fun `the notice names the Locker and runs to its end`() {
        val h1 = Hold(HoldMode.EVERYWHERE, 0, 60_000)
        val h2 = Hold(HoldMode.EVERYWHERE, 0, 120_000)
        val inFilet = Hold(HoldMode.IN_FILET, 0, 999_000)
        assertNull(LockerNotice.words(listOf(LockerNotice.Held("Work", inFilet)), 0))
        assertEquals("Locker open", LockerNotice.words(listOf(LockerNotice.Held("Locker", h1)), 0)!!.title)
        assertEquals("“Work” open", LockerNotice.words(listOf(LockerNotice.Held("Work", h1)), 0)!!.title)
        // Never a count: one Locker. Two holds at once would say the longer.
        val two = LockerNotice.words(listOf(LockerNotice.Held("Locker", h1), LockerNotice.Held("Work", h2)), 0)!!
        assertEquals("“Work” open", two.title)
        assertEquals(120_000, two.leftMs)
    }

    // ── two Lockers behind one drive ──

    private val root: File = Files.createTempDirectory("lockers").toFile()

    @After fun clean() {
        root.deleteRecursively()
    }

    private fun vault(id: String) = LockerVault(File(root, id), File(root, "$id-scratch"), rounds = 1000, id = id)

    @Test
    fun `each Locker answers only for its own paths, and a move between two seals again`() = runBlocking {
        val a = vault("main").apply { create("a-pw".toCharArray()) }
        val b = vault("ab12cd34").apply { create("b-pw".toCharArray()) }
        val fs = LockerProvider { id -> listOf(a, b).firstOrNull { it.id == id } }
        val bytes = Random(3).nextBytes(70_000)
        fs.openWrite(LockerPaths.of("main", "/a.bin"), append = false).use { it.write(bytes) }
        assertEquals(listOf("a.bin"), fs.list(LockerPaths.rootOf("main")).map { it.name })
        assertTrue(fs.list(LockerPaths.rootOf("ab12cd34")).isEmpty())
        assertEquals(LockerPaths.of("main", "/a.bin"), fs.list(LockerPaths.rootOf("main")).single().path)
        // Across two Lockers there is no move in place: Vfs copies and deletes.
        assertNull(fs.moveWithin(LockerPaths.of("main", "/a.bin"), LockerPaths.of("ab12cd34", "/a.bin")))
        val vfs = Vfs(listOf(fs))
        vfs.move(LockerPaths.of("main", "/a.bin"), LockerPaths.rootOf("ab12cd34"))
        assertTrue(fs.list(LockerPaths.rootOf("main")).isEmpty())
        assertArrayEquals(bytes, fs.openRead(LockerPaths.of("ab12cd34", "/a.bin")).use { it.readBytes() })
        // Locking one leaves the other open.
        a.lock()
        assertTrue(runCatching { fs.list(LockerPaths.rootOf("main")) }.exceptionOrNull() is VfsException.AccessDenied)
        assertEquals(1, fs.list(LockerPaths.rootOf("ab12cd34")).size)
        // A Locker this phone does not have is not found, and the bare top lists nothing.
        assertTrue(runCatching { fs.list(LockerPaths.rootOf("zz99zz99")) }.exceptionOrNull() is VfsException.NotFound)
        assertTrue(fs.list(VPath(LockerPaths.SCHEME, "/")).isEmpty())
    }

    @Test
    fun `a backup carries its name and rules, sealed, and brings them in`() {
        val old = vault("main").apply { create("phone-pw".toCharArray()) }
        old.writeMeta(LockerMeta.DEFAULT.withRules(LockerMeta.Rules(blockScreens = false)).withShared("[1]").encode())
        val out = ByteArrayOutputStream()
        assertEquals(LockerVault.Backup.DONE, old.exportBackup(out, "backup-pw".toCharArray(), name = "Work"))
        // Not readable as text in the zip.
        assertFalse(String(out.toByteArray(), Charsets.ISO_8859_1).contains("Work"))
        val fresh = LockerVault(File(File(root, "lockers"), "ab12cd34"), File(root, "fresh-scratch"), rounds = 1000, id = "ab12cd34")
        var got: LockerMeta? = null
        assertEquals(LockerVault.Backup.DONE, fresh.importBackup(out.toByteArray().inputStream(), "backup-pw".toCharArray(), onMeta = { got = it }))
        assertEquals("Work", got!!.name)
        assertEquals(false, got!!.rules.blockScreens)
        val kept = LockerMeta.decode(fresh.readMeta())
        assertEquals("Work", kept.name)
        assertNull(kept.shared)
    }

    @Test
    fun `a backup looked inside reads every file where it is, and refuses every change`() = runBlocking {
        val old = vault("main").apply { create("phone-pw".toCharArray()) }
        val fsOld = LockerProvider(old)
        val big = Random(9).nextBytes(300_000)
        fsOld.create(LockerPaths.of("main", "/Trips"), isDir = true)
        fsOld.openWrite(LockerPaths.of("main", "/Trips/a.bin"), append = false).use { it.write(big) }
        val file = File(root, "Work 2026-11-28.filetlocker")
        file.outputStream().use { assertEquals(LockerVault.Backup.DONE, old.exportBackup(it, "backup-pw".toCharArray(), name = "Work")) }

        val id = LockerPaths.newId(backup = true)
        val (wrong, none) = LockerLook.open(file, File(root, "look-w"), File(root, "look-ws"), id, "nope".toCharArray())
        assertEquals(LockerLook.Result.WRONG_PASSWORD, wrong)
        assertNull(none)

        val (r, opened) = LockerLook.open(file, File(root, "look"), File(root, "look-s"), id, "backup-pw".toCharArray())
        assertEquals(LockerLook.Result.OPEN, r)
        assertEquals("Work", opened!!.name)
        val v = opened.vault
        assertTrue(v.readOnly)
        val fs = LockerProvider(v)
        val path = LockerPaths.of(id, "/Trips/a.bin")
        assertArrayEquals(big, fs.openRead(path).use { it.readBytes() })
        // A read from the middle, then one from before it: the zip is read on, then started again.
        assertArrayEquals(big.copyOfRange(200_000, 200_100), fs.readRange(path, 200_000, 200_100))
        assertArrayEquals(big.copyOfRange(10, 70), fs.readRange(path, 10, 70))
        val sealed = v.openSealed(v.read { it.get("/Trips/a.bin")!!.blob })
        sealed.use { s -> assertEquals(big.size.toLong(), s.size) }
        // Nothing changes: every write is refused, with why.
        val e = runCatching { fs.openWrite(LockerPaths.of(id, "/b.bin"), append = false) }.exceptionOrNull()
        assertTrue(e is VfsException.AccessDenied)
        assertEquals(LockerProvider.READ_ONLY, e!!.cause!!.message)
        assertTrue(runCatching { fs.delete(path, recursive = false) }.exceptionOrNull() is VfsException.AccessDenied)
        assertTrue(runCatching { fs.rename(path, "c.bin") }.exceptionOrNull() is VfsException.AccessDenied)
        assertEquals(0L, fs.freeSpace(path))
        // The backup file is untouched.
        v.lock()
        v.release()
        assertTrue(file.delete())
    }

    @Test
    fun `a file that is not a backup is said to be so`() {
        val f = File(root, "x.filetlocker").apply { writeBytes(ByteArray(100)) }
        assertEquals(LockerLook.Result.NOT_A_BACKUP, LockerLook.open(f, File(root, "w"), File(root, "s"), LockerPaths.newId(backup = true), "x".toCharArray()).first)
    }

    // ── the registry: names, rules, adding and looking ──

    @Test
    fun `the first Locker keeps the old rules until it has its own, and takes them in once`() {
        val old = LockerMeta.Rules(lockOnLeave = false, holdMs = 60_000)
        val fresh = LockerMeta.DEFAULT
        assertEquals(old, Lockers.rules(fresh, main = true, legacy = old))
        assertEquals(LockerMeta.Rules(), Lockers.rules(fresh, main = false, legacy = old))
        val own = fresh.withRules(LockerMeta.Rules(blockScreens = false))
        assertEquals(own.rules, Lockers.rules(own, main = true, legacy = old))

        val settled = Lockers.settled(fresh, main = true, legacy = old, listed = "Work")
        assertEquals(old, settled.rules)
        assertEquals("Work", settled.name)
        // Settled once: nothing more to write the next time it opens.
        assertEquals(settled, Lockers.settled(settled, main = true, legacy = old, listed = "Work"))
        // Another Locker takes no old rules; a rename made while locked is followed.
        val other = Lockers.settled(fresh.withName("Old"), main = false, legacy = old, listed = "New")
        assertFalse(other.hasRules)
        assertEquals("New", other.name)
    }

    private fun savedBackup(name: String?): File {
        val old = vault("main").apply { create("phone-pw".toCharArray()) }
        runBlocking { LockerProvider(old).openWrite(LockerPaths.of("main", "/a.bin"), append = false).use { it.write(Random(5).nextBytes(40_000)) } }
        val file = File(root, "saved.filetlocker")
        file.outputStream().use { assertEquals(LockerVault.Backup.DONE, old.exportBackup(it, "backup-pw".toCharArray(), name = name)) }
        old.lock()
        File(root, "main").deleteRecursively()
        return file
    }

    @Test
    fun `a password is checked against a backup on this phone without copying it in`() {
        val file = savedBackup("Work")
        val work = File(root, "check")
        assertEquals(LockerLook.Result.WRONG_PASSWORD, LockerLook.check(file, work, "nope".toCharArray()))
        assertEquals(LockerLook.Result.OPEN, LockerLook.check(file, work, "backup-pw".toCharArray()))
        assertFalse(work.exists())
        assertTrue(file.delete())
    }

    private class Kept : Lockers.Store {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) {
            this.text = text
        }
    }

    private fun lockers(store: Kept, scope: CoroutineScope) = Lockers(
        store, showCountBefore = false, scope = scope,
        make = { id -> LockerVault(File(File(root, "lockers"), id), File(File(root, "scratch"), id), rounds = 1000, id = id) },
        elapsed = { 0L },
    )

    @Test
    fun `a backup looked inside is a Locker until it is closed, and leaves nothing when it goes`() {
        val file = savedBackup(null)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val all = lockers(Kept(), scope)
            val shown = VPath("local", "/storage/emulated/0/Download/Trip.filetlocker")
            val workRoot = File(root, "look")
            fun opener(pw: String): (String) -> Pair<LockerLook.Result, LockerLook.Opened?> =
                { id -> LockerLook.open(file, File(workRoot, id), File(File(root, "ls"), id), id, pw.toCharArray()) }
            assertEquals(LockerLook.Result.WRONG_PASSWORD, all.openLook(shown, opener("nope")).first)
            assertTrue(all.looks.value.isEmpty())

            val (r, id) = all.openLook(shown, opener("backup-pw"))
            assertEquals(LockerLook.Result.OPEN, r)
            assertTrue(all.isLook(id))
            // A backup from before names takes its file's name.
            assertEquals("Trip", all.nameOf(id))
            assertTrue(all.of(id)!!.readOnly)
            assertFalse(all.roster.value.ids.contains(id))
            all.close(id!!)
            assertTrue(all.looks.value.isEmpty())
            assertNull(all.of(id))
            assertFalse(File(workRoot, id).exists())
            assertTrue(file.delete())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `locking the Locker closes a backup looked inside`() {
        val file = savedBackup(null)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val all = lockers(Kept(), scope)
            all.create(null, "locker-pw".toCharArray())
            assertTrue(all.first.open.value)
            val workRoot = File(root, "look2")
            val (r, id) = all.openLook(VPath("local", "/storage/emulated/0/Download/Trip.filetlocker")) { i ->
                LockerLook.open(file, File(workRoot, i), File(File(root, "ls2"), i), i, "backup-pw".toCharArray())
            }
            assertEquals(LockerLook.Result.OPEN, r)
            all.first.lock()
            // Closed off the lock, on the Lockers' own scope.
            val until = System.currentTimeMillis() + 5_000
            while (all.looks.value.isNotEmpty() && System.currentTimeMillis() < until) Thread.sleep(20)
            assertTrue(all.looks.value.isEmpty())
            assertNull(all.of(id))
            assertFalse(File(workRoot, id!!).exists())
            assertTrue(file.delete())
        } finally {
            scope.cancel()
        }
    }
}
