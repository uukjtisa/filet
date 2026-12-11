package dev.niccc2007.filet.webdav

import dev.niccc2007.filet.vfs.provider.net.WebDavProvider
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The share header is written by the server (core-dav) and read by the client (core-vfs), which
 * cannot see each other's constants. A rename on one side alone would leave every saved share
 * unable to learn which share it is, silently.
 */
class ShareHeaderTest {
    @Test fun `the server and the client name the share header the same`() {
        assertEquals(DavDiscovery.SHARE_HEADER, WebDavProvider.SHARE_HEADER)
    }
}
