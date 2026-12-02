package dev.niccc2007.filet.vfs

import dev.niccc2007.filet.vfs.provider.ArchiveCheck
import dev.niccc2007.filet.vfs.provider.ArchiveKeys
import dev.niccc2007.filet.vfs.provider.ArchiveOptions
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import dev.niccc2007.filet.vfs.provider.ArchiveSource
import dev.niccc2007.filet.vfs.provider.ArchiveWriter
import dev.niccc2007.filet.vfs.provider.Archives
import dev.niccc2007.filet.vfs.provider.EncryptionMethod
import dev.niccc2007.filet.vfs.provider.SplitEditAsk
import dev.niccc2007.filet.vfs.provider.SplitEditChoice
import dev.niccc2007.filet.vfs.provider.SplitEditHost
import dev.niccc2007.filet.vfs.provider.ZipLocks
import kotlinx.coroutines.test.runTest
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.enums.AesKeyStrength
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import net.lingala.zip4j.model.enums.EncryptionMethod as Zip4jEncryption

/**
 * Password-protected archives, read and changed through the archive provider.
 *
 * Every mode Compress offers (AES-256, AES-128, ZipCrypto) as one zip and as a volume set: the
 * names list without the password and only files carry the encrypted mark; a file opens with the
 * password, refuses without one, and asks again after a wrong one; and a change keeps every file
 * encrypted, the new ones included, readable by a reader that is not Filet's (zip4j here; 7-Zip in
 * check-archives).
 */
class ArchivePasswordTest {

    private lateinit var tmp: File
    private val zip = Archives.ALL.first { it.id == "zip" }
    private val big = ByteArray(200 * 1024).also { java.util.Random(7).nextBytes(it) }
    private val modes = listOf(EncryptionMethod.AES_256, EncryptionMethod.AES_128, EncryptionMethod.ZIP_CRYPTO)

    @Before fun setUp() {
        tmp = File(System.getProperty("java.io.tmpdir"), "filet-pw-" + System.nanoTime())
        check(tmp.mkdirs())
    }

    @After fun tearDown() { tmp.deleteRecursively() }

    /** Answers the password questions from [answers] in turn, and holds the last one given, as the app does. */
    private class Keys(vararg answers: String?) : ArchiveKeys {
        private val queue = answers.toMutableList()
        private var held: CharArray? = null
        val asked = ArrayList<Pair<String, Boolean>>()
        val noticed = HashSet<String>()
        var rejected = 0

        override fun noticed(archive: String) {
            noticed += archive
        }

        override suspend fun passwordFor(archive: String, reason: String, wrong: Boolean): CharArray? {
            if (!wrong) held?.let { return it.copyOf() }
            asked += reason to wrong
            val a = if (queue.isEmpty()) null else queue.removeAt(0)
            held = a?.toCharArray()
            return a?.toCharArray()
        }

        override fun reject(archive: String) {
            rejected++
            held = null
        }
    }

    private class Answer(val choice: SplitEditChoice) : SplitEditHost {
        override suspend fun ask(ask: SplitEditAsk): SplitEditChoice = choice
        override fun merged(parts: List<String>, into: String) {}
    }

    private fun sources(): List<ArchiveSource> = buildList {
        val t = 1_700_000_000_000L
        add(ArchiveSource("Sounds", isDir = true, size = -1L, mtime = t))
        add(ArchiveSource("Sounds/.backup", isDir = true, size = -1L, mtime = t))
        for ((name, body) in listOf("Sounds/a.txt" to "alpha", "Sounds/b.txt" to "bravo", "Sounds/.backup/c.txt" to "charlie")) {
            val bytes = body.toByteArray()
            add(ArchiveSource(name, isDir = false, size = bytes.size.toLong(), mtime = t) { ByteArrayInputStream(bytes) })
        }
        add(ArchiveSource("Sounds/big.bin", isDir = false, size = big.size.toLong(), mtime = t) { ByteArrayInputStream(big) })
    }

    /** A zip of [sources] sealed with "test" in [method]; a volume set of 64 KiB parts when [split]. */
    private suspend fun sealed(name: String, method: EncryptionMethod, split: Boolean = false): File {
        val file = File(tmp, name)
        val options = ArchiveOptions(password = "test".toCharArray(), encryption = method, splitBytes = if (split) 64L * 1024 else null)
        // A volume set is written to its files; one zip to a stream.
        if (split) ArchiveWriter.writeToFile(zip, file, sources(), options)
        else file.outputStream().use { ArchiveWriter.writeToStream(zip, it, sources(), options) }
        if (split) assertTrue("$name was not split", File(tmp, name.removeSuffix(".zip") + ".z01").isFile)
        return file
    }

    private fun mount(f: File) = ArchiveProvider.mount(f.absolutePath.replace(File.separatorChar, '/'))

    private fun text(v: Vfs, p: VPath): String = kotlinx.coroutines.runBlocking { v.openRead(p).use { it.readBytes().decodeToString() } }

    /** Each file in [file] read by zip4j with [password]: name to text, for the small ones. */
    private fun readAll(file: File, password: String): Map<String, ByteArray> = ZipFile(file, password.toCharArray()).use { z ->
        z.fileHeaders.filter { !it.isDirectory }.associate { h -> h.fileName to z.getInputStream(h).use { it.readBytes() } }
    }

    // ── listing ──

    @Test fun every_mode_lists_without_its_password_and_marks_files_only() = runTest {
        for (mode in modes) for (split in listOf(false, true)) {
            val keys = Keys()
            val v = Vfs(listOf(ArchiveProvider(keys = keys)))
            val root = mount(sealed("list-${mode.name}-$split.zip", mode, split))
            val top = v.list(root)
            assertEquals("$mode $split", listOf("Sounds"), top.map { it.name })
            assertFalse(top.single().encrypted)
            val inside = v.list(root.child("Sounds")).associateBy { it.name }
            assertFalse("$mode $split: a folder is never marked", inside.getValue(".backup").encrypted)
            for (f in listOf("a.txt", "b.txt", "big.bin")) assertTrue("$mode $split: $f", inside.getValue(f).encrypted)
            assertTrue("$mode $split: listing asked for the password", keys.asked.isEmpty())
        }
    }

    @Test fun listing_an_encrypted_archive_notices_it_before_any_password() = runTest {
        val keys = Keys()
        val v = Vfs(listOf(ArchiveProvider(keys = keys)))
        val file = sealed("seen.zip", EncryptionMethod.AES_256)
        v.list(mount(file).child("Sounds"))
        // Told at the listing, so a copy made by the first open is placed privately.
        assertEquals(setOf(file.absolutePath.replace(File.separatorChar, '/')), keys.noticed)
        assertTrue(keys.asked.isEmpty())
        val plain = File(tmp, "plain.zip")
        plain.outputStream().use { ArchiveWriter.writeToStream(zip, it, sources(), ArchiveOptions()) }
        v.list(mount(plain).child("Sounds"))
        assertEquals("a plain zip was noticed", 1, keys.noticed.size)
    }

    @Test fun the_table_names_exactly_the_encrypted_files() = runTest {
        val file = sealed("names.zip", EncryptionMethod.AES_256)
        assertEquals(setOf("Sounds/a.txt", "Sounds/b.txt", "Sounds/.backup/c.txt", "Sounds/big.bin"), ZipLocks.encryptedNames(file))
    }

    // ── reading ──

    @Test fun every_mode_opens_with_its_password_and_asks_once() = runTest {
        for (mode in modes) for (split in listOf(false, true)) {
            val keys = Keys("test")
            val v = Vfs(listOf(ArchiveProvider(keys = keys)))
            val root = mount(sealed("read-${mode.name}-$split.zip", mode, split)).child("Sounds")
            assertEquals("$mode $split", "alpha", text(v, root.child("a.txt")))
            assertEquals("charlie", text(v, root.child(".backup").child("c.txt")))
            assertArrayEquals(big, v.openRead(root.child("big.bin")).use { it.readBytes() })
            assertEquals("$mode $split: asked more than once", 1, keys.asked.size)
            assertEquals("to open a.txt", keys.asked.single().first)
        }
    }

    @Test fun no_password_opens_nothing() = runTest {
        for (mode in modes) {
            val v = Vfs(listOf(ArchiveProvider(keys = Keys(null))))
            val p = mount(sealed("none-${mode.name}.zip", mode)).child("Sounds").child("a.txt")
            try {
                v.openRead(p).use { it.readBytes() }
                fail("$mode opened with no password")
            } catch (e: VfsException) {
                assertTrue(e.message, e.message.orEmpty().contains("needs its password"))
            }
        }
    }

    @Test fun a_wrong_password_is_forgotten_and_asked_for_again() = runTest {
        for (mode in modes) for (split in listOf(false, true)) {
            val keys = Keys("testing", "test")
            val v = Vfs(listOf(ArchiveProvider(keys = keys)))
            val p = mount(sealed("wrong-${mode.name}-$split.zip", mode, split)).child("Sounds").child("b.txt")
            assertEquals("$mode $split", "bravo", text(v, p))
            assertEquals("$mode $split", listOf(false, true), keys.asked.map { it.second })
            assertEquals(1, keys.rejected)
        }
    }

    // ── changing ──

    @Test fun a_rename_and_an_added_file_keep_every_file_encrypted() = runTest {
        for (mode in modes) {
            val file = sealed("edit-${mode.name}.zip", mode)
            val keys = Keys("test")
            val v = Vfs(listOf(ArchiveProvider(keys = keys)))
            val sounds = mount(file).child("Sounds")
            v.rename(sounds.child("a.txt"), "renamed.txt")
            v.openWrite(sounds.child("new.txt")).use { it.write("fresh".toByteArray()) }

            ZipFile(file).use { z ->
                val files = z.fileHeaders.filter { !it.isDirectory }
                assertEquals(
                    setOf("Sounds/renamed.txt", "Sounds/b.txt", "Sounds/.backup/c.txt", "Sounds/big.bin", "Sounds/new.txt"),
                    files.map { it.fileName }.toSet(),
                )
                for (h in files) {
                    assertTrue("$mode: ${h.fileName} came out in the clear", h.isEncrypted)
                    when (mode) {
                        EncryptionMethod.ZIP_CRYPTO -> assertEquals(Zip4jEncryption.ZIP_STANDARD, h.encryptionMethod)
                        else -> {
                            assertEquals(Zip4jEncryption.AES, h.encryptionMethod)
                            val strength = if (mode == EncryptionMethod.AES_128) AesKeyStrength.KEY_STRENGTH_128 else AesKeyStrength.KEY_STRENGTH_256
                            assertEquals("$mode: ${h.fileName}", strength, h.aesExtraDataRecord.aesKeyStrength)
                        }
                    }
                }
            }
            val back = readAll(file, "test")
            assertEquals("$mode", "alpha", back.getValue("Sounds/renamed.txt").decodeToString())
            assertEquals("$mode", "fresh", back.getValue("Sounds/new.txt").decodeToString())
            assertArrayEquals(big, back.getValue("Sounds/big.bin"))
            // The provider reads its own work back, through the same held password.
            assertEquals("fresh", text(v, sounds.child("new.txt")))
            assertEquals(1, keys.asked.size)
            assertEquals("to change what is inside", keys.asked.single().first)
        }
    }

    @Test fun a_change_with_a_wrong_password_writes_nothing() = runTest {
        val file = sealed("refuse.zip", EncryptionMethod.AES_256)
        val before = file.readBytes()
        val v = Vfs(listOf(ArchiveProvider(keys = Keys("nope", null))))
        try {
            v.rename(mount(file).child("Sounds").child("a.txt"), "x.txt")
            fail("renamed with a wrong password")
        } catch (e: VfsException) {
            assertTrue(e.message, e.message.orEmpty().contains("needs its password"))
        }
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun an_encrypted_volume_set_is_rebuilt_encrypted() = runTest {
        for (mode in modes) {
            val last = sealed("set-${mode.name}.zip", mode, split = true)
            val v = Vfs(listOf(ArchiveProvider(splitEdits = Answer(SplitEditChoice.REBUILD), keys = Keys("test"))))
            v.delete(mount(File(tmp, "set-${mode.name}.z01")).child("Sounds").child("b.txt"), recursive = false)
            assertTrue("$mode: the set is no longer split", File(tmp, "set-${mode.name}.z01").isFile)
            ZipFile(last).use { z ->
                val files = z.fileHeaders.filter { !it.isDirectory }
                assertFalse(files.any { it.fileName == "Sounds/b.txt" })
                assertTrue("$mode: a rebuilt part is in the clear", files.all { it.isEncrypted })
            }
            val back = readAll(last, "test")
            assertEquals("alpha", back.getValue("Sounds/a.txt").decodeToString())
            assertArrayEquals(big, back.getValue("Sounds/big.bin"))
        }
    }

    @Test fun merge_first_keeps_the_encryption() = runTest {
        sealed("merge.zip", EncryptionMethod.AES_256, split = true)
        val v = Vfs(listOf(ArchiveProvider(splitEdits = Answer(SplitEditChoice.MERGE_FIRST), keys = Keys("test"))))
        v.rename(mount(File(tmp, "merge.z01")).child("Sounds").child("a.txt"), "one.txt")
        val merged = tmp.listFiles()!!.single { it.name != "merge.zip" && it.name.startsWith("merge") && it.name.endsWith(".zip") }
        ZipFile(merged).use { z -> assertTrue(z.fileHeaders.filter { !it.isDirectory }.all { it.isEncrypted }) }
        assertEquals("alpha", readAll(merged, "test").getValue("Sounds/one.txt").decodeToString())
    }

    // ── read back ──

    @Test fun a_read_back_with_the_password_reads_every_file_in_every_mode() = runTest {
        for (mode in modes) for (split in listOf(false, true)) {
            val file = sealed("back-${mode.name}-$split.zip", mode, split)
            val without = ArchiveCheck.run(file, record = false)
            assertEquals("$mode split=$split without", 4, without.locked)
            val with = ArchiveCheck.run(file, record = false, password = "test".toCharArray())
            assertEquals("$mode split=$split locked", 0, with.locked)
            assertTrue("$mode split=$split whole", with.whole)
            assertEquals("$mode split=$split read", 4, with.intact)
        }
    }

    @Test fun a_wrong_password_reads_back_as_locked_not_damaged() = runTest {
        for (mode in modes) {
            val file = sealed("wrong-${mode.name}.zip", mode)
            val r = ArchiveCheck.run(file, record = false, password = "testing".toCharArray())
            assertTrue("$mode damaged ${r.damaged}", r.damaged.isEmpty())
            assertEquals("$mode", 4, r.locked)
        }
    }

    // ── 7z, made by 7-Zip ──

    private fun fixture(name: String): File {
        val f = File(tmp, name)
        javaClass.getResourceAsStream("/sealed/$name")!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        return f
    }

    @Test fun an_encrypted_7z_reads_back_with_its_password() = runTest {
        val file = fixture("aes.7z")
        val r = ArchiveCheck.run(file, record = false, password = "test".toCharArray())
        assertTrue(r.files > 0)
        assertEquals(0, r.locked)
        assertTrue(r.whole)
        assertEquals(r.files, r.intact)
        assertEquals(r.files, ArchiveCheck.run(file, record = false).locked)
    }

    @Test fun an_encrypted_7z_lists_freely_and_opens_with_its_password() = runTest {
        val keys = Keys("testing", "test")
        val v = Vfs(listOf(ArchiveProvider(keys = keys)))
        val sounds = mount(fixture("aes.7z")).child("Sounds")
        val inside = v.list(sounds).associateBy { it.name }
        assertTrue(inside.getValue("a.txt").encrypted)
        assertFalse(inside.getValue(".backup").encrypted)
        assertTrue("listing asked", keys.asked.isEmpty())
        assertEquals("bravo", text(v, sounds.child("b.txt")))
        assertEquals(listOf(false, true), keys.asked.map { it.second })
    }

    @Test fun a_7z_with_hidden_names_asks_on_the_way_in_and_again_once_forgotten() = runTest {
        val file = fixture("hidden.7z")
        val keys = Keys("test", "test")
        val provider = ArchiveProvider(keys = keys)
        val v = Vfs(listOf(provider))
        val root = mount(file)
        assertEquals(listOf("Sounds"), v.list(root).map { it.name })
        assertEquals("to see what is inside", keys.asked.single().first)
        assertEquals("alpha", text(v, root.child("Sounds").child("a.txt")))
        // Forgotten, as on leaving the archive: the names are not shown again without it.
        provider.forget(file.absolutePath.replace(File.separatorChar, '/'))
        keys.reject("")
        v.list(root)
        assertEquals(2, keys.asked.size)
    }

    @Test fun a_7z_stays_read_only_with_its_password() = runTest {
        val v = Vfs(listOf(ArchiveProvider(keys = Keys("test"))))
        try {
            v.rename(mount(fixture("aes.7z")).child("Sounds").child("a.txt"), "x.txt")
            fail("an encrypted 7z was rewritten")
        } catch (e: VfsException) {
            assertTrue(e.message, e.message.orEmpty().contains("7z is encrypted"))
        }
    }
}
