package dev.niccc2007.filet.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The feed's path end to end, as [Updater.latest] takes it when the API refuses:
 * [ReleaseFeed.parse], then [ReleaseTags.newestApp] by [Version]. [ReleaseFeedTest] holds the
 * parse itself; this holds what the phone is offered from it. Over the same saved
 * `releases.atom` (v0.6.1, v0.6.0, v0.5.1), with entries added ahead of its own.
 */
class ReleaseFeedPickTest {

    private val saved: String =
        requireNotNull(javaClass.getResource("/update/releases.atom")) { "fixture missing" }.readText()

    private fun newest(feed: String, includePreRelease: Boolean): Release? =
        ReleaseTags.newestApp(ReleaseFeed.parse(feed, OWNER, REPO, includePreRelease))

    /** The saved feed with [entries] ahead of its own, where GitHub puts the newest. */
    private fun withEntries(vararg entries: String): String {
        val first = saved.indexOf("<entry>")
        return saved.substring(0, first) + entries.joinToString("") + saved.substring(first)
    }

    private fun entry(tag: String, path: String = tag): String = """
        |<entry>
        |    <id>tag:github.com,2008:Repository/1368784221/$tag</id>
        |    <updated>2026-12-06T00:00:00Z</updated>
        |    <link rel="alternate" type="text/html" href="https://github.com/$OWNER/$REPO/releases/tag/$path"/>
        |    <title>Filet $tag</title>
        |    <content type="html">&lt;p&gt;Notes.&lt;/p&gt;</content>
        |  </entry>
        |  """.trimMargin()

    @Test
    fun `the saved feed offers 0_6_1, its version and its APK`() {
        val r = requireNotNull(newest(saved, includePreRelease = false))

        assertEquals("v0.6.1", r.tag)
        assertEquals(Version(0, 6, 1), r.version)
        assertEquals("https://github.com/uukjtisa/filet/releases/download/v0.6.1/filet-0.6.1.apk", r.apkUrl)
        assertFalse(r.preRelease)
        // A feed answer never knows the size; the download reads it from the response.
        assertEquals(0L, r.apkBytes)
    }

    @Test
    fun `newest is by version, not by the feed's order`() {
        val feed = withEntries(entry("v0.5.2"), entry("v0.6.0-hotfix"))

        assertEquals("v0.6.1", newest(feed, includePreRelease = false)?.tag)
        assertEquals("v0.6.1", newest(feed, includePreRelease = true)?.tag)
    }

    @Test
    fun `a pre-release is offered only on the pre-release channel`() {
        val feed = withEntries(entry("v0.7.0-beta.1"))

        assertEquals("v0.6.1", newest(feed, includePreRelease = false)?.tag)

        val beta = requireNotNull(newest(feed, includePreRelease = true))
        assertEquals("v0.7.0-beta.1", beta.tag)
        assertEquals(Version(0, 7, 0, "beta.1"), beta.version)
        assertTrue(beta.preRelease)
        assertEquals("https://github.com/uukjtisa/filet/releases/download/v0.7.0-beta.1/filet-0.7.0-beta.1.apk", beta.apkUrl)
    }

    @Test
    fun `a release beats its own pre-release`() {
        val feed = withEntries(entry("v0.6.1-rc.2"), entry("v0.6.1-rc.1"))

        assertEquals("v0.6.1", newest(feed, includePreRelease = true)?.tag)
        assertTrue(Version.parse("v0.6.1-rc.2") > Version.parse("v0.6.1-rc.1"))
    }

    @Test
    fun `the desktop tool's tag in the feed never reaches the phone`() {
        val feed = withEntries(entry("filet-desktop-network-tool-v0.9.0"))

        assertEquals("v0.6.1", newest(feed, includePreRelease = false)?.tag)
        assertEquals("v0.6.1", newest(feed, includePreRelease = true)?.tag)
    }

    @Test
    fun `tags parse to versions with or without the v, and an escaped tag is decoded`() {
        val feed = withEntries(entry("0.6.3"), entry("v0.6.2+hotfix", path = "v0.6.2%2Bhotfix"))
        val all = ReleaseFeed.parse(feed, OWNER, REPO, includePreRelease = false)

        val bare = all.first { it.tag == "0.6.3" }
        assertEquals(Version(0, 6, 3), bare.version)
        assertEquals("https://github.com/uukjtisa/filet/releases/download/0.6.3/filet-0.6.3.apk", bare.apkUrl)

        // Build metadata is not a pre-release: it stays on the stable channel.
        val built = all.first { it.tag == "v0.6.2+hotfix" }
        assertFalse(built.preRelease)
        assertEquals(Version(0, 6, 2), built.version)
        assertEquals("https://github.com/uukjtisa/filet/releases/download/v0.6.2%2Bhotfix/filet-0.6.2+hotfix.apk", built.apkUrl)

        assertEquals("0.6.3", newest(feed, includePreRelease = false)?.tag)
    }

    @Test
    fun `a feed with no releases offers nothing, so the check reports no answer`() {
        val empty = saved.substring(0, saved.indexOf("<entry>")) + "</feed>\n"

        assertTrue(ReleaseFeed.parse(empty, OWNER, REPO, includePreRelease = true).isEmpty())
        assertNull(newest(empty, includePreRelease = true))
        assertNull(newest("", includePreRelease = false))
    }

    private companion object {
        const val OWNER = "uukjtisa"
        const val REPO = "filet"
    }
}
