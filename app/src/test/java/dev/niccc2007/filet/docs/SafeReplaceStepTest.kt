package dev.niccc2007.filet.docs

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A save swaps files by renaming them. None of that is a file being moved, and all of it is known as such. */
class SafeReplaceStepTest {

    private class Folder(private val refuse: (String, String) -> Boolean = { _, _ -> false }) : SiblingStore {
        val files = mutableMapOf("a.docx" to byteArrayOf(1))
        val renames = mutableListOf<Pair<String, String>>()
        override suspend fun exists(name: String) = name in files
        override suspend fun write(name: String, bytes: ByteArray) { files[name] = bytes }
        override suspend fun read(name: String) = files.getValue(name)
        override suspend fun rename(from: String, to: String) {
            if (refuse(from, to)) error("refused")
            renames += from to to
            files[to] = files.remove(from)!!
        }
        override suspend fun delete(name: String) { files.remove(name) }
        override suspend fun writeStream(name: String, write: (java.io.OutputStream) -> Boolean) = error("not here")
        override suspend fun readStream(name: String, read: (java.io.InputStream) -> Unit) = error("not here")
    }

    @Test fun `every rename of a save is a step of it`() = runBlocking {
        val f = Folder()
        SafeReplace.replace(f, "a.docx", byteArrayOf(2)) { }
        assertEquals(2, f.renames.size)
        for ((from, to) in f.renames) assertTrue("$from to $to", SafeReplace.isStep(from, to))
    }

    @Test fun `and so is putting the original back`() = runBlocking {
        val f = Folder { from, _ -> from == SafeReplace.tempName("a.docx") }
        runCatching { SafeReplace.replace(f, "a.docx", byteArrayOf(2)) { } }
        assertEquals(1, f.files.getValue("a.docx")[0].toInt())
        assertEquals(2, f.renames.size)
        for ((from, to) in f.renames) assertTrue("$from to $to", SafeReplace.isStep(from, to))
    }

    @Test fun `a file somebody renamed is not`() {
        assertFalse(SafeReplace.isStep("a.docx", "b.docx"))
        assertFalse(SafeReplace.isStep("a.docx", "a.docx"))
        assertFalse(SafeReplace.isStep("a.docx", SafeReplace.asideName("b.docx")))
    }
}
