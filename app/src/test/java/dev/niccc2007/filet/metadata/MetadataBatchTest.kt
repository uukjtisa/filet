package dev.niccc2007.filet.metadata

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.LocalProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Several fields in one rewrite, and the safe write a batch goes through. */
class MetadataBatchTest {

    private lateinit var tmp: File
    private lateinit var vfs: Vfs
    private lateinit var store: MetadataStore
    private lateinit var safe: File

    private val audio = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00) + ByteArray(256) { it.toByte() }

    private fun vp(f: File) = VPath.of("local", f.absolutePath.replace(File.separatorChar, '/'))

    @Before
    fun setUp() {
        tmp = File(System.getProperty("java.io.tmpdir"), "filet-batch-" + System.nanoTime()).apply { mkdirs() }
        safe = File(tmp, "safe")
        vfs = Vfs(listOf(LocalProvider(listOf(tmp))))
        store = MetadataStore(vfs)
    }

    @After
    fun tearDown() {
        tmp.deleteRecursively()
    }

    @Test
    fun `several fields go in one rewrite, through the safe write, and leave no copy behind`() = runBlocking {
        val f = File(tmp, "song.mp3").apply { writeBytes(Id3.put(audio, "Title", "05 - R U Mine (Official Video)")!!) }
        val result = store.putAll(
            vp(f),
            mapOf("Title" to "R U Mine?", "Artist" to "Arctic Monkeys", "Album artist" to "Arctic Monkeys", "Track" to "5"),
            SafeCopies(vfs, vp(safe)),
        )
        assertEquals(MetadataStore.Result.Ok, result)
        val read = store.read(vp(f)).toMap()
        assertEquals("R U Mine?", read["Title"])
        assertEquals("Arctic Monkeys", read["Artist"])
        assertEquals("Arctic Monkeys", read["Album artist"])
        assertEquals("5", read["Track"])
        // The audio itself is the same bytes.
        val out = f.readBytes()
        assertArrayEquals(audio, out.copyOfRange(Id3.audioStart(out), out.size))
        assertEquals(0, SafeCopies(vfs, vp(safe)).count())
    }

    @Test
    fun `a field the format has no slot for refuses the whole file`() = runBlocking {
        val before = Id3.put(audio, "Title", "x")!!
        val f = File(tmp, "song.mp3").apply { writeBytes(before) }
        val result = store.putAll(vp(f), mapOf("Title" to "y", "Composer" to "z"), SafeCopies(vfs, vp(safe)))
        assertTrue(result.toString(), result is MetadataStore.Result.Refused)
        assertArrayEquals(before, f.readBytes())
    }

    @Test
    fun `what is already there is unchanged and not written`() = runBlocking {
        val f = File(tmp, "song.mp3").apply { writeBytes(Id3.put(audio, "Title", "same")!!) }
        assertEquals(MetadataStore.Result.Unchanged, store.putAll(vp(f), mapOf("Title" to "same"), SafeCopies(vfs, vp(safe))))
        assertEquals(MetadataStore.Result.Unchanged, store.putAll(vp(f), emptyMap(), SafeCopies(vfs, vp(safe))))
    }

    @Test
    fun `an original still held after a cut-short write is put back`() = runBlocking {
        val original = Id3.put(audio, "Title", "original")!!
        val f = File(tmp, "song.mp3").apply { writeBytes(original) }
        val copies = SafeCopies(vfs, vp(safe))
        copies.hold(vp(f), original)
        // The write that was cut short.
        f.writeBytes(original.copyOf(10))
        assertEquals(listOf(vp(f)), copies.recover())
        assertArrayEquals(original, f.readBytes())
        assertEquals(0, copies.count())
    }

    @Test
    fun `a copy made only halfway is never written anywhere`() = runBlocking {
        safe.mkdirs()
        File(safe, "1-2.bin").writeBytes(byteArrayOf(1, 2, 3))
        val f = File(tmp, "song.mp3").apply { writeBytes(audio) }
        assertEquals(emptyList<VPath>(), SafeCopies(vfs, vp(safe)).recover())
        assertArrayEquals(audio, f.readBytes())
        assertEquals(0, safe.listFiles()!!.size)
    }
}
