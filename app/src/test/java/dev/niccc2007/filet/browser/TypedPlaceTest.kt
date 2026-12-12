package dev.niccc2007.filet.browser

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TypedPlaceTest {
    private val internal = TypedPlace.Drive("Internal storage", VPath.of("local", "/storage/emulated/0"))
    private val sd = TypedPlace.Drive("SD card", VPath.of("local", "/storage/1234-ABCD"))
    private val drives = listOf(internal, sd)
    private val saved = listOf(TypedPlace.Saved("Honor X7D", "c1"), TypedPlace.Saved("NAS", "c2"))

    private fun go(s: String) = TypedPlace.resolve(s, null, drives, saved)

    @Test
    fun `a path is still a path, and an address is still an address`() {
        assertEquals(TypedPlace.Go.Path(VPath.of("local", "/storage/emulated/0/Download")), go("/storage/emulated/0/Download"))
        assertEquals(TypedPlace.Go.Path(VPath.of("local", "/storage/emulated/0/DCIM")), go("~/DCIM"))
        assertEquals(TypedPlace.Go.Path(VPath.parse("smb:///c2/share")), go("smb:///c2/share"))
    }

    @Test
    fun `a typed path is a phone path wherever the pane is, but root keeps root`() {
        val want = TypedPlace.Go.Path(VPath.of("local", "/storage/emulated/0/Download"))
        for (cwd in listOf("smb" to "/c2/share/x", "locker" to "/abc/notes", "zip" to "/storage/emulated/0/a.zip", "peer" to "/p1/files")) {
            assertEquals(cwd.first, want, TypedPlace.resolve("/storage/emulated/0/Download", VPath.of(cwd.first, cwd.second), drives, saved))
        }
        assertEquals(
            TypedPlace.Go.Path(VPath.of("root", "/data/local")),
            TypedPlace.resolve("/data/local", VPath.of("root", "/data"), drives, saved),
        )
    }

    @Test
    fun `a page by its name, any case`() {
        assertEquals(TypedPlace.Go.Page(TabTarget.BIN), go("bin"))
        assertEquals(TypedPlace.Go.Page(TabTarget.MUSIC), go("Music"))
    }

    @Test
    fun `a drive by its name, with a path inside it`() {
        assertEquals(TypedPlace.Go.Path(VPath.of("local", "/storage/emulated/0")), go("internal storage"))
        assertEquals(TypedPlace.Go.Path(VPath.of("local", "/storage/1234-ABCD/Movies")), go("SD card/Movies"))
        assertEquals(TypedPlace.Go.Path(VPath.of("local", "/storage/emulated/0")), go("intern"))
    }

    @Test
    fun `a saved network drive by its name, with the rest of the line`() {
        assertEquals(TypedPlace.Go.Remote("c1", ""), go("honor x7d"))
        assertEquals(TypedPlace.Go.Remote("c2", "Movies/2024"), go("NAS/Movies/2024"))
    }

    @Test
    fun `nothing, or one letter that starts several names, names nothing`() {
        assertNull(go("zzz"))
        assertNull(go("s"))
        assertNull(go("   "))
    }

    @Test
    fun `the bar shows a phone path plainly and anything else as its address`() {
        assertEquals("/storage/emulated/0", TypedPlace.shown(VPath.of("local", "/storage/emulated/0")))
        assertEquals("smb:///c2/share", TypedPlace.shown(VPath.parse("smb:///c2/share")))
    }
}
