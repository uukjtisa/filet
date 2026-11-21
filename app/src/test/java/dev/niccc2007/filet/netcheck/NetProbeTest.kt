package dev.niccc2007.filet.netcheck

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Reading a typed address for "Try an address". See [NetProbe.parse]. */
class NetProbeTest {
    @Test fun `host and port, or the default port`() {
        assertEquals("192.168.5.40" to 8325, NetProbe.parse(" 192.168.5.40:8325 ", 8321))
        assertEquals("192.168.5.40" to 8321, NetProbe.parse("192.168.5.40", 8321))
        assertEquals("pc.local" to 445, NetProbe.parse("pc.local:445", 8321))
    }

    @Test fun `an IPv6 address in brackets, with or without a port`() {
        assertEquals("fe80::1%wlan0" to 8321, NetProbe.parse("[fe80::1%wlan0]:8321", 80))
        assertEquals("fe80::1%wlan0" to 80, NetProbe.parse("[fe80::1%wlan0]", 80))
        assertEquals("fe80::1" to 80, NetProbe.parse("fe80::1", 80))
    }

    @Test fun `nonsense is refused`() {
        assertNull(NetProbe.parse("", 80))
        assertNull(NetProbe.parse("host:port", 80))
        assertNull(NetProbe.parse("host:70000", 80))
        assertNull(NetProbe.parse("two words:80", 80))
        assertNull(NetProbe.parse("[]:80", 80))
    }
}
