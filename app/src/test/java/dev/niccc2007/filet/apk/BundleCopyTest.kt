package dev.niccc2007.filet.apk

import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.smali.Smali
import com.android.tools.smali.smali.SmaliOptions
import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A bundle taken apart into a folder for each APK, edited and put back, on one made here. */
class BundleCopyTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var bundle: File
    private lateinit var copy: BundleCopy
    private val signed = ArrayList<Int>()
    private val phone = BundlePhone(31, listOf("arm64-v8a"), "xxhdpi", listOf("en"))

    private fun dex(type: String, says: String): ByteArray {
        val d = tmp.newFolder()
        File(d, "c.smali").writeText(
            ".class public $type\n.super Ljava/lang/Object;\n\n.method public static says()Ljava/lang/String;\n    .registers 1\n" +
                "    const-string v0, \"$says\"\n    return-object v0\n.end method\n",
        )
        val out = File(d, "out.dex")
        assertTrue(Smali.assemble(SmaliOptions().apply { apiLevel = 26; outputDexFile = out.path }, listOf(d.path)))
        return out.readBytes()
    }

    private fun manifest(split: String?): ByteArray = AndroidManifestBlock().run {
        packageName = "com.example.app"
        setVersionCode(7)
        setMinSdkVersion(23)
        if (split != null) setSplit(split, true) else getOrCreateApplicationElement()
        refresh()
        bytes
    }

    private fun table(name: String, text: String, id: Int = 0x7f, pkg: String = "com.example.app"): ByteArray = TableBlock().run {
        newPackage(id, pkg).getOrCreate("", "string", name).setValueAsString(text)
        refreshFull()
        bytes
    }

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray = java.io.ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> for ((n, b) in files) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    private fun read(b: ByteArray): Map<String, ByteArray> =
        ZipInputStream(ByteArrayInputStream(b)).use { z -> generateSequence { z.nextEntry }.associate { it.name to z.readBytes() } }

    private fun entry(f: File, name: String): ByteArray = ZipFile(f).use { z -> z.getInputStream(z.getEntry(name)).readBytes() }
    private fun says(dex: ByteArray) = DexBackedDexFile(Opcodes.forApi(26), dex).stringSection.map { it }
    private fun app(apk: ByteArray) = AndroidManifestBlock.load(ByteArrayInputStream(read(apk).getValue("AndroidManifest.xml"))).let { it.packageName to it.versionCode }

    @Before fun make() {
        bundle = File(tmp.root, "maps.xapk")
        bundle.writeBytes(
            zip(
                "com.example.app.apk" to zip("AndroidManifest.xml" to manifest(null), "resources.arsc" to table("app_name", "Maps"), "classes.dex" to dex("Lcom/a/Main;", "main")),
                "offline.apk" to zip("AndroidManifest.xml" to manifest("offline"), "resources.arsc" to table("title", "Offline", 0x80, "com.example.app.offline"), "classes.dex" to dex("Lcom/a/Offline;", "offline")),
                "config.arm64_v8a.apk" to zip("AndroidManifest.xml" to manifest("config.arm64_v8a"), "lib/arm64-v8a/libx.so" to ByteArray(64) { 7 }),
                "icon.png" to byteArrayOf(1, 2, 3), "manifest.json" to "{}".toByteArray(), "META-INF/STORE.RSA" to "x".toByteArray(),
            ),
        )
        copy = BundleCopy(File(tmp.root, "work"))
        runBlocking { copy.decompile(bundle, BundleReader.Zipped(bundle).use { BundleReader.read(it, bundle.name, phone) }.pieces) }
    }

    private fun build(from: File = bundle): Pair<File, BundleCopy.Sealed> = File(tmp.root, "out.apks").let { out ->
        // Signed here is copied: the signature itself is ApkSign's, tested with it.
        out to runBlocking { copy.build(from, out, sign = { a, b, min -> a.copyTo(b, overwrite = true); signed += min }) }
    }

    @Test fun `each piece is a folder of its own, with its own manifest and code`() {
        assertEquals(listOf("base", "split_offline", "pieces/arm64_v8a"), copy.state()!!.modules.map { it.place })
        for (f in listOf("base/AndroidManifest.xml", "base/res/values/strings.xml", "base/smali/com/a/Main.smali", "split_offline/smali/com/a/Offline.smali", "split_offline/AndroidManifest.xml", "pieces/arm64_v8a/AndroidManifest.xml", "pieces/arm64_v8a/lib/arm64-v8a/libx.so")) {
            assertTrue(f, File(copy.dir, f).isFile)
        }
        assertTrue(copy.changes().isEmpty())
    }

    @Test fun `code edited in a module goes back into that module alone, and every piece is signed`() {
        File(copy.dir, "split_offline/smali/com/a/Offline.smali").run { writeText(readText().replace("\"offline\"", "\"edited\"")) }
        assertEquals(listOf("split_offline" to 1), copy.changes().map { it.key.place to it.value })
        val (out, built) = build()
        assertEquals(1, built.modules)
        assertTrue("edited" in says(read(entry(out, "offline.apk")).getValue("classes.dex")))
        assertArrayEquals(read(entry(bundle, "com.example.app.apk")).getValue("classes.dex"), read(entry(out, "com.example.app.apk")).getValue("classes.dex"))
        assertEquals("all three, for the version they are made for", listOf(23, 23, 23), signed)
        ZipFile(out).use { z ->
            assertEquals(setOf("com.example.app.apk", "offline.apk", "config.arm64_v8a.apk", "icon.png", "manifest.json"), z.entries().asSequence().map { it.name }.toSet())
            assertEquals(ZipEntry.STORED, z.getEntry("offline.apk").method)
        }
        built.close()
    }

    @Test fun `a version and package changed in the main app are written into the rest`() {
        File(copy.dir, "base/AndroidManifest.xml").run {
            writeText(readText().replace("versionCode=\"7\"", "versionCode=\"12\"").replace("package=\"com.example.app\"", "package=\"com.example.other\""))
        }
        val (out, built) = build()
        for (n in listOf("com.example.app.apk", "offline.apk", "config.arm64_v8a.apk")) assertEquals(n, "com.example.other" to 12, app(entry(out, n)))
        built.close()
    }

    @Test fun `reset puts every module back`() {
        for (f in listOf("base/smali/com/a/Main.smali", "split_offline/smali/com/a/Offline.smali")) File(copy.dir, f).appendText("\n# mine\n")
        val piece = File(copy.dir, "pieces/arm64_v8a/AndroidManifest.xml")
        val was = piece.readText()
        piece.writeText(was.replace("versionCode=\"7\"", "versionCode=\"8\""))
        assertEquals(3, runBlocking { copy.reset(bundle) })
        assertEquals(was, piece.readText())
        assertTrue(copy.changes().isEmpty())
    }

    @Test fun `after it takes the bundle's place, the next edit builds on it`() {
        val main = File(copy.dir, "base/smali/com/a/Main.smali")
        main.writeText(main.readText().replace("\"main\"", "\"first\""))
        val (out, built) = build()
        out.copyTo(bundle, overwrite = true)
        copy.adopt(built, bundle)
        built.close()
        assertTrue(copy.changes().isEmpty())
        assertFalse(copy.state()!!.staleFor(bundle))
        val offline = File(copy.dir, "split_offline/smali/com/a/Offline.smali")
        offline.writeText(offline.readText().replace("\"offline\"", "\"second\""))
        val (again, b) = build()
        assertTrue("first" in says(read(entry(again, "com.example.app.apk")).getValue("classes.dex")))
        assertTrue("second" in says(read(entry(again, "offline.apk")).getValue("classes.dex")))
        b.close()
    }

    @Test fun `a manifest changed with no workspace, and signing as it is, keep everything else`() {
        val pieces = runBlocking { BundleReader.Zipped(bundle).use { BundleReader.read(it, bundle.name, phone) } }.pieces
        val edited = AndroidManifestBlock.load(ByteArrayInputStream(manifest(null))).run { setVersionCode(20); refresh(); bytes }
        val out = File(tmp.root, "quick.xapk")
        runBlocking { BundleCopy.resign(bundle, pieces, edited, out, File(tmp.root, "quick"), { a, b, _ -> a.copyTo(b, overwrite = true) }) }.use { sealed ->
            for (n in listOf("com.example.app.apk", "offline.apk", "config.arm64_v8a.apk")) assertEquals(n, "com.example.app" to 20, app(entry(out, n)))
            assertArrayEquals(read(entry(bundle, "offline.apk")).getValue("classes.dex"), read(entry(out, "offline.apk")).getValue("classes.dex"))
            // It took the bundle's place: a workspace there keeps its own edits and takes the manifest.
            File(copy.dir, "split_offline/smali/com/a/Offline.smali").appendText("\n# mine\n")
            out.copyTo(bundle, overwrite = true)
            copy.takeManifests(sealed, bundle)
        }
        assertFalse(copy.state()!!.staleFor(bundle))
        assertEquals(listOf("split_offline" to 1), copy.changes().map { it.key.place to it.value })
        assertTrue("20" in File(copy.dir, "base/AndroidManifest.xml").readText())
        assertFalse("its pieces on the way are gone", File(tmp.root, "quick").exists())
    }

    @Test fun `a bundle that was replaced is refused`() {
        bundle.appendBytes(byteArrayOf(0))
        assertThrows(IllegalStateException::class.java) { build() }
    }

    @Test fun `folders never share a name or lead out of the workspace`() {
        fun p(split: String?, kind: AppBundle.Kind, module: String? = null, value: String? = null) = AppBundle.Piece("$split.apk", split, kind, module, value, 1)
        val places = BundleCopy.places(
            listOf(
                p(null, AppBundle.Kind.BASE), p("maps", AppBundle.Kind.MODULE), p("Maps", AppBundle.Kind.MODULE), p("../../x", AppBundle.Kind.MODULE),
                p("config.en", AppBundle.Kind.LANGUAGE, null, "en"), p("maps.config.en", AppBundle.Kind.LANGUAGE, "maps", "en"),
            ),
        ).values.toList()
        assertEquals(listOf("base", "split_maps", "split_Maps_2", "split_______x", "pieces/en", "pieces/maps_en"), places)
    }
}
