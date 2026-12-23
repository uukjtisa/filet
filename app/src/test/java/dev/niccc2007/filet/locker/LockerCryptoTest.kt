package dev.niccc2007.filet.locker

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.random.Random

/** The Locker's file format: what goes in comes out, and nothing else does. */
class LockerCryptoTest {

    private val key = ByteArray(32) { it.toByte() }
    private val chunk = 16

    private fun sealed(plain: ByteArray, k: ByteArray = key): ByteArray =
        ByteArrayOutputStream().also { LockerCrypto.encrypt(k, ByteArrayInputStream(plain), it, chunk) }.toByteArray()

    private fun opened(file: ByteArray, k: ByteArray = key): ByteArray =
        LockerCrypto.decrypting(k, ByteArrayInputStream(file)).readBytes()

    private fun data(n: Int) = Random(n).nextBytes(n)

    @Test fun `every size round trips, the chunk edges included`() {
        for (n in listOf(0, 1, chunk - 1, chunk, chunk + 1, 2 * chunk, 3 * chunk + 5)) {
            val plain = data(n)
            val file = sealed(plain)
            assertArrayEquals("size $n", plain, opened(file))
            assertEquals("size $n", n.toLong(), LockerCrypto.plainSize(file.size.toLong(), chunk))
        }
    }

    @Test fun `the writer pushed a byte at a time makes the same plain bytes`() {
        val plain = data(3 * chunk + 2)
        val out = ByteArrayOutputStream()
        LockerCrypto.encrypting(key, out, chunk).use { w -> plain.forEach { w.write(it.toInt()) } }
        assertArrayEquals(plain, opened(out.toByteArray()))
    }

    @Test fun `a wrong key never opens`() {
        assertFails { opened(sealed(data(40)), ByteArray(32) { 9 }) }
    }

    @Test fun `one changed byte anywhere fails the read rather than returning wrong bytes`() {
        val file = sealed(data(3 * chunk + 5))
        // chop it everywhere and see if it notices
        for (i in listOf(LockerCrypto.HEADER - 1, LockerCrypto.HEADER + 3, file.size - 1)) {
            val bad = file.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            assertFails { opened(bad) }
        }
    }

    @Test fun `a file cut short at a chunk boundary is refused`() {
        val file = sealed(data(3 * chunk))
        val one = LockerCrypto.HEADER + chunk + 16
        assertFails { opened(file.copyOf(one)) }
        assertFails { opened(file.copyOf(one * 2 - LockerCrypto.HEADER)) }
    }

    @Test fun `two chunks swapped are refused`() {
        val file = sealed(data(3 * chunk))
        val size = chunk + 16
        val a = LockerCrypto.HEADER
        val swapped = file.copyOf()
        System.arraycopy(file, a, swapped, a + size, size)
        System.arraycopy(file, a + size, swapped, a, size)
        assertFails { opened(swapped) }
    }

    @Test fun `a chunk from another file is refused`() {
        val plain = data(2 * chunk)
        val one = sealed(plain)
        val two = sealed(plain)
        val mixed = one.copyOf()
        System.arraycopy(two, LockerCrypto.HEADER, mixed, LockerCrypto.HEADER, chunk + 16)
        assertFails { opened(mixed) }
    }

    @Test fun `a read from any offset gives the bytes from there on`() {
        val plain = data(5 * chunk + 3)
        val file = sealed(plain)
        for (at in listOf(0, 1, chunk - 1, chunk, chunk + 7, 4 * chunk, plain.size - 1)) {
            val got = LockerCrypto.decryptingAt(key, ByteArrayInputStream(file), at.toLong()).readBytes()
            assertArrayEquals("offset $at", plain.copyOfRange(at, plain.size), got)
        }
    }

    @Test fun `small things seal and open, and refuse the wrong key or binding`() {
        val s = LockerCrypto.seal(key, "index".toByteArray(), aad = "a".toByteArray())
        assertArrayEquals("index".toByteArray(), LockerCrypto.open(key, s, aad = "a".toByteArray()))
        assertNull(LockerCrypto.open(ByteArray(32), s, aad = "a".toByteArray()))
        assertNull(LockerCrypto.open(key, s, aad = "b".toByteArray()))
    }

    @Test fun `the password key is the same for the same password and salt, different otherwise`() {
        val salt = ByteArray(16) { 1 }
        val a = LockerCrypto.derive("pass".toCharArray(), salt, rounds = 1000)
        assertArrayEquals(a, LockerCrypto.derive("pass".toCharArray(), salt, rounds = 1000))
        assertNotNull(a)
        assertEquals(32, a.size)
        assert(!a.contentEquals(LockerCrypto.derive("pass!".toCharArray(), salt, rounds = 1000)))
        assert(!a.contentEquals(LockerCrypto.derive("pass".toCharArray(), ByteArray(16), rounds = 1000)))
    }

    private fun assertFails(block: () -> Unit) {
        try {
            block()
        } catch (_: IOException) {
            return
        }
        fail("read succeeded")
    }

    // ── one key per file (FLK2) ───────────────────────────────────────────────────────────

    private fun hex(h: String) = ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test fun `hkdf matches the standard's first test case`() {
        // RFC 5869, appendix A.1.
        val okm = LockerCrypto.hkdf(
            ikm = hex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"),
            salt = hex("000102030405060708090a0b0c"),
            info = hex("f0f1f2f3f4f5f6f7f8f9"),
            length = 42,
        )
        assertArrayEquals(hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"), okm)
    }

    private fun seal2(k: ByteArray, plain: ByteArray, id: String, chunk: Int = 100): ByteArray =
        ByteArrayOutputStream().also { LockerCrypto.encrypt(k, ByteArrayInputStream(plain), it, chunk, id) }.toByteArray()

    @Test fun `a file sealed under its own key reads back, from the start and from any offset`() {
        val k = LockerCrypto.newKey()
        val plain = Random(11).nextBytes(1050)
        val file = seal2(k, plain, "aa11")
        assertEquals('2'.code.toByte(), file[3])
        assertArrayEquals(plain, LockerCrypto.decrypting(k, ByteArrayInputStream(file), "aa11").readBytes())
        for (at in listOf(0, 99, 100, 101, 777, 1049, 1050)) {
            val got = LockerCrypto.decryptingAt(k, ByteArrayInputStream(file), at.toLong(), "aa11").readBytes()
            assertArrayEquals("from $at", plain.copyOfRange(at, plain.size), got)
        }
        assertEquals(1050L, LockerCrypto.plainSize(file.size.toLong(), 100))
    }

    @Test fun `a file read under another file's id is refused, so two swapped on disk cannot pass as each other`() {
        val k = LockerCrypto.newKey()
        val file = seal2(k, ByteArray(300) { 7 }, "aa11")
        assertTrue(runCatching { LockerCrypto.decrypting(k, ByteArrayInputStream(file), "bb22").readBytes() }.isFailure)
        assertTrue(runCatching { LockerCrypto.decrypting(k, ByteArrayInputStream(file)).readBytes() }.isFailure)
    }

    @Test fun `a file sealed the first way still opens, whatever id it is asked with`() {
        val k = LockerCrypto.newKey()
        val plain = Random(12).nextBytes(500)
        val file = ByteArrayOutputStream().also { LockerCrypto.encrypt(k, ByteArrayInputStream(plain), it, 100) }.toByteArray()
        assertEquals('1'.code.toByte(), file[3])
        assertArrayEquals(plain, LockerCrypto.decrypting(k, ByteArrayInputStream(file), "cc33").readBytes())
    }

    @Test fun `each file's key is its own`() {
        val k = LockerCrypto.newKey()
        assertFalse(LockerCrypto.fileKey(k, "a").contentEquals(LockerCrypto.fileKey(k, "b")))
        assertArrayEquals(LockerCrypto.fileKey(k, "a"), LockerCrypto.fileKey(k, "a"))
        assertFalse(LockerCrypto.fileKey(k, "a").contentEquals(k))
    }

    // ── reading any range ──

    private fun reader(file: ByteArray, k: ByteArray, id: String?): LockerCrypto.SealedReader {
        val f = java.io.File.createTempFile("sealed", ".bin").apply { deleteOnExit(); writeBytes(file) }
        return LockerCrypto.SealedReader(k, LockerCrypto.ChannelSource(java.io.RandomAccessFile(f, "r").channel), id, keep = 2)
    }

    @Test fun `any range reads back, across chunk edges and at the end, in both formats`() {
        val k = LockerCrypto.newKey()
        for (size in listOf(0, 1, 99, 100, 101, 200, 1050)) {
            val plain = Random(size).nextBytes(size)
            for ((label, file, id) in listOf(
                Triple("FLK1", ByteArrayOutputStream().also { LockerCrypto.encrypt(k, ByteArrayInputStream(plain), it, 100) }.toByteArray(), null),
                Triple("FLK2", seal2(k, plain, "dd44"), "dd44"),
            )) {
                reader(file, k, id).use { r ->
                    assertEquals("$label $size", size.toLong(), r.size)
                    for ((at, len) in listOf(0 to size, 0 to 1, 95 to 10, 100 to 100, 150 to 1000, size - 1 to 5)) {
                        if (at < 0) continue
                        val buf = ByteArray(maxOf(len, 0))
                        val n = r.read(at.toLong(), buf, 0, buf.size)
                        if (at >= size) {
                            assertEquals(-1, n)
                        } else {
                            val want = plain.copyOfRange(at, minOf(size, at + len))
                            assertArrayEquals("$label $size @$at+$len", want, buf.copyOf(maxOf(n, 0)))
                        }
                    }
                }
            }
        }
    }

    @Test fun `a changed byte or the wrong id fails the read of that range`() {
        val k = LockerCrypto.newKey()
        val file = seal2(k, Random(5).nextBytes(500), "ee55")
        file[LockerCrypto.HEADER + 150] = (file[LockerCrypto.HEADER + 150].toInt() xor 1).toByte()
        reader(file, k, "ee55").use { r ->
            assertEquals(50, r.read(0, ByteArray(50), 0, 50))
            assertTrue(runCatching { r.read(120, ByteArray(10), 0, 10) }.isFailure)
        }
        assertTrue(runCatching { reader(seal2(k, ByteArray(10), "ee55"), k, "ff66").use { it.read(0, ByteArray(5), 0, 5) } }.isFailure)
    }
}
