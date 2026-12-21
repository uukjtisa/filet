package dev.niccc2007.filet.desktop

import org.junit.Assert.assertEquals
import org.junit.Test

class CdsArchiveTest {
    @Test
    fun `other builds' archives and half-made ones go, this build's and anything else stay`() {
        val names = listOf(
            "fdnt-0.3.1-aaaaaaaa.jsa", "fdnt-0.3.0-bbbbbbbb.jsa", "fdnt.jsa", "fdnt-0.3.1-aaaaaaaa.jsa.tmp",
            "desktop-0.3.1.jar", "Filet Desktop Network Tool.cfg", "skiko-windows-x64.dll",
        )
        assertEquals(
            listOf("fdnt-0.3.0-bbbbbbbb.jsa", "fdnt.jsa", "fdnt-0.3.1-aaaaaaaa.jsa.tmp"),
            CdsArchive.leftovers(names, "fdnt-0.3.1-aaaaaaaa.jsa"),
        )
    }

    @Test
    fun `the dump is the runtime's own java, from the class list, for the launcher's class path`() {
        assertEquals(
            listOf("C:\\a\\runtime\\bin\\java.exe", "-Xshare:dump", "-XX:SharedClassListFile=C:\\a\\app\\resources\\cds\\fdnt.classlist",
                "-XX:SharedArchiveFile=C:\\a\\app\\fdnt-x.jsa.tmp", "-cp", "C:\\a\\app\\one.jar;C:\\a\\app\\two.jar"),
            CdsArchive.dumpCommand("C:\\a\\runtime\\bin\\java.exe", "C:\\a\\app\\resources\\cds\\fdnt.classlist", "C:\\a\\app\\fdnt-x.jsa.tmp", "C:\\a\\app\\one.jar;C:\\a\\app\\two.jar"),
        )
    }

    @Test
    fun `an archive the JVM left read-only is still removed`() {
        val f = java.io.File.createTempFile("fdnt-0.3.0-old", ".jsa")
        f.setReadOnly()
        org.junit.Assert.assertTrue(CdsArchive.remove(f))
        org.junit.Assert.assertFalse(f.exists())
    }
}
