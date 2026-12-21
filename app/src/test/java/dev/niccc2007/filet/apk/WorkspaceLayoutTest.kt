package dev.niccc2007.filet.apk

import dev.niccc2007.filet.apk.WorkspaceLayout.Rec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceLayoutTest {

    @Test
    fun `an APK file named like a workspace part goes under unknown`() {
        assertEquals("unknown/res/raw.bin", WorkspaceLayout.placeRoot("res/raw.bin"))
        assertEquals("unknown/smali_classes2/x", WorkspaceLayout.placeRoot("smali_classes2/x"))
        assertEquals("unknown/AndroidManifest.xml", WorkspaceLayout.placeRoot("AndroidManifest.xml"))
        assertEquals("unknown/.filet", WorkspaceLayout.placeRoot(".filet"))
        assertEquals("lib/arm64-v8a/libx.so", WorkspaceLayout.placeRoot("lib/arm64-v8a/libx.so"))
        assertEquals("smalltalk/x", WorkspaceLayout.placeRoot("smalltalk/x"))
        assertEquals("res/raw.bin", WorkspaceLayout.apkNameOf("unknown/res/raw.bin"))
        assertEquals("assets/a", WorkspaceLayout.apkNameOf("assets/a"))
    }

    @Test
    fun `resources and code are told by their place`() {
        assertTrue(WorkspaceLayout.isResource("AndroidManifest.xml"))
        assertTrue(WorkspaceLayout.isResource("res/values/strings.xml"))
        assertTrue(WorkspaceLayout.isResource("resources/package_2/res/values/strings.xml"))
        assertFalse(WorkspaceLayout.isResource("unknown/res/raw.bin"))
        assertTrue(WorkspaceLayout.isCode("smali/com/a.smali"))
        assertTrue(WorkspaceLayout.isCode("smali_classes3/a.smali"))
        assertFalse(WorkspaceLayout.isCode("smali"))
        assertFalse(WorkspaceLayout.isCode("assets/smali/a"))
    }

    @Test
    fun `a change is a new size, or a new time with a new checksum`() {
        val was = mapOf(
            "same" to Rec(10, 100, 1),
            "touched" to Rec(10, 100, 2),
            "saved" to Rec(10, 100, 3),
            "grown" to Rec(10, 100, 4),
            "gone" to Rec(10, 100, 5),
        )
        val now = mapOf(
            "same" to (10L to 100L),
            "touched" to (10L to 200L),
            "saved" to (10L to 300L),
            "grown" to (11L to 100L),
            "new" to (1L to 1L),
        )
        val read = ArrayList<String>()
        val ch = WorkspaceLayout.diff(was, now) { read += it; if (it == "touched") 99L else 3L }
        assertEquals(listOf("grown", "touched"), ch.changed)
        assertEquals(listOf("new"), ch.added)
        assertEquals(listOf("gone"), ch.deleted)
        assertEquals(4, ch.count)
        assertEquals("only a file of the same size and another time is read", setOf("touched", "saved"), read.toSet())
    }

    @Test
    fun `an index line keeps a path with spaces`() {
        val line = WorkspaceLayout.line("res/a b.xml", Rec(5, 6, 7))
        assertEquals("res/a b.xml" to Rec(5, 6, 7), WorkspaceLayout.parse(line))
        assertNull(WorkspaceLayout.parse("5 6 x path"))
        assertNull(WorkspaceLayout.parse("5 6 7"))
    }

    @Test
    fun `each entry at a workspace's top says what it holds, and raw resources are not called text`() {
        assertEquals("classes.dex", WorkspaceLayout.meaning("smali", true))
        assertEquals("classes14.dex", WorkspaceLayout.meaning("smali_classes14", true))
        assertEquals("readable text", WorkspaceLayout.meaning("AndroidManifest.xml", false))
        assertEquals("layouts, strings, pictures · as text", WorkspaceLayout.meaning("res", true))
        assertEquals("native libraries", WorkspaceLayout.meaning("lib", true))
        assertEquals("Filet's records", WorkspaceLayout.meaning(".filet", true))
        assertEquals("as in the APK", WorkspaceLayout.meaning("assets", true))
        assertEquals("a file named smali is not code", "as in the APK", WorkspaceLayout.meaning("smali", false))
        assertEquals("as in the APK", WorkspaceLayout.meaning("AndroidManifest.xml", false, decoded = false))
        assertEquals("as in the APK", WorkspaceLayout.meaning("res", true, decoded = false))
    }
}
