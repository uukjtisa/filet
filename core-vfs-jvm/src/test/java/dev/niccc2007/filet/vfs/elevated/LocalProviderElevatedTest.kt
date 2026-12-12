package dev.niccc2007.filet.vfs.elevated

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.VfsException
import dev.niccc2007.filet.vfs.provider.LocalProvider
import java.io.ByteArrayInputStream
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalProviderElevatedTest {
    private class Fake(var up: Boolean = true) : PrivilegedFs {
        val asked = ArrayList<String>()
        val written = ByteArrayOutputStream()
        override fun running() = up
        override fun list(path: String): List<PrivilegedFs.Entry>? {
            asked += "list $path"
            return listOf(PrivilegedFs.Entry("com.spotify.music", true, -1, 1), PrivilegedFs.Entry("notes.txt", false, 5, 2))
        }
        override fun stat(path: String) = PrivilegedFs.Entry(path.substringAfterLast('/'), false, 5, 2).also { asked += "stat $path" }
        override fun openRead(path: String, offset: Long): InputStream = ByteArrayInputStream("hello".toByteArray().drop(offset.toInt()).toByteArray()).also { asked += "read $path" }
        override fun openWrite(path: String, append: Boolean): OutputStream = written.also { asked += "write $path" }
        override fun mkdirs(path: String) { asked += "mkdirs $path" }
        override fun delete(path: String, recursive: Boolean) {
            if (path.endsWith("missing")) throw PrivilegedFs.Refused(PrivilegedFs.Refused.Kind.NOT_FOUND, path)
            asked += "delete $path $recursive"
        }
        override fun rename(from: String, to: String) { asked += "rename $from $to" }
    }

    private val data = "/storage/emulated/0/Android/data"
    private fun p(s: String) = VPath.of("local", s)

    @Test
    fun `a closed folder lists through the service while it runs`() = runBlocking {
        val fake = Fake()
        val local = LocalProvider(emptyList(), privileged = { fake }, own = "dev.niccc2007.filet")
        val rows = local.list(p(data))
        assertEquals(listOf("$data/com.spotify.music", "$data/notes.txt"), rows.map { it.path.path })
        assertTrue(rows[0].isDir)
        assertEquals("hello".substring(1), local.readRange(p("$data/notes.txt"), 1, 5).toString(Charsets.UTF_8))
        local.delete(p("$data/x"), recursive = true)
        assertTrue("delete $data/x true" in fake.asked)
    }

    @Test
    fun `a refusal reads as the provider's own error`() = runBlocking {
        val local = LocalProvider(emptyList(), privileged = { Fake() })
        try {
            local.delete(p("$data/missing"), recursive = false)
            throw AssertionError("expected NotFound")
        } catch (e: VfsException.NotFound) {
            Unit
        }
    }

    @Test
    fun `a closed folder has no plain path, Filet's own folder there does`() {
        val local = LocalProvider(emptyList(), privileged = { Fake() }, own = "dev.niccc2007.filet")
        assertNull(local.osPath(p("$data/com.spotify.music/a.txt")))
        assertEquals("$data/dev.niccc2007.filet/a.txt", local.osPath(p("$data/dev.niccc2007.filet/a.txt")))
        assertEquals("/storage/emulated/0/Download/a.txt", local.osPath(p("/storage/emulated/0/Download/a.txt")))
    }

    @Test
    fun `a service that is not running is not asked`() = runBlocking {
        val fake = Fake(up = false)
        val local = LocalProvider(emptyList(), privileged = { fake })
        runCatching { local.list(p(data)) }
        assertTrue(fake.asked.isEmpty())
    }

    @Test
    fun `a folder Filet can't see is listed by the service, anywhere, not only in Android data`() = runBlocking {
        val fake = Fake()
        val local = LocalProvider(emptyList(), privileged = { fake })
        val rows = local.list(p("/data/local/tmp/nowhere-filet-can-see"))
        assertEquals(2, rows.size)
        assertTrue(fake.asked.any { it.startsWith("list /data/local/tmp") })
    }

    @Test
    fun `a file missing from a folder Filet can read is not asked of the service`() = runBlocking {
        val fake = Fake()
        val dir = java.nio.file.Files.createTempDirectory("filet-reach").toFile()
        try {
            val local = LocalProvider(emptyList(), privileged = { fake })
            assertNull(local.stat(VPath.of("local", File(dir, "missing.txt").path.replace('\\', '/'))))
            assertTrue(fake.asked.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
