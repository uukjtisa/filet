package dev.niccc2007.filet.apk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppListCacheTest {

    private fun app(
        pkg: String = "org.example.notes",
        label: String = "Notes",
        splits: List<String> = emptyList(),
        updatedAt: Long = 1_700_000_000_000L,
        path: String = "/data/app/~~x==/org.example.notes-1/base.apk",
    ) = InstalledApp(pkg, label, "2.4.1", 241L, path, splits, system = false, sizeBytes = 12_345_678L, updatedAt = updatedAt)

    @Test
    fun `a saved list reads back as it was written`() {
        val apps = listOf(
            app(),
            app("com.example.game", "Game", splits = listOf("/data/app/g/split_config.arm64_v8a.apk", "/data/app/g/split_config.xxhdpi.apk")),
            InstalledApp("android", "Android System", "14", 34L, "/system/framework/framework-res.apk", emptyList(), true, 0L, 1230768000000L),
        )
        assertEquals(apps, AppListCache.decode(AppListCache.encode(apps)))
    }

    @Test
    fun `a tab or a line break in a name cannot break the file`() {
        val back = AppListCache.decode(AppListCache.encode(listOf(app(label = "Two\tparts\nand a line"))))
        assertEquals(1, back.size)
        assertEquals("Two parts and a line", back[0].label)
    }

    @Test
    fun `a damaged line is skipped and the rest still read`() {
        val text = AppListCache.encode(listOf(app("a.one"), app("a.two"))).replaceFirst("a.one\t", "a.one\tbroken\t")
        assertEquals(listOf("a.two"), AppListCache.decode(text).map { it.packageName })
    }

    @Test
    fun `a file from another version reads as nothing rather than as wrong rows`() {
        assertTrue(AppListCache.decode("filet-apps 2\nwhatever").isEmpty())
        assertTrue(AppListCache.decode("").isEmpty())
    }

    @Test
    fun `a saved name is reused only while the package is unchanged`() {
        val saved = app()
        assertTrue(AppListCache.reusable(saved, saved.updatedAt, saved.apkPath, saved.splitPaths))
        // Updated since: read it again.
        assertFalse(AppListCache.reusable(saved, saved.updatedAt + 1, saved.apkPath, saved.splitPaths))
        // Moved to another volume with the same time: its size was measured on the old files.
        assertFalse(AppListCache.reusable(saved, saved.updatedAt, "/mnt/expand/u/app/x/base.apk", saved.splitPaths))
        // A split added.
        assertFalse(AppListCache.reusable(saved, saved.updatedAt, saved.apkPath, listOf("/data/app/x/split.apk")))
        // Nothing saved, or a time the platform did not give.
        assertFalse(AppListCache.reusable(null, saved.updatedAt, saved.apkPath, saved.splitPaths))
        assertFalse(AppListCache.reusable(app(updatedAt = 0L), 0L, saved.apkPath, saved.splitPaths))
    }
}
