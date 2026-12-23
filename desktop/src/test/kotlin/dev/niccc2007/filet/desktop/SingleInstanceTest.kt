package dev.niccc2007.filet.desktop

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SingleInstanceTest {
    private val door = SingleInstance.Door

    @Test
    fun `the door file and a knock read back, and a wrong token is refused`() {
        // knock knock. who's there. port
        assertEquals(51234 to "abc", door.read(door.write(51234, "abc")))
        assertNull(door.read(null))
        assertNull(door.read("x abc"))
        assertNull(door.read("70000 abc"))
        assertEquals(SingleInstance.Ask.SHOW, door.ask(door.knock(SingleInstance.Ask.SHOW, "abc"), "abc"))
        assertEquals(SingleInstance.Ask.QUIT, door.ask("QUIT abc\n", "abc"))
        assertNull(door.ask(door.knock(SingleInstance.Ask.SHOW, "abc"), "abd"))
        assertNull(door.ask("OPEN abc", "abc"))
    }

    @Test
    fun `a second start never runs, and the first hears it`(): Unit = runBlocking {
        val dir = Files.createTempDirectory("instance").toFile()
        val first = SingleInstance.claim(dir, SingleInstance.Ask.SHOW)
        assertNotNull(first)
        try {
            assertNull(SingleInstance.claim(dir, SingleInstance.Ask.SHOW))
            assertEquals(SingleInstance.Ask.SHOW, withTimeout(5_000) { first!!.asks.receive() })
            // A start with the computer asks nothing, and still doesn't run.
            assertNull(SingleInstance.claim(dir, null))
            assertTrue(first!!.asks.tryReceive().isFailure)
        } finally {
            first?.close()
        }
        // Gone: the next start is the one.
        val next = SingleInstance.claim(dir, SingleInstance.Ask.SHOW)
        assertNotNull(next)
        next?.close()
    }

    @Test
    fun `a knock with nobody behind the door gives up`() {
        val dir = Files.createTempDirectory("instance").toFile()
        dir.resolve(SingleInstance.DOOR).writeText(door.write(1, "abc"))
        assertFalse(SingleInstance.knock(dir, SingleInstance.Ask.SHOW, waitMs = 300))
    }
}
