package dev.niccc2007.filet.webdav

import java.net.Inet6Address
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which address a resolved announcement is dialled at, and the IPv4 list it carries. */
class DavDiscoveryTest {

    private fun v4(s: String) = InetAddress.getByAddress(s.split('.').map { it.toInt().toByte() }.toByteArray())
    private val bareLinkLocal: InetAddress = Inet6Address.getByAddress(
        null,
        byteArrayOf(0xfe.toByte(), 0x80.toByte(), 0, 0, 0, 0, 0, 0, 0x1c, 0x41, 0xf0.toByte(), 0xf0.toByte(), 0, 0xab.toByte(), 0xc7.toByte(), 0x05),
        -1,
    )
    private val scopedLinkLocal: InetAddress = Inet6Address.getByAddress(
        null,
        byteArrayOf(0xfe.toByte(), 0x80.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
        3,
    )

    @Test fun a_resolver_that_gave_only_fe80_still_yields_the_announced_ipv4() {
        assertEquals("192.168.5.11", DavDiscovery.pickAddress(listOf(bareLinkLocal), listOf("192.168.5.11")))
    }

    @Test fun a_site_local_ipv4_from_the_resolver_wins_as_before() {
        assertEquals("192.168.5.20", DavDiscovery.pickAddress(listOf(bareLinkLocal, v4("192.168.5.20"))))
    }

    @Test fun with_nothing_but_link_local_an_fe80_that_names_its_interface_comes_first() {
        val picked = DavDiscovery.pickAddress(listOf(bareLinkLocal, scopedLinkLocal))!!
        assertTrue(picked, picked.contains('%'))
    }

    @Test fun a_bare_fe80_is_still_a_last_resort_over_nothing() {
        assertTrue(DavDiscovery.pickAddress(listOf(bareLinkLocal))!!.startsWith("fe80"))
        assertNull(DavDiscovery.pickAddress(emptyList()))
    }

    @Test fun the_attribute_carries_ipv4_literals_only_and_reads_back() {
        val attr = DavDiscovery.ipv4Attr(listOf("192.168.5.11", "fe80::1", "pc.local", "10.0.0.2", "192.168.5.11"))
        assertEquals("192.168.5.11,10.0.0.2", attr)
        assertEquals(listOf("192.168.5.11", "10.0.0.2"), DavDiscovery.announcedIpv4(attr))
        assertEquals(emptyList<String>(), DavDiscovery.announcedIpv4(null))
        assertEquals(listOf("10.0.0.2"), DavDiscovery.announcedIpv4("999.1.1.1, 10.0.0.2 ,x"))
    }

    @Test fun an_ipv4_literal_is_told_apart_without_a_lookup() {
        assertTrue(DavDiscovery.isIpv4("192.168.5.11"))
        assertFalse(DavDiscovery.isIpv4("192.168.5"))
        assertFalse(DavDiscovery.isIpv4("256.1.1.1"))
        assertFalse(DavDiscovery.isIpv4("pc.local"))
        assertFalse(DavDiscovery.isIpv4("1.2.3.4.5"))
    }
}
