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
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** An APK taken apart, edited, built back and signed, on a real APK made here. */
class WorkingCopyTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var apk: File
    private lateinit var copy: WorkingCopy

    private fun dex(api: Int, vararg classes: Pair<String, String>): ByteArray {
        val d = tmp.newFolder()
        classes.forEachIndexed { i, (type, says) ->
            File(d, "c$i.smali").writeText(
                ".class public $type\n.super Ljava/lang/Object;\n\n.method public static says()Ljava/lang/String;\n    .registers 1\n" +
                    "    const-string v0, \"$says\"\n    return-object v0\n.end method\n",
            )
        }
        val out = File(d, "out.dex")
        assertTrue(Smali.assemble(SmaliOptions().apply { apiLevel = api; outputDexFile = out.path }, listOf(d.path)))
        return out.readBytes()
    }

    private fun manifest(version: String): ByteArray {
        val m = AndroidManifestBlock()
        m.packageName = "com.example.app"
        m.versionName = version
        m.setVersionCode(7)
        m.setMinSdkVersion(16)
        m.refresh()
        return ByteArrayOutputStream().also { m.writeBytes(it) }.toByteArray()
    }

    /** A resource table ARSCLib can read: one string. */
    private fun table(): ByteArray {
        val t = TableBlock()
        t.newPackage(0x7f, "com.example.app").getOrCreate("", "string", "app_name").setValueAsString("Hello table")
        t.refreshFull()
        return t.bytes
    }

    private fun makeApk(name: String, arsc: ByteArray): File {
        val f = tmp.newFile(name)
        ZipOutputStream(f.outputStream()).use { z ->
            fun put(n: String, b: ByteArray, stored: Boolean = false) {
                val e = ZipEntry(n)
                if (stored) { e.method = ZipEntry.STORED; e.size = b.size.toLong(); e.crc = CRC32().apply { update(b) }.value }
                z.putNextEntry(e); z.write(b); z.closeEntry()
            }
            put("AndroidManifest.xml", manifest("1.0"))
            // Names a shrunk app has: the same but for case.
            put("classes.dex", dex(23, "Lcom/x/a;" to "small", "Lcom/x/A;" to "big"))
            put("classes2.dex", dex(28, "Lcom/y/Main;" to "main"))
            put("resources.arsc", arsc, stored = true)
            put("assets/note.txt", "note".toByteArray())
            put("lib/arm64-v8a/libx.so", ByteArray(64) { 7 }, stored = true)
            put("META-INF/MANIFEST.MF", "x".toByteArray())
            put("META-INF/CERT.RSA", "x".toByteArray())
            put("META-INF/services/x", "kept".toByteArray())
        }
        return f
    }

    /** An APK whose resources can't be read, laid out raw. */
    private lateinit var junk: File

    @Before fun make() {
        apk = makeApk("base.apk", table())
        junk = makeApk("junk.apk", ByteArray(300) { it.toByte() })
        copy = WorkingCopy(File(tmp.root, "work"))
    }

    private fun build(from: File = apk): File = File(tmp.root, "out.apk").also { runBlocking { copy.build(from, it) } }

    private fun bytes(f: File, name: String): ByteArray? =
        ZipFile(f).use { z -> z.getEntry(name)?.let { e -> z.getInputStream(e).use { it.readBytes() } } }

    private fun types(raw: ByteArray) = DexBackedDexFile(Opcodes.forApi(35), raw).classes.map { it.type }.toSet()

    private fun strings(raw: ByteArray) = DexBackedDexFile(Opcodes.forApi(35), raw).stringSection.map { it }

    private fun smali(type: String) =
        copy.dir.walk().first { it.name.endsWith(".smali") && it.readText().contains(".class public $type") }

    private fun File.swap(a: String, b: String) = writeText(readText().replace(a, b))

    private fun holds(raw: ByteArray, text: String): Boolean {
        val hay = String(raw, Charsets.ISO_8859_1)
        return hay.contains(String(text.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)) ||
            hay.contains(String(text.toByteArray(Charsets.UTF_16LE), Charsets.ISO_8859_1))
    }

    @Test fun the_layout_is_apktools() {
        val s = runBlocking { copy.decompile(apk) }
        assertTrue(s.decoded)
        assertEquals(WorkingCopy.LAYOUT, s.layout)
        assertTrue(File(copy.dir, "AndroidManifest.xml").readText().contains("com.example.app"))
        assertTrue(File(copy.dir, "res").walk().any { it.isFile && it.readText().contains("Hello table") })
        assertTrue(File(copy.dir, "smali").isDirectory && File(copy.dir, "smali_classes2").isDirectory)
        assertEquals("note", File(copy.dir, "assets/note.txt").readText())
        assertTrue(File(copy.dir, "lib/arm64-v8a/libx.so").isFile)
        assertFalse(File(copy.dir, "original").exists())
        assertEquals(0, copy.changes().count)
    }

    @Test fun classes_that_differ_only_in_case_both_survive() {
        val s = runBlocking { copy.decompile(apk) }
        assertEquals(3, s.smaliFiles)
        smali("Lcom/x/a;").swap("small", "edited!")
        val raw = bytes(build(), "classes.dex")!!
        assertEquals(setOf("Lcom/x/a;", "Lcom/x/A;"), types(raw))
        assertTrue("edited!" in strings(raw) && "big" in strings(raw) && "small" !in strings(raw))
    }

    @Test fun what_was_not_touched_stays_byte_for_byte() {
        runBlocking { copy.decompile(apk) }
        smali("Lcom/x/A;").swap("big", "bigger")
        assertEquals(1, copy.changes().count)
        val out = build()
        for (n in listOf("classes2.dex", "resources.arsc", "assets/note.txt", "AndroidManifest.xml", "META-INF/services/x", "lib/arm64-v8a/libx.so")) {
            assertArrayEquals(n, bytes(apk, n), bytes(out, n))
        }
        assertNull("the old signature goes", bytes(out, "META-INF/CERT.RSA"))
        assertEquals(ZipEntry.STORED, ZipFile(out).use { it.getEntry("resources.arsc").method })
    }

    @Test fun a_file_saved_unchanged_is_not_a_change() {
        runBlocking { copy.decompile(apk) }
        val f = smali("Lcom/y/Main;")
        f.writeText(f.readText())
        f.setLastModified(f.lastModified() + 5_000)
        assertEquals(0, copy.changes().count)
    }

    @Test fun an_edited_resource_is_encoded_into_the_apk() {
        runBlocking { copy.decompile(apk) }
        val strings = File(copy.dir, "res").walk().first { it.isFile && it.readText().contains("Hello table") }
        strings.swap("Hello table", "Edited table")
        assertEquals(1, copy.changes().count)
        val out = build()
        val arsc = bytes(out, "resources.arsc")!!
        assertTrue(holds(arsc, "Edited table") && !holds(arsc, "Hello table"))
        assertArrayEquals("the code is untouched", bytes(apk, "classes.dex"), bytes(out, "classes.dex"))
        assertEquals("note", bytes(out, "assets/note.txt")!!.decodeToString())
    }

    @Test fun a_dex_keeps_the_format_it_had() {
        runBlocking { copy.decompile(apk) }
        smali("Lcom/x/a;").appendText("\n# touched\n")
        smali("Lcom/y/Main;").appendText("\n# touched\n")
        val out = build()
        assertEquals(35, WorkingCopy.dexVersion(bytes(out, "classes.dex")!!))
        assertEquals(39, WorkingCopy.dexVersion(bytes(apk, "classes2.dex")!!))
        assertEquals(39, WorkingCopy.dexVersion(bytes(out, "classes2.dex")!!))
    }

    @Test fun files_edited_added_and_deleted_show_in_the_apk() {
        runBlocking { copy.decompile(apk) }
        File(copy.dir, "assets/new.txt").writeText("new")
        File(copy.dir, "assets/note.txt").delete()
        File(copy.dir, "lib/arm64-v8a/libx.so").writeBytes(ByteArray(80) { 9 })
        val ch = copy.changes()
        assertEquals(listOf("assets/new.txt"), ch.added)
        assertEquals(listOf("assets/note.txt"), ch.deleted)
        assertEquals(listOf("lib/arm64-v8a/libx.so"), ch.changed)
        val out = build()
        assertEquals("new", bytes(out, "assets/new.txt")!!.decodeToString())
        assertNull(bytes(out, "assets/note.txt"))
        assertEquals(80, bytes(out, "lib/arm64-v8a/libx.so")!!.size)
        assertEquals(ZipEntry.STORED, ZipFile(out).use { it.getEntry("lib/arm64-v8a/libx.so").method })
    }

    @Test fun reset_puts_back_only_what_changed() {
        runBlocking { copy.decompile(apk) }
        val main = smali("Lcom/y/Main;")
        main.swap("main", "changed")
        File(copy.dir, "assets/note.txt").writeText("changed")
        File(copy.dir, "assets/added.txt").writeText("added")
        val untouched = smali("Lcom/x/a;")
        val was = untouched.lastModified()
        untouched.setLastModified(was - 60_000)
        assertEquals(3, copy.changes().count)
        assertEquals(3, runBlocking { copy.reset(apk) })
        assertEquals(0, copy.changes().count)
        assertTrue(smali("Lcom/y/Main;").readText().contains("\"main\""))
        assertEquals("note", File(copy.dir, "assets/note.txt").readText())
        assertFalse(File(copy.dir, "assets/added.txt").exists())
        assertEquals("a folder with no change is not made again", was - 60_000, smali("Lcom/x/a;").lastModified())
    }

    @Test fun resources_that_cant_be_read_are_laid_out_raw_and_still_build() {
        val s = runBlocking { copy.decompile(junk) }
        assertFalse(s.decoded)
        assertEquals(300L, File(copy.dir, "resources.arsc").length())
        File(copy.dir, "resources.arsc").writeBytes(ByteArray(500) { 3 })
        val out = build(junk)
        assertEquals(500, bytes(out, "resources.arsc")!!.size)
        assertEquals(ZipEntry.STORED, ZipFile(out).use { it.getEntry("resources.arsc").method })
        assertArrayEquals(bytes(junk, "AndroidManifest.xml"), bytes(out, "AndroidManifest.xml"))
    }

    @Test fun a_manifest_swap_needs_no_workspace() {
        val out = File(tmp.root, "m.apk")
        WorkingCopy.withManifest(apk, manifest("2.0"), out)
        assertArrayEquals(manifest("2.0"), bytes(out, "AndroidManifest.xml"))
        assertArrayEquals(bytes(apk, "classes.dex"), bytes(out, "classes.dex"))
        assertArrayEquals(bytes(apk, "resources.arsc"), bytes(out, "resources.arsc"))
        assertNull(bytes(out, "META-INF/CERT.RSA"))
        assertEquals(ZipEntry.STORED, ZipFile(out).use { it.getEntry("resources.arsc").method })
    }

    @Test fun an_old_manifest_edit_is_carried_in_as_a_change() {
        runBlocking { copy.decompile(apk, manifest = manifest("2.0")) }
        assertTrue(File(copy.dir, "AndroidManifest.xml").readText().contains("2.0"))
        assertEquals(listOf("AndroidManifest.xml"), copy.changes().changed)
    }

    @Test fun settled_after_a_replace_nothing_is_changed() {
        runBlocking { copy.decompile(apk) }
        smali("Lcom/y/Main;").swap("main", "changed")
        File(copy.dir, "assets/added.txt").writeText("added")
        val out = build()
        copy.settle()
        assertEquals(0, copy.changes().count)
        copy.follow(out)
        // Built again from the APK it replaced, the added file is now one of its own.
        val again = File(tmp.root, "again.apk").also { runBlocking { copy.build(out, it) } }
        assertEquals("added", bytes(again, "assets/added.txt")!!.decodeToString())
        assertTrue("changed" in strings(bytes(again, "classes2.dex")!!))
    }

    @Test fun a_mistake_in_the_code_names_the_file_and_line() {
        runBlocking { copy.decompile(apk) }
        smali("Lcom/y/Main;").swap("return-object v0", "return-objekt v0")
        val e = assertThrows(IllegalStateException::class.java) { build() }
        assertTrue(e.message, Regex("^com/y/Main\\.smali, line \\d+: .+").containsMatchIn(e.message!!))
    }

    @Test fun an_apk_that_was_replaced_is_refused() {
        runBlocking { copy.decompile(apk) }
        apk.appendBytes(ByteArray(3))
        assertThrows(IllegalStateException::class.java) { build() }
        assertThrows(IllegalStateException::class.java) { runBlocking { copy.reset(apk) } }
    }

    @Test fun a_decompile_that_fails_keeps_the_workspace_there_was() {
        runBlocking { copy.decompile(apk) }
        val broken = tmp.newFile("broken.apk").apply { writeText("not a zip") }
        assertThrows(Exception::class.java) { runBlocking { copy.decompile(broken) } }
        assertTrue(copy.state()!!.decompiled)
        assertFalse(File(tmp.root, "work.part").exists())
    }

    @Test fun a_first_layout_workspace_moves_with_its_edits() {
        // The first layout, as it was written: code folders at the top, the rest under original/.
        runBlocking { copy.decompile(apk) }
        val dir = copy.dir
        val original = File(dir, "original").apply { mkdirs() }
        ZipFile(apk).use { z ->
            File(dir, ".filet/original").bufferedWriter().use { w ->
                for (e in z.entries()) {
                    if (WorkingCopy.isDex(e.name)) continue
                    val f = File(original, e.name).apply { parentFile?.mkdirs() }
                    z.getInputStream(e).use { i -> f.outputStream().use { i.copyTo(it) } }
                    w.write("${e.crc} ${e.name}\n")
                }
            }
        }
        listOf("AndroidManifest.xml", "res", "assets", "lib", "META-INF", "resources.arsc").forEach { File(dir, it).deleteRecursively() }
        listOf("files", "root", "smali").forEach { File(dir, ".filet/$it").delete() }
        File(dir, ".filet/arsc").deleteRecursively()
        File(dir, ".filet/smali").writeText("smali 35 0\nsmali_classes2 39 0\n")
        val props = java.util.Properties().apply { File(dir, ".filet/state").inputStream().use { load(it) } }
        props.setProperty("layout", "1")
        props.setProperty("manifestAt", "0")
        File(dir, ".filet/state").outputStream().use { props.store(it, null) }
        smali("Lcom/y/Main;").swap("main", "kept edit")
        File(original, "assets/note.txt").writeText("edited note")
        runBlocking { copy.upgrade(apk) }
        assertEquals(WorkingCopy.LAYOUT, copy.state()!!.layout)
        assertFalse(File(dir, "original").exists())
        assertTrue(smali("Lcom/y/Main;").readText().contains("kept edit"))
        assertEquals("edited note", File(dir, "assets/note.txt").readText())
        assertEquals(setOf("smali_classes2/com/y/Main.smali", "assets/note.txt"), copy.changes().all.toSet())
    }

    private fun key(): SigningKey {
        val tool = File(System.getProperty("java.home"), "bin/keytool" + if (File.separatorChar == '\\') ".exe" else "")
        assumeTrue("no keytool in this JVM", tool.isFile)
        val store = File(tmp.root, "k.p12")
        ProcessBuilder(
            tool.path, "-genkeypair", "-alias", "k", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=Filet test", "-validity", "100",
            "-keystore", store.path, "-storetype", "PKCS12", "-storepass", "testpass",
        ).redirectErrorStream(true).start().also { it.inputStream.readBytes() }.waitFor()
        val ks = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it, "testpass".toCharArray()) } }
        return SigningKey("k", ks.getKey("k", "testpass".toCharArray()) as PrivateKey, listOf(ks.getCertificate("k") as X509Certificate), "test")
    }

    @Test fun a_rebuilt_apk_signs_and_verifies_for_an_old_app_without_sha1() {
        runBlocking { copy.decompile(apk) }
        smali("Lcom/x/a;").swap("small", "edited!")
        val signed = File(tmp.root, "signed.apk")
        ApkSign.sign(key(), build(), signed, minSdk = 8)
        assertNull(ApkSign.problem(signed, 8))
        val sf = ZipFile(signed).use { z ->
            z.entries().asSequence().first { it.name.endsWith(".SF") }.let { z.getInputStream(it).readBytes().decodeToString() }
        }
        assertTrue(sf, "SHA-256-Digest" in sf && "SHA1-Digest" !in sf)
        signed.writeBytes(signed.readBytes().also { it[200] = (it[200] + 1).toByte() })
        assertTrue("a changed byte is caught", runCatching { ApkSign.problem(signed, 8) }.getOrElse { "broken" } != null)
    }

    /** The same on an APK of any size, when one is named: `FILET_TEST_APK=<path>`. */
    @Test fun a_real_apk_goes_round() {
        val path = System.getenv("FILET_TEST_APK")
        assumeTrue("no FILET_TEST_APK", path != null)
        val real = File(path!!)
        fun classesIn(f: File) = ZipFile(f).use { z ->
            z.entries().asSequence().filter { WorkingCopy.isDex(it.name) }.toList()
                .associate { e -> e.name to types(z.getInputStream(e).readBytes()) }
        }
        val t0 = System.currentTimeMillis()
        val s = runBlocking { copy.decompile(real) }
        val t1 = System.currentTimeMillis()
        val before = classesIn(real)
        assertEquals(before.values.sumOf { it.size }, s.smaliFiles)
        // Every dex assembled again, the hardest case.
        val t2 = System.currentTimeMillis()
        copy.dir.listFiles { f -> f.name.startsWith("smali") }!!.forEach { d -> d.walk().first { it.isFile }.appendText("\n# touched\n") }
        // And a string, so its resources go through the encoder too.
        val strings = File(copy.dir, "res/values/strings.xml").takeIf { s.decoded && it.isFile }
        strings?.let { f -> f.writeText(f.readText().replaceFirst("</string>", " FiletMark</string>")) }
        val out = File(tmp.root, "real-out.apk")
        val built = runBlocking { copy.build(real, out) }
        val t3 = System.currentTimeMillis()
        assertEquals(before.size, built.dexes)
        assertEquals(before, classesIn(out))
        if (strings != null) {
            val arsc = ZipFile(out).use { z -> z.getInputStream(z.getEntry("resources.arsc")).readBytes() }
            val mark = "FiletMark"
            assertTrue(
                "the edited string is in the built table",
                String(arsc, Charsets.UTF_8).contains(mark) || String(arsc, Charsets.UTF_16LE).contains(mark) ||
                    String(arsc, 1, arsc.size - 1, Charsets.UTF_16LE).contains(mark),
            )
        }
        val signed = File(tmp.root, "real-signed.apk")
        ApkSign.sign(key(), out, signed, 26)
        assertNull(ApkSign.problem(signed, 26))
        println("REAL decoded=${s.decoded} strings=${strings != null}, ${s.smaliFiles} classes in ${before.size} dexes, decompile ${t1 - t0} ms, build ${t3 - t2} ms")
    }
}
