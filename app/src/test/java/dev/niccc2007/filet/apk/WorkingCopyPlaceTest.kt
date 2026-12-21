package dev.niccc2007.filet.apk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        assertEquals("smali, smali_classes2 … 14", WorkingCopyGuide.code(many))
        assertEquals("smali, smali_classes2", WorkingCopyGuide.code(listOf("smali", "smali_classes2")))
        assertEquals("smali", WorkingCopyGuide.code(listOf("smali")))
        assertEquals("smali", WorkingCopyGuide.code(emptyList()))
    }
}
