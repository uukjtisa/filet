package dev.niccc2007.filet.nearby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Filets-nearby list as announcements come and go. See [PeerList]. */
class PeerListTest {

    private fun peer(
        service: String,
        host: String = "192.168.1.5",
        seen: Long = 0L,
        by: FoundBy = FoundBy.MDNS,
        paired: Boolean = false,
        port: Int = 8080,
    ) = Peer(
        uuid = service, name = service.removePrefix("Filet-"), model = "", host = host, port = port,
        foundBy = if (paired) FoundBy.PAIRED else by, lastSeen = seen, paired = paired,
    )

    @Test
    fun `a phone renamed by mDNS is one row, keeping its paired name`() {
        var rows = PeerList.found(emptyList(), peer("Filet-LGN-LX2", paired = true, seen = 1))
        rows = PeerList.found(rows, peer("Filet-LGN-LX2 (2)", seen = 2))
        rows = PeerList.found(rows, peer("Filet-LGN-LX2 (3)", seen = 3, port = 8791))
        val row = rows.single()
        assertEquals("Filet-LGN-LX2", row.uuid)
        assertEquals("LGN-LX2", row.label)
        assertTrue(row.paired)
        assertEquals(setOf("Filet-LGN-LX2", "Filet-LGN-LX2 (2)", "Filet-LGN-LX2 (3)"), row.heardAs)
        // The newest answer's address and time.
        assertEquals(8791, row.port)
        assertEquals(3L, row.lastSeen)
    }

    @Test
    fun `an unpaired phone heard renamed first keeps the name it sends under`() {
        var rows = PeerList.found(emptyList(), peer("Filet-A (2)"))
        rows = PeerList.found(rows, peer("Filet-A"))
        assertEquals("Filet-A", rows.single().uuid)
        rows = PeerList.found(rows, peer("Filet-A (3)"))
        assertEquals("Filet-A", rows.single().uuid)
    }

    @Test
    fun `two phones of the same model at different addresses stay two rows`() {
        var rows = PeerList.found(emptyList(), peer("Filet-LGN-LX2", host = "192.168.1.5"))
        rows = PeerList.found(rows, peer("Filet-LGN-LX2 (2)", host = "192.168.1.9"))
        assertEquals(2, rows.size)
        // One of them going away leaves the other.
        assertEquals(listOf("192.168.1.5"), PeerList.lost(rows, "Filet-LGN-LX2 (2)").map { it.host })
    }

    @Test
    fun `a folded row leaves only when the last of its names has gone`() {
        var rows = PeerList.found(emptyList(), peer("Filet-A", paired = true))
        rows = PeerList.found(rows, peer("Filet-A (2)"))
        rows = PeerList.lost(rows, "Filet-A")
        assertEquals("Filet-A", rows.single().uuid)
        assertEquals(setOf("Filet-A (2)"), rows.single().heardAs)
        assertTrue(PeerList.lost(rows, "Filet-A (2)").isEmpty())
    }

    @Test
    fun `an answer under any of a row's names keeps it past the sweep`() {
        var rows = PeerList.found(emptyList(), peer("Filet-A", seen = 100))
        rows = PeerList.found(rows, peer("Filet-A (2)", seen = 100))
        rows = PeerList.heard(rows, "Filet-A (2)", now = 5_000)
        assertEquals(1, PeerList.sweep(rows, roundAt = 1_000).size)
    }

    @Test
    fun `only a trailing clash suffix is taken off`() {
        assertEquals("Filet-A", PeerList.plain("Filet-A (12)"))
        assertEquals("Filet-Pixel (Work)", PeerList.plain("Filet-Pixel (Work)"))
        assertEquals("Filet-A (2) b", PeerList.plain("Filet-A (2) b"))
    }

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
