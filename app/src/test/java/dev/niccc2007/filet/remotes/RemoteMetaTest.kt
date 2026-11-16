package dev.niccc2007.filet.remotes

import dev.niccc2007.filet.browser.ListName
import dev.niccc2007.filet.browser.TileName.Step
import dev.niccc2007.filet.vfs.provider.net.NetConnection
import dev.niccc2007.filet.vfs.provider.net.NetProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * A saved share's row and what a test says. Reported 2026-11-16: the file-list rows carried a
 * reachable tag, a Test button and an unencrypted tag on every share, and a long address wrapped
 * the row onto a second line. The row went back to the address and when it was opened.
 */
class RemoteMetaTest {
    private val now = 10_000_000_000L
    private val hour = 3_600_000L

    private fun share(
        protocol: NetProtocol = NetProtocol.SMB,
        tls: Boolean = false,
        lastUsedAt: Long = 0L,
        share: String = "media",
    ) = NetConnection(
        id = "a",
        protocol = protocol,
        label = "PC",
        host = "192.168.1.20",
        port = 445,
        user = "",
        password = "",
        share = share,
        useTls = tls,
        lastUsedAt = lastUsedAt,
    )

    @Test
    fun `the line is the address, and nothing after it when it was never opened`() {
        assertEquals("smb://192.168.1.20/media", RemoteMeta.sub(share(), now))
        assertEquals("ftp://192.168.1.20", RemoteMeta.sub(share(NetProtocol.FTP, share = ""), now))
    }

    @Test
    fun `the open stamp is called opened`() {
        assertEquals(
            "smb://192.168.1.20/media" + RemoteMeta.GAP + "opened 3h ago",
            RemoteMeta.sub(share(lastUsedAt = now - 3 * hour), now),
        )
    }

    @Test
    fun `no tags on the row, plain or tested`() {
        // The unencrypted warning is the connection form's to give, not every row's.
        val plain = RemoteMeta.sub(share(NetProtocol.WEBDAV), now)
        assertFalse(plain.contains("unencrypted") || plain.contains("reachable"))
    }

    @Test
    fun `a test that worked says so by name, or as a count`() {
        val ok = RemoteProbe.WORKING
        assertEquals("NAS is reachable.", RemoteMeta.allWorked(listOf(RemoteMeta.Heard("NAS", ok))))
        assertEquals(
            "NAS is reachable at 10.0.0.4.",
            RemoteMeta.allWorked(listOf(RemoteMeta.Heard("NAS", ok.copy(detail = "at 10.0.0.4")))),
        )
        assertEquals("Both are reachable.", RemoteMeta.allWorked(List(2) { RemoteMeta.Heard("x", ok) }))
        assertEquals("All 3 are reachable.", RemoteMeta.allWorked(List(3) { RemoteMeta.Heard("x", ok) }))
    }

    @Test
    fun `a test that failed is headed by what failed`() {
        val ok = RemoteMeta.Heard("NAS", RemoteProbe.WORKING)
        val no = RemoteMeta.Heard("PC", RemoteProbe.Verdict(false, "refused", "Sign-in turned down"))
        assertEquals("PC: refused", RemoteMeta.failedTitle(listOf(no)))
        assertEquals("1 of 2 did not answer", RemoteMeta.failedTitle(listOf(ok, no)))
        assertEquals("Neither answered", RemoteMeta.failedTitle(listOf(no, no)))
        assertEquals("None of 3 answered", RemoteMeta.failedTitle(listOf(no, no, no)))
    }

    @Test
    fun `each line shrinks to its own floor before it fades`() {
        assertEquals(listOf(Step(12.5f, 1), Step(11.5f, 1), Step(NAME_FLOOR_SP, 1)), ListName.ladder(12.5f, 1, NAME_FLOOR_SP))
        assertEquals(listOf(Step(9.5f, 1), Step(8.5f, 1), Step(SUB_FLOOR_SP, 1)), ListName.ladder(9.5f, 1, SUB_FLOOR_SP))
        // Without one, a line that starts under the list floor could only fade.
        assertEquals(listOf(Step(9.5f, 1)), ListName.ladder(9.5f, 1))
    }

    @Test
    fun `time words`() {
        assertEquals("", agoWords(0L, now))
        assertEquals("", agoWords(now + hour, now))
        assertEquals("just now", agoWords(now - 60_000L, now))
        assertEquals("yesterday", agoWords(now - 30 * hour, now))
    }
}
