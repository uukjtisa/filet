package dev.niccc2007.filet.webdav

import java.net.InetAddress
import java.net.Socket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Network check's two-way test. See [ReachBack]. */
class ReachBackTest {

    private val token = "00112233445566778899aabbccddeeff"

    @Test fun `a form asks for a high port and a hex token, and nothing else`() {
        assertEquals(ReachBack.Ask(40000, token), ReachBack.parse("port=40000&token=$token"))
        assertEquals(ReachBack.Ask(40000, token), ReachBack.parse(ReachBack.form(40000, token)))
        assertNull("a well-known port is refused", ReachBack.parse("port=22&token=$token"))
        assertNull(ReachBack.parse("port=70000&token=$token"))
        // someone tries to be clever with the token
        assertNull("chosen bytes are refused", ReachBack.parse("port=40000&token=GET%20/"))
        assertNull(ReachBack.parse("port=40000&token=abc"))
        assertNull(ReachBack.parse("token=$token"))
        assertNull(ReachBack.parse(""))
    }

    @Test fun `the gate refuses past its cap and lets go as the window moves`() {
        var now = 0L
        val gate = ReachBack.Gate(max = 2, windowMs = 1_000, clock = { now })
        assertTrue(gate.take())
        assertTrue(gate.take())
        assertFalse(gate.take())
        now = 1_000
        assertTrue(gate.take())
    }

    @Test fun `a dial with the token is the answer, a stranger's knock is not`() {
        ReachBack.Listener().use { l ->
            // Something else knocks first and says the wrong thing; the wait goes on.
            Socket(InetAddress.getLoopbackAddress(), l.port).use { it.getOutputStream().write("hello\n".toByteArray()) }
            assertTrue(ReachBack.dial(InetAddress.getLoopbackAddress(), ReachBack.Ask(l.port, l.token)))
            assertEquals(InetAddress.getLoopbackAddress().hostAddress, l.await(3_000))
        }
    }

    @Test fun `nothing arriving is a plain no`() {
        ReachBack.Listener().use { l -> assertNull(l.await(200)) }
    }
}
