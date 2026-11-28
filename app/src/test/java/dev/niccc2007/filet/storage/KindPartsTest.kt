package dev.niccc2007.filet.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A Locker's Disk map bar (hub 2da5c2e8bb427938): what it holds by type, nothing of a drive. */
class KindPartsTest {

    @Test
    fun `the largest three kinds are named and the rest is one part, adding up to the whole`() {
        val p = KindParts.of(
            listOf(
                SizeKind.AUDIO to 10L, SizeKind.PICTURES to 600L, SizeKind.VIDEOS to 494L,
                SizeKind.DOCUMENTS to 90L, SizeKind.OTHER to 70L,
            ),
        )!!
        assertEquals(listOf(SizeKind.PICTURES, SizeKind.VIDEOS, SizeKind.DOCUMENTS), p.named.map { it.first })
        assertEquals(80L, p.rest)
        assertEquals(1264L, p.total)
        assertEquals(p.total, p.named.sumOf { it.second } + p.rest)
    }

    @Test
    fun `Everything else is never named, however large`() {
        val p = KindParts.of(listOf(SizeKind.OTHER to 900L, SizeKind.PICTURES to 100L))!!
        assertEquals(listOf(SizeKind.PICTURES), p.named.map { it.first })
        assertEquals(900L, p.rest)
    }

    @Test
    fun `an empty folder has no bar`() {
        assertNull(KindParts.of(emptyList()))
        assertNull(KindParts.of(listOf(SizeKind.PICTURES to 0L)))
    }
}
