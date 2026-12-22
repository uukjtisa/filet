package dev.niccc2007.filet.desktop.link

import dev.niccc2007.filet.desktop.Share
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Socket

/** The two ends over a real loopback socket. */
class LinkTest {

    private val shares = MutableStateFlow(listOf(Share("D:/Pictures", "Pictures", writable = false)))
    private val watched = MutableStateFlow(false)
    private val core = CoreLink(
        "b1",
        mapOf("shares" to shares),
        mapOf(
            "rename" to { a -> shares.value = shares.value.map { it.copy(name = a[0] as String) }; null },
            "add" to { a -> (a[0] as Int) + (a[1] as Int) },
            "refuse" to { _ -> throw IllegalStateException("That port is taken.") },
        ),
        watched = { watched.value = it },
    ).also { it.open() }

    private fun window(token: String = core.token, build: String = "b1") = WindowLink(core.port, token, build)

    @After fun down() = core.close()

    private fun <T> soon(block: suspend () -> T): T = runBlocking { withTimeout(5_000) { block() } }

    @Test fun `a value arrives as it is, and again when it changes`() = window().use { w ->
        val seen = w.value("shares", emptyList<Share>())
        assertEquals("Pictures", soon { seen.first { it.isNotEmpty() } }.single().name)
        soon { w.call<Unit?>("rename", "Photos") }
        assertEquals("Photos", soon { seen.first { it.single().name == "Photos" } }.single().name)
    }

    @Test fun `a call gives back its answer, and a refusal its reason`() = window().use { w ->
        assertEquals(5, soon { w.call<Int>("add", 2, 3) })
        for ((name, why) in listOf("refuse" to "That port is taken.", "nothing" to "no such call: nothing")) {
            try {
                soon { w.call<Any?>(name) }
                fail(name)
            } catch (e: IOException) {
                assertEquals(why, e.message)
            }
        }
    }

    @Test fun `a wrong token or another build hears nothing`() {
        for (w in listOf(window(token = "0".repeat(48)), window(build = "b2"))) w.use {
            assertFalse(soon { it.up.first { up -> !up } })
            assertTrue(it.value("shares", emptyList<Share>()).value.isEmpty())
        }
        assertFalse(watched.value)
    }

    @Test fun `an object sent before the token is never read`() {
        val bytes = ByteArrayOutputStream().also { Wire.write(DataOutputStream(it), Wire.Call(1, "add", listOf(1, 2))) }
        Socket(InetAddress.getLoopbackAddress(), core.port).use { s ->
            s.soTimeout = 5_000
            s.getOutputStream().apply { write(bytes.toByteArray()); flush() }
            assertEquals("closed without a word", -1, s.getInputStream().read())
        }
    }

    @Test fun `a window that goes is noticed, and the next one is served`() {
        window().use { soon { watched.first { it } } }
        soon { watched.first { !it } }
        window().use { w -> assertEquals(3, soon { w.call<Int>("add", 1, 2) }) }
    }

    @Test fun `the small process ending ends the window's wait`() = window().use { w ->
        soon { watched.first { it } }
        core.close()
        assertFalse(soon { w.up.first { !it } })
        try {
            soon { w.call<Int>("add", 1, 2) }
            fail()
        } catch (e: IOException) {
            // Said, not waited for.
        }
    }

    @Test fun `a class that is not plain data is refused`() {
        val bytes = ByteArrayOutputStream().also { Wire.write(DataOutputStream(it), Wire.Value("x", java.io.File("x"))) }
        try {
            Wire.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
            fail()
        } catch (e: IOException) {
            assertTrue(e is java.io.InvalidClassException)
        }
    }
}
