package dev.niccc2007.filet.desktop

import dev.niccc2007.filet.desktop.ui.NetCheck
import dev.niccc2007.filet.desktop.ui.NetCheck.Profile
import org.junit.Assert.assertEquals
import org.junit.Test

class NetCheckPageTest {
    @Test
    fun `the page for the network that is public`() {
        assertEquals("ms-settings:network-ethernet", NetCheck.pageFor(listOf(Profile("Ethernet 2", 0), Profile("Wi-Fi", 1))))
        assertEquals("ms-settings:network-wifi", NetCheck.pageFor(listOf(Profile("Wi-Fi", 0))))
        assertEquals("ms-settings:network-status", NetCheck.pageFor(listOf(Profile("Ethernet", 0), Profile("Wi-Fi", 0))))
        assertEquals("ms-settings:network-status", NetCheck.pageFor(emptyList()))
    }

    @Test
    fun `read often only for a while after the settings button`() {
        assertEquals(10_000L, NetCheck.nextLookMs(now = 1_000, until = 5_000))
        assertEquals(600_000L, NetCheck.nextLookMs(now = 5_000, until = 5_000))
        assertEquals(600_000L, NetCheck.nextLookMs(now = 1_000, until = 0))
    }
}
