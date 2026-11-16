package dev.niccc2007.filet.remotes

import dev.niccc2007.filet.browser.ListName
import dev.niccc2007.filet.browser.TileName.Step
import dev.niccc2007.filet.vfs.provider.net.NetConnection
import dev.niccc2007.filet.vfs.provider.net.NetProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * A saved share's row: its line, and the tag at its side. Each line keeps to one line, shrinking to
 * a floor and then fading, so a long name or address never pushes the list about.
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
    fun `when it was opened follows the address`() {
        assertEquals(
            "smb://192.168.1.20/media" + RemoteMeta.GAP + "3h ago",
            RemoteMeta.sub(share(lastUsedAt = now - 3 * hour), now),
        )
    }

    @Test
    fun `untested, the tag says only what the form makes certain`() {
        assertEquals(RemoteMeta.Tag("plain HTTP", RemoteMeta.Tone.RUNNING), RemoteMeta.tag(share(NetProtocol.WEBDAV), null, false))
        assertEquals(RemoteMeta.Tag("plain FTP", RemoteMeta.Tone.RUNNING), RemoteMeta.tag(share(NetProtocol.FTP), null, false))
        assertEquals(RemoteMeta.Tag("WEBDAV", RemoteMeta.Tone.PLAIN), RemoteMeta.tag(share(NetProtocol.WEBDAV, tls = true), null, false))
        assertEquals(RemoteMeta.Tag("SMB", RemoteMeta.Tone.PLAIN), RemoteMeta.tag(share(), null, false))
    }

    @Test
    fun `after a test the tag is what the dial returned`() {
        val ok = RemoteProbe.Verdict(ok = true, label = "reachable", detail = "at 10.0.0.4")
        val no = RemoteProbe.Verdict(ok = false, label = "refused", detail = "")
        assertEquals(RemoteMeta.Tag("reachable", RemoteMeta.Tone.GOOD), RemoteMeta.tag(share(NetProtocol.WEBDAV), ok, false))
        assertEquals(RemoteMeta.Tag("refused", RemoteMeta.Tone.BAD), RemoteMeta.tag(share(NetProtocol.WEBDAV), no, false))
        // Dialling wins over an old answer: the old one is about to be replaced.
        assertEquals(RemoteMeta.Tag("dialling", RemoteMeta.Tone.RUNNING), RemoteMeta.tag(share(), ok, true))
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
