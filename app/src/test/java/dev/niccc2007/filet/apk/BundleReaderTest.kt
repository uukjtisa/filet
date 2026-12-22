package dev.niccc2007.filet.apk

import com.reandroid.app.AndroidManifest
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Each kind of bundle, made here as its store makes it, and read back. */
class BundleReaderTest {

    @get:Rule val tmp = TemporaryFolder()

    private val pkg = "com.example.app"
    private val phone = BundlePhone(31, listOf("arm64-v8a", "armeabi-v7a"), "xxhdpi", listOf("en"))

    private fun zip(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    private fun apk(split: String? = null, feature: Boolean = false, of: String? = null, code: Int = 7): ByteArray {
        val m = AndroidManifestBlock()
        m.packageName = pkg
        m.versionCode = code
        if (split != null) m.setSplit(split, true)
        if (feature) m.manifestElement.getOrCreateAndroidAttribute("isFeatureSplit", AndroidManifest.ID_isFeatureSplit).valueAsBoolean = true
        if (of != null) m.manifestElement.getOrCreateAttribute("configForSplit", 0).setValueAsString(of)
        m.refreshFull()
        return zip(mapOf("AndroidManifest.xml" to m.bytes, "classes.dex" to ByteArray(64)))
    }

    private fun read(name: String, entries: Map<String, ByteArray>, on: BundlePhone = phone): AppBundle {
        val f = File(tmp.root, name).apply { writeBytes(zip(entries)) }
        return BundleReader.Zipped(f).use { runBlocking { BundleReader.read(it, name, on) } }
    }

    private val AppBundle.takes get() = used.map { it.fileName }

    // ── one per type ──

    @Test fun an_xapk_with_game_data_in_its_usual_folder() {
        val b = read("Game 2.11.xapk", mapOf(
            "manifest.json" to "{}".toByteArray(), "icon.png" to ByteArray(9),
            "$pkg.apk" to apk(), "config.arm64_v8a.apk" to apk("config.arm64_v8a"), "config.en.apk" to apk("config.en"),
            "Android/obb/$pkg/main.7.$pkg.obb" to ByteArray(500),
        ))
        assertEquals("xapk", b.type)
        assertEquals(pkg to 7L, b.packageName to b.versionCode)
        assertEquals(listOf("$pkg.apk", "config.arm64_v8a.apk", "config.en.apk"), b.takes)
        assertEquals(listOf(AppBundle.GameData("Android/obb/$pkg/main.7.$pkg.obb", 500, "Android/obb/$pkg/main.7.$pkg.obb")), b.gameData)
        assertEquals("icon.png", b.icon)
    }

    @Test fun an_apkm_with_a_module_that_has_its_own_pieces() {
        val b = read("Chat 8.1.apkm", mapOf(
            "info.json" to "{}".toByteArray(), "icon.png" to ByteArray(9), "APKM_installer.url" to ByteArray(3), "META-INF/MANIFEST.MF" to ByteArray(3),
            "base.apk" to apk(), "split_config.arm64_v8a.apk" to apk("config.arm64_v8a"), "split_config.x86.apk" to apk("config.x86"),
            "split_loader.apk" to apk("loader", feature = true),
            "split_loader.config.arm64_v8a.apk" to apk("loader.config.arm64_v8a", of = "loader"),
            "split_loader.config.x86.apk" to apk("loader.config.x86", of = "loader"),
        ))
        assertEquals(listOf("base.apk", "split_loader.apk", "split_config.arm64_v8a.apk", "split_loader.config.arm64_v8a.apk"), b.takes)
        assertEquals(listOf("loader"), b.modules.map { it.split })
        assertEquals("icon.png", b.icon)
        assertTrue(b.gameData.isEmpty())
    }

    @Test fun an_apks_from_an_app_that_saves_installed_apps() {
        val b = read("Maps Go 11.4.apks", mapOf(
            "meta.sai_v2.json" to "{}".toByteArray(), "icon.png" to ByteArray(9),
            "split_config.xxhdpi.apk" to apk("config.xxhdpi"), "base.apk" to apk(), "split_config.en.apk" to apk("config.en"),
        ))
        assertEquals("the main APK first", listOf("base.apk", "split_config.xxhdpi.apk", "split_config.en.apk"), b.takes)
        assertEquals("icon.png", b.icon)
        assertFalse(b.oneBuild)
    }

    @Test fun an_apks_from_bundletool_uses_one_build_and_never_mixes_two() {
        fun num(n: Int, v: Int) = byteArrayOf((n shl 3).toByte(), v.toByte())
        fun len(n: Int, b: ByteArray): ByteArray {
            val size = if (b.size < 128) byteArrayOf(b.size.toByte()) else byteArrayOf((b.size and 0x7f or 0x80).toByte(), (b.size shr 7).toByte())
            return byteArrayOf((n shl 3 or 2).toByte()) + size + b
        }
        fun variant(number: Int, sdk: Int, kind: Int, vararg paths: String) = len(1,
            len(1, len(1, len(1, len(1, num(1, sdk))))) +
                len(2, paths.fold(ByteArray(0)) { a, p -> a + len(2, len(2, p.toByteArray()) + len(kind, num(2, 1))) }) + num(3, number))
        val toc = variant(0, 21, 4, "standalones/standalone-arm64_v8a.apk") + len(4, pkg.toByteArray()) +
            variant(1, 21, 3, "splits/base-master.apk", "splits/base-arm64_v8a.apk") +
            variant(2, 30, 3, "splits/base-master_2.apk", "splits/base-arm64_v8a_2.apk") +
            variant(3, 34, 3, "splits/base-master_3.apk")
        val entries = mapOf(
            "toc.pb" to toc, "standalones/standalone-arm64_v8a.apk" to apk(),
            "splits/base-master.apk" to apk(), "splits/base-arm64_v8a.apk" to apk("config.arm64_v8a"),
            "splits/base-master_2.apk" to apk(), "splits/base-arm64_v8a_2.apk" to apk("config.arm64_v8a"),
            "splits/base-master_3.apk" to apk(),
        )
        assertEquals(listOf("base-master_2.apk", "base-arm64_v8a_2.apk"), read("app.apks", entries).takes)
        assertEquals(listOf("base-master.apk", "base-arm64_v8a.apk"), read("old.apks", entries, phone.copy(sdk = 29)).takes)
        assertTrue(read("app.apks", entries).oneBuild)
        assertNull("no picture of its own", read("app.apks", entries).icon)
        assertEquals("no index: the pieces, not the whole APK", listOf("base-master.apk", "base-arm64_v8a.apk"), read("bare.apks", entries - "toc.pb").takes)
        assertEquals("a damaged index is no worse than none", listOf("base-master.apk", "base-arm64_v8a.apk"), read("bad.apks", entries + ("toc.pb" to byteArrayOf(10, 127, 1))).takes)
    }

    // ── what can't be read ──

    @Test fun a_piece_that_cannot_be_read_does_not_stop_the_rest() {
        val b = read("a.apks", mapOf("base.apk" to apk(), "split_config.en.apk" to ByteArray(40)))
        assertEquals(listOf("base.apk", "split_config.en.apk"), b.takes)
    }

    @Test fun no_app_inside_says_so_in_words() {
        for ((entries, says) in listOf(
            mapOf("readme.txt" to ByteArray(3)) to "There are no APKs",
            mapOf("split_config.en.apk" to apk("config.en")) to "There is no main APK",
            mapOf("base.apk" to ByteArray(40)) to "couldn't be read",
        )) try {
            read("x.xapk", entries)
            fail("read it")
        } catch (e: BundleUnreadable) {
            assertTrue(e.message, says in e.message!!)
        }
    }

    @Test fun an_old_encrypted_apkm_is_told_from_a_zip_and_from_rubbish() {
        fun le(v: Long) = ByteArray(8) { (v shr (8 * it)).toByte() }
        val old = byteArrayOf(0, 2) + le(2) + le(67_108_864) + le(65_536)
        assertTrue(BundleReader.isOldEncrypted(old))
        assertFalse(BundleReader.isOldEncrypted(zip(mapOf("base.apk" to ByteArray(90))).copyOf(BundleReader.HEAD)))
        assertFalse(BundleReader.isOldEncrypted(ByteArray(BundleReader.HEAD)))
        assertFalse(BundleReader.isOldEncrypted("<!doctype html><html><head>".toByteArray()))
        assertFalse("cut short", BundleReader.isOldEncrypted(old.copyOf(10)))
    }

    @Test fun an_installed_apps_own_files_read_the_same_way() {
        val files = mapOf("base.apk" to apk(), "split_config.en.apk" to apk("config.en")).map { (n, b) -> File(tmp.root, n).apply { writeBytes(b) } }
        assertEquals(listOf("base.apk", "split_config.en.apk"), runBlocking { BundleReader.read(BundleReader.Loose(files), "x", phone) }.takes)
    }
}
