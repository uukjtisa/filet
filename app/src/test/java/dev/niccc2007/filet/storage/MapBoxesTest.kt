package dev.niccc2007.filet.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Disk map's boxes. Every item gets its own box (never an "others"), the boxes tile the area, and a
 * resize stretches them instead of reshuffling them.
 */
class MapBoxesTest {

    private val gb = 1L shl 30
    private val sizes = listOf(18_600L, 14_200, 9_800, 6_100, 4_300, 2_000, 600, 400, 380, 62, 48, 21, 18, 16, 9, 12, 6, 8, 4, 1).map { it * (gb / 1000) }

    @Test fun `every item with bytes gets exactly one box`() {
        val boxes = MapBoxes.squarify(sizes, 360f, 520f)
        assertEquals(sizes.indices.toList(), boxes.map { it.index }.sorted())
    }

    @Test fun `the boxes cover the area with no gap and no overlap`() {
        val boxes = MapBoxes.squarify(sizes, 360f, 520f)
        val area = boxes.sumOf { (it.w * it.h).toDouble() }
        assertEquals(360.0 * 520.0, area, 1.0)
        for (b in boxes) {
            assertTrue(b.x >= -0.01f && b.y >= -0.01f && b.x + b.w <= 360.01f && b.y + b.h <= 520.01f)
        }
        for (i in boxes.indices) for (j in i + 1 until boxes.size) {
            val a = boxes[i]; val b = boxes[j]
            val ox = minOf(a.x + a.w, b.x + b.w) - maxOf(a.x, b.x)
            val oy = minOf(a.y + a.h, b.y + b.h) - maxOf(a.y, b.y)
            assertTrue("boxes ${a.index} and ${b.index} overlap", ox <= 0.01f || oy <= 0.01f)
        }
    }

    @Test fun `a box's area is its share of the bytes`() {
        val boxes = MapBoxes.squarify(sizes, 360f, 520f)
        val total = sizes.sum().toDouble()
        for (b in boxes) assertEquals(sizes[b.index] / total, (b.w * b.h) / (360.0 * 520.0), 1e-3)
    }

    @Test fun `zero bytes get no box, and nothing in gives nothing out`() {
        assertEquals(listOf(0, 2), MapBoxes.squarify(listOf(5L, 0L, 3L), 100f, 100f).map { it.index }.sorted())
        assertTrue(MapBoxes.squarify(emptyList(), 100f, 100f).isEmpty())
        assertTrue(MapBoxes.squarify(listOf(5L), 0f, 100f).isEmpty())
    }

    @Test fun `a resize stretches the boxes and keeps their places`() {
        val full = MapBoxes.stretched(sizes, 360f, 520f, 520f)
        val half = MapBoxes.stretched(sizes, 360f, 250f, 520f)
        val k = 250f / 520f
        for ((a, b) in full.zip(half)) {
            assertEquals(a.index, b.index)
            assertEquals(a.x, b.x, 0.01f)
            assertEquals(a.w, b.w, 0.01f)
            assertTrue(abs(a.y * k - b.y) < 0.01f && abs(a.h * k - b.h) < 0.01f)
        }
    }
}
