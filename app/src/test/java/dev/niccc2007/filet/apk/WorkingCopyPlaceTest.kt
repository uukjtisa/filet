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
    fun `a bundle's folders say what they are, and each is a workspace's top itself`() {
        fun line(rest: String) = BundleLayout.meaning(rest.split('/'), isDir = true)
        assertEquals("Main app", line("base"))
        assertEquals("Module: offline maps", line("split_offline_maps"))
        assertEquals("Processor, screen and language pieces", line("pieces"))
        assertEquals("native libraries for arm64-v8a", line("pieces/arm64_v8a"))
        assertEquals("native libraries for arm64-v8a", line("pieces/maps_arm64_v8a"))
        assertEquals("pictures for xxhdpi screens", line("pieces/xxhdpi"))
        assertEquals("English text", line("pieces/en"))
        assertEquals(null, line("res"))
        val area = "/x/" + dev.niccc2007.filet.data.FiletStore.Area.APKWORK.folder + "/app-1/"
        fun code(p: String) = WorkingCopyPlace.isCodeFolder(VPath.of("local", area + p))
        fun manifest(p: String) = WorkingCopyPlace.isManifest(VPath.of("local", area + p))
        for (p in listOf("smali", "base/smali", "split_x/smali_classes2", "pieces/en/smali")) assertTrue(p, code(p))
        for (p in listOf("assets/smali", "base/assets/smali", "pieces/smali")) assertFalse(p, code(p))
        for (p in listOf("AndroidManifest.xml", "base/AndroidManifest.xml", "pieces/en/AndroidManifest.xml")) assertTrue(p, manifest(p))
        assertFalse(manifest("unknown/AndroidManifest.xml"))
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
