package dev.niccc2007.filet.apk

import com.reandroid.apk.ApkModule
import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Pieces of one app joined into one APK, on pieces made here. */
class BundleMergeTest {

    @get:Rule val tmp = TemporaryFolder()

    private val steps = ArrayList<String>()
    private var last = 0L to 0L
    private val watch = object : BundleMerge.Watch {
        override fun step(name: String) { steps += name }
        override fun wrote(done: Long, total: Long) { last = done to total }
    }

    private fun manifest(split: String?, code: Int = 7, pkg: String = "com.example.app"): ByteArray {
        // build a whole fake app for one assert
        val m = AndroidManifestBlock()
        m.packageName = pkg
        m.setVersionCode(code)
        m.setMinSdkVersion(21)
        if (split != null) {
            m.setSplit(split, true)
        } else {
            m.getOrCreateApplicationElement().getOrCreateAndroidAttribute("isSplitRequired", 0x01010591).setValueAsBoolean(true)
            m.manifestElement.getOrCreateAndroidAttribute("requiredSplitTypes", 0x0101064e).setValueAsString("base__abi")
        }
        m.refresh()
        return m.bytes
    }

    /** A module has a package id of its own, as the store builds them; the main app's is 0x7f. */
    private fun table(name: String, text: String, id: Int = 0x7f, pkg: String = "com.example.app"): ByteArray {
        val t = TableBlock()
        t.newPackage(id, pkg).getOrCreate("", "string", name).setValueAsString(text)
        t.refreshFull()
        return t.bytes
    }

    private fun piece(name: String, manifest: ByteArray, arsc: ByteArray?, vararg files: Pair<String, ByteArray>): File {
        val f = File(tmp.root, name)
        ZipOutputStream(f.outputStream()).use { z ->
            fun put(n: String, b: ByteArray, stored: Boolean = false) {
                val e = ZipEntry(n)
                if (stored) { e.method = ZipEntry.STORED; e.size = b.size.toLong(); e.crc = CRC32().apply { update(b) }.value }
                z.putNextEntry(e); z.write(b); z.closeEntry()
            }
            put("AndroidManifest.xml", manifest)
            arsc?.let { put("resources.arsc", it, stored = true) }
            for ((n, b) in files) put(n, b, stored = n.endsWith(".so"))
            put("META-INF/CERT.RSA", "x".toByteArray())
        }
        return f
    }

    private fun bundle(): List<File> = listOf(
        // Out of order on purpose: the base is known by its manifest, not by its place or name.
        piece("split_config.arm64_v8a.apk", manifest("config.arm64_v8a"), null, "lib/arm64-v8a/libx.so" to ByteArray(64) { 7 }),
        piece("split_offline.apk", manifest("offline"), table("offline", "Offline maps", 0x83, "com.example.app.offline"), "classes.dex" to "module".toByteArray(), "assets/note.txt" to "other".toByteArray()),
        piece("whatever.apk", manifest(null), table("app_name", "Maps"), "classes2.dex" to "two".toByteArray(), "classes.dex" to "one".toByteArray(), "assets/note.txt" to "note".toByteArray()),
    )

    private fun bytes(f: File, name: String): ByteArray? = ZipFile(f).use { z -> z.getEntry(name)?.let { e -> z.getInputStream(e).use { it.readBytes() } } }

    @Test fun `code is renumbered after the main app's, and everything else goes in once`() {
        val out = File(tmp.root, "out.apk")
        val r = BundleMerge.merge(bundle(), out, watch)
        assertEquals(listOf("one", "two", "module"), listOf("classes.dex", "classes2.dex", "classes3.dex").map { String(bytes(out, it)!!) })
        assertArrayEquals(ByteArray(64) { 7 }, bytes(out, "lib/arm64-v8a/libx.so"))
        assertEquals("the main app's file is the one kept", "note", String(bytes(out, "assets/note.txt")!!))
        assertEquals(listOf("assets/note.txt"), r.clashes)
        assertEquals(3, r.dexes)
        assertNull("the old signature can't stand", bytes(out, "META-INF/CERT.RSA"))
        ZipFile(out).use { z ->
            assertEquals("Android 11 refuses a compressed table", ZipEntry.STORED, z.getEntry("resources.arsc").method)
            assertEquals(z.size(), z.entries().asSequence().map { it.name }.toSet().size)
        }
        assertEquals(BundleMerge.STEPS, steps)
        assertEquals("the bar ends full", last.second, last.first)
    }

    @Test fun `it reads as a whole app, with every piece's text`() {
        val out = File(tmp.root, "out.apk")
        BundleMerge.merge(bundle(), out, watch)
        ApkModule.loadApkFile(out).use { m ->
            m.setLoadDefaultFramework(false)
            val mf = m.androidManifest
            assertEquals("com.example.app", mf.packageName)
            assertNull(mf.split)
            assertNull("left in, Android waits for splits that never come", mf.applicationElement.searchAttributeByResourceId(0x01010591))
            assertNull(mf.manifestElement.searchAttributeByResourceId(0x0101064e))
            val byId = m.tableBlock.listPackages().associateBy { it.id }
            assertEquals(setOf(0x7f, 0x83), byId.keys)
            assertEquals("Maps", byId.getValue(0x7f).getResource("string", "app_name").get().valueAsString)
            assertEquals("Offline maps", byId.getValue(0x83).getResource("string", "offline").get().valueAsString)
        }
    }

    /** A main app that says it comes in pieces in every way, through references that lead nowhere. */
    private fun tangled(): ByteArray {
        val m = AndroidManifestBlock()
        m.packageName = "com.example.app"
        m.setVersionCode(7)
        val app = m.getOrCreateApplicationElement()
        fun put(tag: String, name: String, value: (com.reandroid.arsc.chunk.xml.ResXmlAttribute) -> Unit = {}) = app.createChildElement(tag).run {
            getOrCreateAndroidAttribute("name", 0x01010003).setValueAsString(name)
            if (tag == "meta-data") value(getOrCreateAndroidAttribute("value", 0x01010024))
        }
        put("meta-data", "com.android.vending.splits") { it.setTypeAndData(com.reandroid.arsc.value.ValueType.REFERENCE, 0x7f0f0001) }
        put("meta-data", "com.android.vending.splits.required") { it.setValueAsBoolean(true) }
        put("meta-data", "com.example.kept") { it.setTypeAndData(com.reandroid.arsc.value.ValueType.REFERENCE, 0x7f0f0002) }
        put("activity", "com.google.android.play.core.missingsplits.PlayCoreMissingSplitsActivity")
        put("activity", "com.example.app.Main")
        m.refresh()
        return m.bytes
    }

    @Test fun `a note about pieces that points at nothing is dropped, and the app's own stay`() {
        val out = File(tmp.root, "out.apk")
        val b = listOf(piece("base.apk", tangled(), table("app_name", "Maps"), "res/xml/splits0.xml" to "list".toByteArray()), piece("split_en.apk", manifest("config.en"), null))
        BundleMerge.merge(b, out, watch)
        ApkModule.loadApkFile(out).use { m ->
            val names = m.androidManifest.applicationElement.recursiveElements().asSequence().mapNotNull { it.searchAttributeByResourceId(0x01010003)?.valueAsString }.toList()
            assertEquals(listOf("com.example.kept", "com.example.app.Main"), names)
        }
    }

    @Test fun `pieces that don't belong together are refused before anything is written`() {
        val out = File(tmp.root, "out.apk")
        val b = bundle()
        fun refused(says: String, vararg f: File) {
            val e = assertThrows(IllegalStateException::class.java) { BundleMerge.merge(f.toList(), out, watch) }
            assertTrue(e.message!!, says in e.message!!)
            assertFalse(out.exists())
        }
        refused("main APK is missing", b[0], b[1])
        refused("another version", b[2], piece("old.apk", manifest("old", code = 6), null))
        refused("another app", b[2], piece("other.apk", manifest("x", pkg = "com.other.app"), null))
        refused("2 main APKs", b[2], piece("second.apk", manifest(null), null))
    }

    @Test fun `dex files are told from files that look like them`() {
        assertEquals(listOf(1, 2, 12, 0, 0, 0), listOf("classes.dex", "classes2.dex", "classes12.dex", "classes1.dex", "assets/classes.dex", "classesx.dex").map(BundleMerge::dexNumber))
    }
}
