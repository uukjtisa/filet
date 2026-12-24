package dev.niccc2007.filet.desktop.core

import dev.niccc2007.filet.desktop.mount.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Programs that aren't updated with this one read these: a change here is a new contract, not an edit. */
class AnnouncedTest {
    @Test fun `an installed copy says where it is, a build says nothing`() {
        val exe = "C:\\Users\\me\\AppData\\Local\\Filet Desktop Network Tool\\Filet Desktop Network Tool.exe"
        assertEquals(mapOf("Path" to exe, "Version" to "0.4.0", "Contract" to 1), Announced.values(exe, "0.4.0"))
        assertTrue(Announced.values(null, "0.4.0").isEmpty())
        assertEquals("Software\\Filet\\FDNT" to "Local\\Filet-FDNT", Announced.KEY to Announced.MUTEX)
    }

    @Test fun `while it runs the mutex is there to be opened`() {
        assumeTrue(Platform.current == Platform.WINDOWS)
        Announced.start()
        val seen = com.sun.jna.platform.win32.Kernel32.INSTANCE.OpenMutex(com.sun.jna.platform.win32.WinNT.SYNCHRONIZE, false, Announced.MUTEX)
        assertTrue(seen != null)
        com.sun.jna.platform.win32.Kernel32.INSTANCE.CloseHandle(seen)
    }

    @Test fun `the installer removes the same key`() {
        val build = File("build.gradle.kts").readText()
        assertTrue(build.contains("Key=\"Software\\Filet\\FDNT\" ForceDeleteOnUninstall=\"yes\""))
    }
}
