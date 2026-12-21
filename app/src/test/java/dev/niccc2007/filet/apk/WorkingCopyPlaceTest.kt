package dev.niccc2007.filet.apk

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkingCopyPlaceTest {
    private val roots = listOf("/storage/emulated/0/Filet/.cache/APK workspace", "/data/user/0/x/cache/APK workspace/")
    private val copy = "/storage/emulated/0/Filet/.cache/APK workspace/Argus-0.0.1-7926ec1a"

    @Test
    fun `a copy's own folder is its top, and anything inside it is in it`() {
        assertEquals(WorkingCopyPlace.At(copy, top = true), WorkingCopyPlace.of(copy, roots))
        assertEquals(WorkingCopyPlace.At(copy, top = true), WorkingCopyPlace.of("$copy/", roots))
        assertEquals(WorkingCopyPlace.At(copy, top = false), WorkingCopyPlace.of("$copy/smali_classes9/dev/niccc2007", roots))
        assertEquals(
            WorkingCopyPlace.At("/data/user/0/x/cache/APK workspace/a-1", top = false),
            WorkingCopyPlace.of("/data/user/0/x/cache/APK workspace/a-1/original", roots),
        )
    }

    @Test
    fun `the workspace itself, a copy still being written, and folders elsewhere are none`() {
        assertNull(WorkingCopyPlace.of("/storage/emulated/0/Filet/.cache/APK workspace", roots))
        assertNull(WorkingCopyPlace.of("$copy.part/smali", roots))
        assertNull(WorkingCopyPlace.of("/storage/emulated/0/Filet/.cache/APK workspace2/a", roots))
        assertNull(WorkingCopyPlace.of("/storage/emulated/0/Download", roots))
    }

    @Test
    fun `code folders are named in dex order`() {
        val many = WorkingCopy.sortedSmali(listOf("smali_classes10", "smali_classes2", "smali", "smali_classes14", "smali_classes9"))
        assertEquals(listOf("smali", "smali_classes2", "smali_classes9", "smali_classes10", "smali_classes14"), many)
    }

    @Test
    fun `only a smali folder at a workspace's top is drawn as a dex`() {
        fun at(p: String) = WorkingCopyPlace.isCodeFolder(VPath.of("local", p))
        assertTrue(at("$copy/smali"))
        assertTrue(at("$copy/smali_classes14"))
        assertTrue(at("/storage/emulated/0/Android/data/dev.niccc2007.filet/files/APK workspace/a-1/smali_classes2/"))
        assertFalse(at("$copy/res"))
        assertFalse(at("$copy/smali/com"))
        assertFalse(at("/storage/emulated/0/Download/smali"))
        assertFalse(WorkingCopyPlace.isCodeFolder(VPath.of("zip", "$copy/smali")))
    }
}
