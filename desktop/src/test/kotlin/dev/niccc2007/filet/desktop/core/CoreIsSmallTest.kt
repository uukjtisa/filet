package dev.niccc2007.filet.desktop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream

/**
 * The process that is always there must never load the window's toolkit: it is what the window costs,
 * and one careless import brings all of it back. Every class of the tool's that [Core] can reach is
 * read, and none may name Compose or Skia.
 */
class CoreIsSmallTest {

    private val heavy = listOf("androidx/compose/", "org/jetbrains/skia/", "org/jetbrains/skiko/")
    private val ours = "dev/niccc2007/filet/"

    @Test fun `nothing the core reaches names the window's toolkit`() {
        val from = HashMap<String, String?>()
        val todo = ArrayDeque(listOf("${ours}desktop/core/Core"))
        from[todo.first()] = null
        val found = ArrayList<String>()
        while (todo.isNotEmpty()) {
            val name = todo.removeFirst()
            for (c in namedBy(name)) {
                if (heavy.any(c::startsWith)) found += "$name names $c, reached from ${from[name]}"
                else if (c.startsWith(ours) && c !in from) { from[c] = name; todo += c }
            }
        }
        assertEquals(emptyList<String>(), found.distinct().take(5))
        assertTrue("it read the tool, not an empty path: ${from.size}", from.size > 100)
    }

    @Test fun `the check sees the toolkit where it is used`() {
        assertTrue(namedBy("${ours}desktop/window/DashboardKt").any { c -> heavy.any(c::startsWith) })
    }

    /** The classes a class file's constant pool names. */
    private fun namedBy(name: String): Set<String> {
        val raw = javaClass.classLoader.getResourceAsStream("$name.class") ?: return emptySet()
        DataInputStream(raw.buffered()).use { d ->
            d.readInt(); d.readUnsignedShort(); d.readUnsignedShort()
            val n = d.readUnsignedShort()
            val text = arrayOfNulls<String>(n)
            val classes = ArrayList<Int>()
            var i = 1
            while (i < n) {
                when (d.readUnsignedByte()) {
                    1 -> text[i] = d.readUTF()
                    3, 4, 9, 10, 11, 12, 17, 18 -> d.readInt()
                    5, 6 -> { d.readLong(); i++ }
                    7 -> classes += d.readUnsignedShort()
                    8, 16, 19, 20 -> d.readUnsignedShort()
                    15 -> { d.readUnsignedByte(); d.readUnsignedShort() }
                }
                i++
            }
            return classes.mapNotNull { text[it]?.trimStart('[')?.removePrefix("L")?.removeSuffix(";") }.toSet()
        }
    }
}
