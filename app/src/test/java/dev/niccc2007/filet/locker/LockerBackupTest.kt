package dev.niccc2007.filet.locker

import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

/** The Locker's backup file: out of one phone's Locker and into another's, and what it refuses. */
class LockerBackupTest {

    private val root: File = Files.createTempDirectory("locker-backup").toFile()
    private fun vault(name: String) = LockerVault(File(root, name), File(root, "$name-scratch"), rounds = 1000)
    private fun p(s: String) = LockerPaths.of(LockerPaths.MAIN, s)

    @After fun clean() {
        root.deleteRecursively()
    }

    private fun write(v: LockerVault, path: String, bytes: ByteArray) = runBlocking {
        LockerProvider(v).openWrite(p(path), append = false).use { it.write(bytes) }
    }

    private fun read(v: LockerVault, path: String): ByteArray = runBlocking { LockerProvider(v).openRead(p(path)).use { it.readBytes() } }

    private val photo = Random(7).nextBytes(150_000)

    /** A Locker on the "old phone" holding one picture, backed up under "backup-pw". */
    private fun backup(): ByteArray {
        val old = vault("old")
        old.create("phone-pw".toCharArray())
        write(old, "/a.jpg", photo)
        val out = ByteArrayOutputStream()
        assertEquals(LockerVault.Backup.DONE, old.exportBackup(out, "backup-pw".toCharArray()))
        return out.toByteArray()
    }

    @Test fun `a backup opens on another phone with its own password, files and all`() {
        val bytes = backup()
        val fresh = vault("new")
        assertEquals(LockerVault.Backup.DONE, fresh.importBackup(ByteArrayInputStream(bytes), "backup-pw".toCharArray()))
        assertTrue(fresh.open.value)
        assertArrayEquals(photo, read(fresh, "/a.jpg"))
        fresh.lock()
        assertTrue("its password is now the backup's", fresh.unlock("backup-pw".toCharArray()))
        assertFalse(vault("new").also { it.lock() }.unlock("phone-pw".toCharArray()))
    }

    @Test fun `the wrong password brings nothing in`() {
        val bytes = backup()
        val fresh = vault("new")
        assertEquals(LockerVault.Backup.WRONG_PASSWORD, fresh.importBackup(ByteArrayInputStream(bytes), "nope".toCharArray()))
        assertFalse(fresh.open.value)
        assertFalse(File(root, "new").resolve("key").exists())
        assertFalse("nothing left half unpacked", File(root, "new.importing").exists())
    }

    @Test fun `a file that is not a backup, or is cut short, is refused`() {
        val fresh = vault("new")
        assertEquals(LockerVault.Backup.NOT_A_BACKUP, fresh.importBackup(ByteArrayInputStream(ByteArray(64)), "x".toCharArray()))
        val bytes = backup()
        val cut = bytes.copyOf(bytes.size / 2)
        assertEquals(LockerVault.Backup.NOT_A_BACKUP, fresh.importBackup(ByteArrayInputStream(cut), "backup-pw".toCharArray()))
    }

    @Test fun `a Locker already here is never replaced unasked, and when asked is set aside, not deleted`() {
        val bytes = backup()
        val here = vault("new").also { it.create("mine".toCharArray()) }
        write(here, "/mine.txt", "keep me".toByteArray())
        assertEquals(LockerVault.Backup.EXISTS, here.importBackup(ByteArrayInputStream(bytes), "backup-pw".toCharArray()))
        assertArrayEquals("keep me".toByteArray(), read(here, "/mine.txt"))

        assertEquals(LockerVault.Backup.DONE, here.importBackup(ByteArrayInputStream(bytes), "backup-pw".toCharArray(), replace = true))
        assertArrayEquals(photo, read(here, "/a.jpg"))
        val aside = root.listFiles()!!.single { it.name.startsWith("new-set-aside-") }
        // The Locker set aside still opens with its own password.
        val old = LockerVault(aside, File(root, "aside-scratch"), rounds = 1000)
        assertTrue(old.unlock("mine".toCharArray()))
        assertArrayEquals("keep me".toByteArray(), read(old, "/mine.txt"))
    }

    @Test fun `a locked Locker writes no backup`() {
        val v = vault("old").also { it.create("pw".toCharArray()); it.lock() }
        assertEquals(LockerVault.Backup.LOCKED, v.exportBackup(ByteArrayOutputStream(), "x".toCharArray()))
    }

    @Test fun `the manifest and names inside are checked`() {
        assertEquals(LockerBackup.Manifest(3, 900), LockerBackup.readManifest(LockerBackup.manifest(LockerBackup.Manifest(3, 900))))
        assertNull(LockerBackup.readManifest("FLB9\n1\n2\n".toByteArray()))
        assertEquals("abc", LockerBackup.safeName("files/abc"))
        assertNull(LockerBackup.safeName("files/../key"))
        assertNull(LockerBackup.safeName("files/a/b"))
        assertNull(LockerBackup.safeName("files/x.part"))
        assertNull(LockerBackup.safeName("other/abc"))
    }
}
