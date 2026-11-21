package dev.niccc2007.filet.browser

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Test

/** The side menu's Drives fold draws each drive once. See [DriveRows]. */
class DriveRowsTest {

    private data class Conn(val scheme: String, val id: String)

    @Test
    fun `a connection already listed as a volume is not drawn again`() {
        val volumes = listOf(
            VPath.of("local", "/storage/emulated/0"),
            VPath.of("webdav", "/tab1/Whole Tablet"),
            VPath.of("smb", "/pc1/C"),
            VPath.of("smb", "/pc1/D"),
        )
        val conns = listOf(Conn("webdav", "tab1"), Conn("smb", "pc1"), Conn("sftp", "box"))
        assertEquals(listOf(Conn("sftp", "box")), DriveRows.notListed(volumes, conns) { it.scheme to it.id })
    }

    @Test
    fun `the same id on another scheme is a different drive`() {
        val volumes = listOf(VPath.of("smb", "/x/share"))
        val conns = listOf(Conn("webdav", "x"))
        assertEquals(conns, DriveRows.notListed(volumes, conns) { it.scheme to it.id })
    }

    @Test
    fun `no volumes leaves every connection`() {
        val conns = listOf(Conn("smb", "a"), Conn("ftp", "b"))
        assertEquals(conns, DriveRows.notListed(emptyList(), conns) { it.scheme to it.id })
    }
}
