package dev.niccc2007.filet.netcheck

import dev.niccc2007.filet.netcheck.NetVerdict.Fix
import dev.niccc2007.filet.netcheck.NetVerdict.Level
import dev.niccc2007.filet.netcheck.NetVerdict.Who
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Network check concludes. See [NetVerdict]. */
class NetVerdictTest {

    private val healthy = NetVerdict.Inputs(
        ipv4 = "192.168.5.21", localNetworkAllowed = true, vpn = false,
        closedTick = true, batteryFree = true, bootStart = true, makerGate = null, startedThisBoot = null,
        isolationSuspected = false,
        heard = listOf(NetVerdict.Heard("N-DESKTOP", "192.168.5.11", 8322, answered = true, ms = 42, reachesBack = true)),
        saved = emptyList(),
    )

    @Test fun `a healthy network says so, and only when something answered`() {
        val f = NetVerdict.of(healthy)
        assertEquals(listOf(Level.GOOD), f.map { it.level })
        assertEquals("Nothing wrong found", NetVerdict.headline(f))
        assertTrue(NetVerdict.of(healthy.copy(heard = emptyList())).isEmpty())
    }

    @Test fun `no network is the only finding, because nothing else can be judged`() {
        val f = NetVerdict.of(healthy.copy(ipv4 = null, vpn = true, closedTick = false))
        assertEquals(1, f.size)
        assertEquals(Fix.OPEN_WIFI, f[0].fix)
    }

    @Test fun `a stale saved address is Filet's, and its fix carries the remote and the new address`() {
        val f = NetVerdict.of(healthy.copy(saved = listOf(
            NetVerdict.Saved("c1", "N-DESKTOP Documents", listOf("192.168.5.22"), answered = false, heardAt = "192.168.5.11"),
        )))
        val stale = f.single { it.fix == Fix.USE_ADDRESS }
        assertEquals(Who.FILET, stale.who)
        assertEquals("c1\n192.168.5.11", stale.arg)
        assertTrue(stale.text.contains("192.168.5.22"))
        assertEquals("1 problem, fixable here", NetVerdict.headline(f))
    }

    @Test fun `a saved remote whose device isn't heard is the device's, with no fix`() {
        val f = NetVerdict.of(healthy.copy(saved = listOf(
            NetVerdict.Saved("c2", "Tab", listOf("192.168.5.40"), answered = false),
        )))
        val gone = f.single { it.subject == "Tab" }
        assertEquals(Who.DEVICE, gone.who)
        assertEquals(Fix.NONE, gone.fix)
    }

    @Test fun `one-way reach is the network's`() {
        val f = NetVerdict.of(healthy.copy(heard = listOf(
            NetVerdict.Heard("Pixel", "192.168.5.30", 8321, answered = true, reachesBack = false),
        )))
        assertEquals(Who.NETWORK, f.single().who)
        assertEquals(Level.BAD, f.single().level)
    }

    @Test fun `staying visible names the first cause only, in the order the listener depends on`() {
        assertEquals(Fix.OPEN_CLOSED_SETTING, NetVerdict.of(healthy.copy(closedTick = false, batteryFree = false)).first().fix)
        assertEquals(Fix.OPEN_BATTERY, NetVerdict.of(healthy.copy(batteryFree = false)).first().fix)
        val blocked = NetVerdict.of(healthy.copy(makerGate = "Huawei", startedThisBoot = false)).first()
        assertEquals(Fix.OPEN_AUTOSTART, blocked.fix)
        assertTrue(blocked.text.startsWith("Huawei"))
        // Not known yet (no restart since it was turned on): nothing is claimed.
        assertTrue(NetVerdict.of(healthy.copy(makerGate = "Huawei", startedThisBoot = null)).none { it.fix == Fix.OPEN_AUTOSTART })
    }

    @Test fun `the headline counts what this page can fix`() {
        val f = NetVerdict.of(healthy.copy(
            vpn = true,
            saved = listOf(NetVerdict.Saved("c1", "PC", listOf("10.0.0.2"), answered = false, heardAt = "10.0.0.3")),
        ))
        assertEquals("2 problems, 1 fixable here", NetVerdict.headline(f))
    }
}
