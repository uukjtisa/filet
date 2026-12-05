package dev.niccc2007.filet.storage

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapBasketTest {
    private fun item(p: String, bytes: Long, dir: Boolean = false) =
        BasketItem(VPath.of("local", p), p.substringAfterLast('/'), bytes, dir, SizeKind.OTHER, if (dir) 3 else 1)

    @Test fun `a folder takes the place of what was in the basket from inside it`() {
        val (out, n) = MapBasket.merged(listOf(item("/s/Movies/a.mkv", 5)), listOf(item("/s/Movies", 9, dir = true)))
        assertEquals(1, n)
        assertEquals(listOf("/s/Movies"), out.map { it.path.path })
        assertEquals(9L, MapBasket.total(out))
    }

    @Test fun `a file inside a folder already in the basket is not added twice`() {
        val (out, n) = MapBasket.merged(listOf(item("/s/Movies", 9, dir = true)), listOf(item("/s/Movies/a.mkv", 5)))
        assertEquals(0, n)
        assertEquals(9L, MapBasket.total(out))
    }

    @Test fun `the same item twice is one item, and a neighbour with a longer name is not inside`() {
        val (out, n) = MapBasket.merged(listOf(item("/s/Movies", 9, dir = true)), listOf(item("/s/Movies", 9, dir = true), item("/s/Movies2", 4, dir = true)))
        assertEquals(1, n)
        assertEquals(listOf("/s/Movies2", "/s/Movies"), out.map { it.path.path })
    }

    @Test fun `what went from the drive goes from the basket`() {
        val b = MapBasket()
        b.add(listOf(item("/s/a.zip", 2), item("/s/Old", 7, dir = true)))
        assertTrue(b.has(VPath.of("local", "/s/Old/x.bin")))
        b.gone(listOf(VPath.of("local", "/s/Old")))
        assertFalse(b.has(VPath.of("local", "/s/Old")))
        assertEquals(1, b.items.value.size)
    }
}
