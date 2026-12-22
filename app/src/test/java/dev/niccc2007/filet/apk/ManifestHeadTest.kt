package dev.niccc2007.filet.apk

import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class ManifestHeadTest {

    private fun manifest(split: String?, code: Int = 7, set: AndroidManifestBlock.() -> Unit = {}): ByteArray = AndroidManifestBlock().run {
        packageName = "com.example.app"
        setVersionCode(code)
        split?.let { setSplit(it, true) }
        set()
        refresh()
        bytes
    }

    @Test fun `it says what the manifest does`() {
        val main = ManifestHead.read(manifest(null, 42))!!
        assertEquals("com.example.app" to 42L, main.packageName to main.versionCode)
        assertNull(main.split)
        assertFalse(main.feature)
        val piece = ManifestHead.read(
            manifest("maps.config.en") {
                manifestElement.getOrCreateAndroidAttribute("isFeatureSplit", 0x0101055b).setValueAsBoolean(true)
                manifestElement.getOrCreateAttribute("configForSplit", 0).setValueAsString("maps")
            },
        )!!
        assertEquals("maps.config.en", piece.split)
        assertEquals("maps", piece.configForSplit)
        assertTrue(piece.feature)
    }

    @Test fun `anything else is nothing, and nothing cut short is trusted`() {
        val whole = manifest("offline")
        assertNull(ManifestHead.read(ByteArray(0)))
        assertNull(ManifestHead.read("<manifest package=\"a\"/>".toByteArray()))
        for (n in 0 until whole.size step 3) ManifestHead.read(whole.copyOf(n))
        // Every byte wrong in turn: an answer or none, never an error and never a wait.
        for (i in whole.indices) ManifestHead.read(whole.copyOf().also { it[i] = 0x7f })
    }

    @Test fun `many threads read at once and each gets its own answer`() {
        val all = List(8) { i -> manifest("module$i", i + 1) }
        val pool = Executors.newFixedThreadPool(8)
        try {
            val done = pool.invokeAll(List(8) { t -> Callable { (0 until 4_000).all { ManifestHead.read(all[(t + it) % 8])!!.let { m -> m.split == "module${(t + it) % 8}" && m.versionCode == (t + it) % 8 + 1L } } } })
            assertTrue(done.all { it.get() })
        } finally {
            pool.shutdown()
        }
    }

    @Test fun `the facts are the ones the library reads`() {
        val bytes = manifest(null, 42) {
            versionName = "4.2"
            setMinSdkVersion(26)
            setTargetSdkVersion(35)
            setCompileSdkVersion(36)
            addUsesPermission("android.permission.CAMERA")
            addUsesPermission("android.permission.INTERNET")
            getOrCreateApplicationElement().getOrCreateAndroidAttribute("debuggable", 0x0101000f).setValueAsBoolean(true)
            iconResourceId = 0x7f010001
        }
        val m = Arsc.alone { AndroidManifestBlock.load(bytes.inputStream()) }
        val f = ManifestFacts.read(bytes)!!
        assertEquals(m.packageName, f.packageName)
        assertEquals(m.versionName to m.versionCode, f.versionName to f.versionCode)
        assertEquals(listOf(m.minSdkVersion, m.targetSdkVersion, m.compileSdkVersion), listOf(f.minSdkVersion, f.targetSdkVersion, f.compileSdkVersion))
        assertEquals(m.usesPermissions.toSet(), f.usesPermissions.toSet())
        assertTrue(f.isDebuggable)
        assertEquals(0x7f010001, f.iconResourceId)
        assertNull(ManifestFacts.read(ByteArray(40)))
    }

    @Test(timeout = 10_000) fun `a screen's reads don't wait for a merge that holds the library`() {
        val bytes = manifest(null, 42)
        val held = java.util.concurrent.CountDownLatch(1)
        val end = java.util.concurrent.CountDownLatch(1)
        val job = Thread { Arsc.alone { held.countDown(); end.await() } }.apply { start() }
        held.await()
        assertEquals("com.example.app", ManifestFacts.read(bytes)!!.packageName)
        assertEquals("com.example.app", ManifestHead.read(bytes)!!.packageName)
        assertNull(Arsc.ifFree { 1 })
        end.countDown()
        job.join()
        assertEquals(1, Arsc.ifFree { 1 })
        // And neither the screen's reader nor the bundle's asks for a turn at all.
        for (f in listOf("ApkTools", "BundleReader", "RangedApk")) assertFalse(f, "Arsc.alone" in File("src/main/java/dev/niccc2007/filet/apk/$f.kt").readText())
    }

    @Test fun `the library is never used outside its lock`() {
        val calls = Regex("""AndroidManifestBlock\.load\(|TableBlock\.load\(|ApkModule\.loadApkFile\(|ApkModuleXml(De|En)coder\(|XMLEncodeSource\(""")
        val src = File("src/main/java/dev/niccc2007/filet")
        val users = src.walk().filter { it.extension == "kt" && calls.containsMatchIn(it.readText()) }.toList()
        assertTrue("${users.size}", users.size >= 5)
        for (f in users) {
            // Each call stands inside an Arsc.alone { }, counted by braces from the last one before it.
            val text = f.readText().replace(Regex("(?m)^import .*$|//.*$"), "")
            for (c in calls.findAll(text)) {
                val open = maxOf(text.lastIndexOf("Arsc.alone {", c.range.first), text.lastIndexOf("Arsc.ifFree {", c.range.first))
                val between = if (open < 0) "" else text.substring(open, c.range.first)
                val inside = open >= 0 && between.count { it == '{' } > between.count { it == '}' }
                assertTrue("${f.name}: ${c.value} at ${text.substring(0, c.range.first).count { it == '\n' } + 1}", inside || f.name == "BundleMerge.kt" && "Arsc.alone { join(" in text)
            }
        }
    }
}
