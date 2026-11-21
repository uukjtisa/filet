package dev.niccc2007.filet.nearby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Filets-nearby list as announcements come and go. See [PeerList]. */
class PeerListTest {

    private fun peer(service: String, host: String = "192.168.1.5", seen: Long = 0L, by: FoundBy = FoundBy.MDNS) =
        Peer(
            uuid = service, name = service.removePrefix("Filet-"), model = "", host = host, port = 8080,
            foundBy = by, lastSeen = seen, paired = false,
        )

    @Test
    fun `a lost announcement removes its row, though the row shows the name without the prefix`() {
        val rows = listOf(peer("Filet-Honor Pad"), peer("Filet-NCO-LX1"))
        val left = PeerList.lost(rows, "Filet-Honor Pad")
        assertEquals(listOf("Filet-NCO-LX1"), left.map { it.uuid })
    }

    @Test
    fun `a row typed in by hand is never removed by an announcement or a sweep`() {
        val manual = peer("manual:10.0.0.2:8080", by = FoundBy.MANUAL)
        assertEquals(listOf(manual), PeerList.lost(listOf(manual), manual.uuid))
        assertEquals(listOf(manual), PeerList.sweep(listOf(manual), roundAt = 1_000L))
        assertEquals(listOf(manual), PeerList.fresh(listOf(manual, peer("Filet-A"))))
    }

    @Test
    fun `a fresh scan forgets what an earlier one heard`() {
        assertTrue(PeerList.fresh(listOf(peer("Filet-A"), peer("Filet-B", by = FoundBy.PAIRED))).isEmpty())
    }

    @Test
    fun `a phone looked up at a new address replaces its row instead of adding a second`() {
        val rows = PeerList.found(listOf(peer("Filet-A", host = "192.168.1.5")), peer("Filet-A", host = "192.168.1.9"))
        assertEquals(1, rows.size)
        assertEquals("192.168.1.9", rows.single().host)
    }

    @Test
    fun `rows that did not answer the latest round are swept, rows that did stay`() {
        val rows = listOf(peer("Filet-gone", seen = 500L), peer("Filet-here", seen = 500L))
        val heard = PeerList.heard(rows, "Filet-here", now = 2_000L)
        assertEquals(listOf("Filet-here"), PeerList.sweep(heard, roundAt = 1_000L).map { it.uuid })
    }

    @Test
    fun `listening with Filet closed is on unless turned off`() {
        assertTrue(IncomingSettings().ready)
        assertEquals("nearby.incoming.whileClosed", IncomingStore.KEY_READY)
    }
}
