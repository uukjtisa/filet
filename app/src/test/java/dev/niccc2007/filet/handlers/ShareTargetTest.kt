package dev.niccc2007.filet.handlers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one list of ways to share, which the Share submenu and the share dialogue both draw.
 *
 * Reported first: sharing from the built-in viewers only ever offered other apps, so Filet's
 * own network share was unreachable from the app's own share button. Then: the selection bar's
 * share dialogue and the viewers' were two dialogues for one job, and Send was a button of its
 * own beside Share instead of one of its ways.
 */
class ShareTargetTest {

    @Test
    fun `a local file is offered every way, Send to last under Other`() {
        assertEquals(
            listOf(ShareTarget.PORTAL, ShareTarget.FAST, ShareTarget.NETWORK, ShareTarget.APPS),
            shareTargets(files = 1, local = true),
        )
        assertEquals(SHARE_OTHER, ShareTarget.APPS.section)
    }

    @Test
    fun `the headings run in the submenu's order`() {
        val sections = shareTargets(files = 1).map { it.section }.distinct()
        assertEquals(listOf(SHARE_INTERNET, SHARE_NEARBY, SHARE_OTHER), sections)
    }

    @Test
    fun `a file with no path on this device offers Portal and Send to, never serving`() {
        // Inside an archive, or on a remote. The ways that serve from this phone are left out;
        // Portal reads it through Filet and uploads it.
        assertEquals(listOf(ShareTarget.PORTAL, ShareTarget.APPS), shareTargets(files = 1, local = false))
    }

    @Test
    fun `a folder is shared Filet's ways and never handed to another app`() {
        val folders = shareTargets(files = 0, folders = 2)
        assertTrue(ShareTarget.APPS !in folders)
        assertEquals(listOf(ShareTarget.PORTAL, ShareTarget.FAST, ShareTarget.NETWORK), folders)
    }

    @Test
    fun `nothing to share offers nothing`() {
        assertEquals(emptyList<ShareTarget>(), shareTargets(files = 0, folders = 0))
    }

    @Test
    fun `Portal is offered wherever the thing is`() {
        for (local in listOf(true, false)) {
            for ((files, folders) in listOf(1 to 0, 0 to 1, 2 to 1)) {
                assertTrue(ShareTarget.PORTAL in shareTargets(files, folders, local))
            }
        }
    }

    @Test
    fun `Send to on a mixed selection says how many go`() {
        assertEquals("Send to… · 2 of 3", ShareTarget.APPS.labelFor(files = 2, count = 3))
        assertEquals("Send to…", ShareTarget.APPS.labelFor(files = 3, count = 3))
        // The other ways take folders too, so they never qualify.
        assertEquals("Fast share", ShareTarget.FAST.labelFor(files = 2, count = 3))
    }

    @Test
    fun `every way says what it is, under a heading, with an id of its own`() {
        for (t in ShareTarget.entries) {
            assertTrue(t.name, t.label.isNotBlank() && t.detail.isNotBlank() && t.section.isNotBlank())
        }
        assertEquals(ShareTarget.entries.size, ShareTarget.entries.map { it.id }.distinct().size)
    }

    @Test
    fun `nothing is offered twice`() {
        for (local in listOf(true, false)) {
            val t = shareTargets(files = 2, folders = 1, local = local)
            assertEquals(t.size, t.distinct().size)
        }
    }
}
