package dev.niccc2007.filet.nearby

import dev.niccc2007.filet.nearby.NetAddress.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class LocalReachTest {
    private fun ip(s: String) = InetAddress.getByName(s)
    private fun own(s: String, prefix: Int, kind: Kind) = LocalReach.Own(ip(s), prefix, kind)
    private val wifi = own("192.168.1.20", 24, Kind.WIFI)

    @Test
    fun `a drive on the same Wi-Fi is local, one on another network is not`() {
        assertTrue(LocalReach.isLocal(ip("192.168.1.9"), listOf(wifi)))
        assertFalse(LocalReach.isLocal(ip("192.168.2.9"), listOf(wifi)))
        assertFalse(LocalReach.isLocal(ip("93.184.216.34"), listOf(wifi)))
    }

    @Test
    fun `a hotspot is local with mobile data on`() {
        val both = listOf(own("10.20.30.40", 8, Kind.MOBILE), own("192.168.43.1", 24, Kind.HOTSPOT))
        assertTrue(LocalReach.isLocal(ip("192.168.43.77"), both))
        assertFalse("the carrier's own network", LocalReach.isLocal(ip("10.20.30.41"), both))
    }

    @Test
    fun `a VPN's private address is not local`() {
        assertFalse(LocalReach.isLocal(ip("10.8.0.1"), listOf(wifi, own("10.8.0.2", 24, Kind.OTHER))))
    }

    @Test
    fun `a network's size is read by the bit, and a size of nothing matches nothing`() {
        val half = listOf(own("172.20.10.2", 28, Kind.HOTSPOT))
        assertTrue(LocalReach.isLocal(ip("172.20.10.14"), half))
        assertFalse(LocalReach.isLocal(ip("172.20.10.17"), half))
        assertFalse(LocalReach.isLocal(ip("8.8.8.8"), listOf(own("192.168.1.20", 0, Kind.WIFI))))
    }

    @Test
    fun `a video on a drive over the internet is not read for its picture, tapped or not`() {
        assertFalse(LocalReach.picturesRead(remote = true, local = false))
        assertTrue(LocalReach.picturesRead(remote = true, local = true))
        assertTrue("on this phone", LocalReach.picturesRead(remote = false, local = false))
    }

    @Test
    fun `IPv6 is matched with IPv6 only`() {
        val six = listOf(own("fd00:1::2", 64, Kind.WIFI))
        assertTrue(LocalReach.isLocal(ip("fd00:1::9"), six))
        assertFalse(LocalReach.isLocal(ip("fd00:2::9"), six))
        assertFalse(LocalReach.isLocal(ip("192.168.1.9"), six))
        assertFalse("no connection at all", LocalReach.isLocal(ip("192.168.1.9"), emptyList()))
    }

    @Test
    fun `the address is the one that answered, and unknown when several might`() {
        assertEquals("192.168.1.9", LocalReach.hostOf("home.example.com", listOf("192.168.1.9"), "192.168.1.9"))
        assertEquals("192.168.1.9", LocalReach.hostOf("192.168.1.9", emptyList(), ""))
        assertNull(LocalReach.hostOf("192.168.1.9", listOf("home.example.com"), ""))
        assertEquals("fd00::1", LocalReach.hostOf("[fd00::1]", emptyList(), ""))
    }
}
