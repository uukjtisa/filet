package dev.niccc2007.filet.webdav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One row per share, however a responder renamed it. The PC tool's D: share was heard as
 * "N-DESKTOP-D:" and "N-DESKTOP-D: (2)" at one address and port, and the phone listed both.
 */
class HeardShareTest {

    private fun host(name: String, ip: String = "192.168.5.13", port: Int = 8322, device: String = "pc1", share: String = "") =
        DavHost(name = name, host = ip, port = port, basePath = "/a/", scope = "D:", deviceId = device, shareId = share)

    @Test
    fun `a responder's rename is dropped, and only a trailing number in brackets`() {
        assertEquals("N-DESKTOP-D:", DavDiscovery.plainName("N-DESKTOP-D: (2)"))
        assertEquals("N-DESKTOP-D:", DavDiscovery.plainName("N-DESKTOP-D: (12)"))
        assertEquals("Phone (old)", DavDiscovery.plainName("Phone (old)"))
        assertEquals("Phone (2) home", DavDiscovery.plainName("Phone (2) home"))
    }

    @Test
    fun `a renamed duplicate is the same share and folds into one row under its plain name`() {
        val first = host("N-DESKTOP-D:")
        val again = host("N-DESKTOP-D: (2)")
        assertTrue(DavDiscovery.sameShare(first, again))
        val rows = DavDiscovery.merged(DavDiscovery.merged(emptyList(), first), again)
        assertEquals(listOf("N-DESKTOP-D:"), rows.map { it.name })
    }

    @Test
    fun `two shares of one device stay two rows`() {
        val c = host("N-DESKTOP-C:")
        val d = host("N-DESKTOP-D:")
        assertFalse(DavDiscovery.sameShare(c, d))
        assertEquals(2, DavDiscovery.merged(listOf(c), d).size)
    }

    @Test
    fun `share ids decide where both carry one, so two shares with one label stay apart`() {
        val a = host("LGN-Termux", share = "s1")
        val b = host("LGN-Termux (2)", share = "s2")
        assertFalse(DavDiscovery.sameShare(a, b))
        assertTrue(DavDiscovery.sameShare(a, host("LGN-Termux (2)", ip = "192.168.5.99", share = "s1")))
    }

    @Test
    fun `two phones of one model are never folded together`() {
        val mine = host("LGN-LX2-Whole Phone", ip = "192.168.5.24", device = "a")
        val theirs = host("LGN-LX2-Whole Phone (2)", ip = "192.168.5.30", device = "b")
        assertFalse(DavDiscovery.sameShare(mine, theirs))
    }

    @Test
    fun `without device ids the address, port and plain name decide`() {
        val old = host("Tablet", device = "")
        assertTrue(DavDiscovery.sameShare(old, host("Tablet (2)", device = "")))
        assertFalse(DavDiscovery.sameShare(old, host("Tablet (2)", ip = "192.168.5.40", device = "")))
        assertFalse(DavDiscovery.sameShare(old, host("Tablet", port = 5005, device = "")))
    }

    @Test
    fun `the same share at a new address replaces its row`() {
        val rows = DavDiscovery.merged(listOf(host("N-DESKTOP-D:", ip = "192.168.5.22")), host("N-DESKTOP-D:", ip = "192.168.5.13"))
        assertEquals(listOf("192.168.5.13"), rows.map { it.host })
    }
}
