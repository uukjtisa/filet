package dev.niccc2007.filet.vfs.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemFoldersTest {

    @Test
    fun `the top holds the system folders`() {
        val top = SystemFolders.childrenOf("/")
        for (name in listOf("system", "vendor", "product", "proc", "sys", "dev", "data", "storage", "apex", "mnt")) {
            assertTrue(name, name in top)
        }
    }

    @Test
    fun `the top never holds sdcard, the alias of Internal storage`() {
        assertFalse("sdcard" in SystemFolders.childrenOf("/"))
    }

    @Test
    fun `a deep entry brings its parents`() {
        assertTrue("local" in SystemFolders.childrenOf("/data"))
        assertEquals(listOf("tmp"), SystemFolders.childrenOf("/data/local"))
        assertTrue("0" in SystemFolders.childrenOf("/data/user"))
    }

    @Test
    fun `each name once, and a trailing slash is the same folder`() {
        val top = SystemFolders.childrenOf("/")
        assertEquals(top.distinct(), top)
        assertEquals(SystemFolders.childrenOf("/system"), SystemFolders.childrenOf("/system/"))
        assertEquals(top, SystemFolders.childrenOf(""))
    }

    @Test
    fun `a folder the layout does not know has nothing`() {
        assertTrue(SystemFolders.childrenOf("/storage/emulated/0/Download").isEmpty())
        assertTrue(SystemFolders.childrenOf("/nowhere").isEmpty())
    }
}
