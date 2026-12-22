package dev.niccc2007.filet.vfs.provider

import dev.niccc2007.filet.vfs.VfsException
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** An archive gone through front to back, as a comic is. */
class ArchiveSweepTest {
    private val tmp = File(System.getProperty("java.io.tmpdir"), "sweep-" + System.nanoTime()).also { it.mkdirs() }

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun file(name: String) = File(tmp, name).also { f -> javaClass.getResourceAsStream("/rar/$name")!!.use { s -> f.outputStream().use { s.copyTo(it) } } }

    private class Keys(vararg answers: String?) : ArchiveKeys {
        private val left = answers.toMutableList()
        val asked = ArrayList<Boolean>()
        override fun noticed(archive: String) = Unit
        override fun reject(archive: String) = Unit
        override suspend fun passwordFor(archive: String, reason: String, wrong: Boolean): CharArray? { asked += wrong; return left.removeFirstOrNull()?.toCharArray() }
    }

    private suspend fun sizes(p: ArchiveProvider, f: File): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        p.sweep(ArchiveProvider.mount(f.path), "to read it") { name, s, _ -> out[name.substringAfterLast('/')] = s!!.readBytes().size; true }
        return out
    }

    private val want = (1..6).associate { "page$it.txt" to 900 + it * 40 }

    @Test fun `a 7z and a tar, each in one pass`() = runTest {
        val p = ArchiveProvider()
        for (n in listOf("solid.cb7", "plain.cbt")) {
            assertEquals(n, want, sizes(p, file(n)))
            assertEquals(n, want.mapValues { it.value.toLong() }, p.filesIn(ArchiveProvider.mount(File(tmp, n).path)).associate { it.name.substringAfterLast('/') to it.size })
        }
    }

    @Test fun `a locked one asks, asks again after a wrong password, and hands over nothing before it is right`() = runTest {
        val keys = Keys("wrong", "secret")
        assertEquals(want, sizes(ArchiveProvider(keys = keys), file("sealed.cb7")))
        assertEquals(listOf(false, true), keys.asked)
    }

    @Test fun `no password, nothing opened`() = runTest {
        try {
            sizes(ArchiveProvider(keys = Keys(null)), file("sealed.cb7"))
            fail("it was read")
        } catch (e: VfsException.Unsupported) {
            assertTrue(e.message.orEmpty().contains("needs its password"))
        }
    }
}
