package dev.niccc2007.filet.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where the address in use came from, and so whether "Let Filet choose" can do anything. */
class AddressHowTest {
    private val wifi = HostAddress("192.168.1.5", 24, "Wi-Fi")
    private val vbox = HostAddress("192.168.56.1", 24, "Ethernet 2")
    private val vpn = HostAddress("10.8.0.2", 24, "VPN")

    @Test
    fun `one address is the only one, chosen or not`() {
        assertEquals(AddressHow.ONLY, LanAddress.how(listOf(wifi), emptyList(), null))
        assertEquals(AddressHow.ONLY, LanAddress.how(listOf(wifi), emptyList(), "192.168.1.5"))
        assertEquals(AddressHow.NOTHING, LanAddress.how(emptyList(), emptyList(), null))
    }

    @Test
    fun `the one on the devices' network wins, even over a hand pick, as choose does`() {
        val peers = listOf("192.168.1.20")
        assertEquals(AddressHow.NEAR, LanAddress.how(listOf(wifi, vbox), peers, null))
        assertEquals(AddressHow.NEAR, LanAddress.how(listOf(wifi, vbox), peers, "192.168.56.1"))
        assertEquals(wifi, LanAddress.choose(listOf(wifi, vbox), peers, "192.168.56.1"))
    }

    @Test
    fun `a hand pick is the one case Let Filet choose changes something`() {
        assertEquals(AddressHow.HAND, LanAddress.how(listOf(wifi, vbox, vpn), emptyList(), "10.8.0.2"))
        assertEquals(vpn, LanAddress.choose(listOf(wifi, vbox, vpn), emptyList(), "10.8.0.2"))
        // Cleared: several and no evidence, which is what the list to pick from is for.
        assertEquals(AddressHow.UNKNOWN, LanAddress.how(listOf(wifi, vbox, vpn), emptyList(), null))
        assertNull(LanAddress.choose(listOf(wifi, vbox, vpn), emptyList(), null))
    }

    @Test
    fun `a pick of an address this PC no longer holds is no pick`() {
        assertEquals(AddressHow.UNKNOWN, LanAddress.how(listOf(wifi, vbox), emptyList(), "172.16.0.9"))
    }

    @Test
    fun `the row says where it came from`() {
        assertEquals("the only one", LanAddress.howWords(AddressHow.ONLY))
        assertEquals("on the same network as your devices", LanAddress.howWords(AddressHow.NEAR))
        assertEquals("picked by you", LanAddress.howWords(AddressHow.HAND))
        assertNull(LanAddress.howWords(AddressHow.UNKNOWN))
    }
}
