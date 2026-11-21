package dev.niccc2007.filet.locker

import dev.niccc2007.filet.locker.LockerVault.Backup
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LockerBackupRunTest {

    @Test
    fun `done says nothing, every other outcome says something, both ways`() {
        for (export in listOf(true, false)) {
            assertNull(backupProblem(Backup.DONE, export))
            for (b in Backup.entries - Backup.DONE) assertNotNull("$b export=$export", backupProblem(b, export))
        }
    }

    @Test
    fun `setting a Locker aside is never called deleting`() {
        for (b in Backup.entries) for (export in listOf(true, false)) {
            val line = backupProblem(b, export) ?: continue
            assertFalse(line, line.contains("delet", ignoreCase = true))
        }
    }

    @Test
    fun `the four lines asked for are word for word`() {
        assertEquals("That is not the backup's password.", backupProblem(Backup.WRONG_PASSWORD, export = false))
        assertEquals("That file is not a Locker backup, or it was cut short.", backupProblem(Backup.NOT_A_BACKUP, export = false))
        assertEquals("A copy into the Locker is still running.", backupProblem(Backup.BUSY, export = false))
        assertTrue(backupProblem(Backup.EXISTS, export = false)!!.contains("Set it aside"))
    }

    @Test
    fun `a new backup is named for its day and carries the backup extension`() {
        assertEquals("Filet Locker backup 2026-11-20.filetlocker", backupFileName(LocalDate.of(2026, 11, 20)))
    }

    @Test
    fun `a key or a backup is never written into the Locker it opens`() {
        assertNotNull(writeOutRefusal(LockerPaths.ROOT.child(RECOVERY_FILE_NAME), blocked = null))
        assertNotNull(writeOutRefusal(LockerPaths.ROOT.child("Pictures").child("x.filetlocker"), blocked = null))
    }

    @Test
    fun `outside the Locker only the folder's own refusal stands`() {
        val out = VPath.of("local", "/storage/emulated/0/Documents/$RECOVERY_FILE_NAME")
        assertNull(writeOutRefusal(out, blocked = null))
        assertEquals("This location is read-only", writeOutRefusal(out, blocked = "This location is read-only"))
    }
}
