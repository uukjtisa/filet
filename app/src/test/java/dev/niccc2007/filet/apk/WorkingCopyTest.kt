package dev.niccc2007.filet.apk

import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.smali.Smali
import com.android.tools.smali.smali.SmaliOptions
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

    @Before fun make() {
        apk = tmp.newFile("base.apk")
        ZipOutputStream(apk.outputStream()).use { z ->
            fun put(name: String, b: ByteArray, stored: Boolean = false) {
                val e = ZipEntry(name)
                if (stored) { e.method = ZipEntry.STORED; e.size = b.size.toLong(); e.crc = CRC32().apply { update(b) }.value }
                z.putNextEntry(e); z.write(b); z.closeEntry()
            }
            put("AndroidManifest.xml", manifest("1.0"))
            // Names a shrunk app has: the same but for case.
            put("classes.dex", dex(23, "Lcom/x/a;" to "small", "Lcom/x/A;" to "big"))
            put("classes2.dex", dex(28, "Lcom/y/Main;" to "main"))
            put("resources.arsc", ByteArray(300) { it.toByte() }, stored = true)
            put("res/a.xml", "lower".toByteArray())
            put("res/A.xml", "UPPER".toByteArray())
            put("assets/note.txt", "note".toByteArray())
            put("META-INF/MANIFEST.MF", "x".toByteArray())
            put("META-INF/CERT.RSA", "x".toByteArray())
            put("META-INF/services/x", "kept".toByteArray())
        }
        copy = WorkingCopy(File(tmp.root, "work"))
    }

    private fun build(): File = File(tmp.root, "out.apk").also { runBlocking { copy.build(apk, it) } }

    private fun bytes(f: File, name: String): ByteArray? =
        ZipFile(f).use { z -> z.getEntry(name)?.let { e -> z.getInputStream(e).use { it.readBytes() } } }

    private fun types(raw: ByteArray) = DexBackedDexFile(Opcodes.forApi(35), raw).classes.map { it.type }.toSet()

    private fun strings(raw: ByteArray) = DexBackedDexFile(Opcodes.forApi(35), raw).stringSection.map { it }

    private fun smali(type: String) =
        copy.dir.walk().first { it.name.endsWith(".smali") && it.readText().contains(".class public $type") }

    private fun File.swap(a: String, b: String) = writeText(readText().replace(a, b))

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
        val out = build()
        for (n in listOf("classes2.dex", "resources.arsc", "res/a.xml", "res/A.xml", "assets/note.txt", "AndroidManifest.xml", "META-INF/services/x")) {
            assertArrayEquals(n, bytes(apk, n), bytes(out, n))
        }
        assertNull("the old signature goes", bytes(out, "META-INF/CERT.RSA"))
        assertEquals(ZipEntry.STORED, ZipFile(out).use { it.getEntry("resources.arsc").method })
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

    @Test fun the_manifest_alone_needs_no_decompile() {
        copy.writeManifest(apk, manifest("2.0"))
        assertFalse(copy.state()!!.decompiled)
        val out = build()
        assertArrayEquals(manifest("2.0"), bytes(out, "AndroidManifest.xml"))
        assertArrayEquals(bytes(apk, "classes.dex"), bytes(out, "classes.dex"))
        copy.undoManifest(apk)
        assertNull(copy.state())
    }

    @Test fun a_manifest_edit_is_read_back_and_survives_a_decompile() {
        copy.writeManifest(apk, manifest("2.0"))
        assertArrayEquals(manifest("2.0"), copy.readManifest(apk))
        assertTrue(runBlocking { copy.decompile(apk) }.manifestEdited)
        assertArrayEquals(manifest("2.0"), bytes(build(), "AndroidManifest.xml"))
        copy.undoManifest(apk)
        assertArrayEquals(manifest("1.0"), copy.readManifest(apk))
        assertTrue(copy.state()!!.decompiled)
        assertArrayEquals(manifest("1.0"), bytes(build(), "AndroidManifest.xml"))
    }

    @Test fun files_edited_added_and_deleted_in_the_copy_show_in_the_apk() {
        runBlocking { copy.decompile(apk) }
        File(copy.dir, "original/resources.arsc").writeBytes(ByteArray(500) { 3 })
        File(copy.dir, "original/assets/new.txt").writeText("new")
        File(copy.dir, "original/assets/note.txt").delete()
        val out = build()
        assertEquals(500, bytes(out, "resources.arsc")!!.size)
        assertEquals("new", bytes(out, "assets/new.txt")!!.decodeToString())
        assertNull(bytes(out, "assets/note.txt"))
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
        assertThrows(IllegalStateException::class.java) { copy.writeManifest(apk, manifest("3")) }
    }

    @Test fun a_decompile_that_fails_keeps_the_copy_there_was() {
        copy.writeManifest(apk, manifest("2.0"))
        val broken = tmp.newFile("broken.apk").apply { writeText("not a zip") }
        assertThrows(Exception::class.java) { runBlocking { copy.decompile(broken) } }
        assertTrue(copy.state()!!.manifestEdited)
        assertFalse(File(tmp.root, "work.part").exists())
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
        val out = File(tmp.root, "real-out.apk")
        val built = runBlocking { copy.build(real, out) }
        val t3 = System.currentTimeMillis()
        assertEquals(before.size, built.dexes)
        assertEquals(before, classesIn(out))
        val signed = File(tmp.root, "real-signed.apk")
        ApkSign.sign(key(), out, signed, 26)
        assertNull(ApkSign.problem(signed, 26))
        println("REAL ${s.smaliFiles} classes in ${before.size} dexes, decompile ${t1 - t0} ms, build ${t3 - t2} ms")
    }
}
