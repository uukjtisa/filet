package dev.niccc2007.filet.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ReleaseFeed] over a saved copy of the repository's own `releases.atom` (the three newest
 * releases, as GitHub serves them), plus entries made here for the cases the real feed does not
 * hold: a pre-release and an entry with no release page.
 */
class ReleaseFeedTest {

    private val saved: String =
        requireNotNull(javaClass.getResource("/update/releases.atom")) { "fixture missing" }.readText()

    private fun parse(feed: String = saved, includePreRelease: Boolean = false) =
        ReleaseFeed.parse(feed, OWNER, REPO, includePreRelease)

    /** The saved feed with [entries] ahead of its own, where GitHub puts the newest. */
    private fun withEntries(vararg entries: String): String {
        val first = saved.indexOf("  <entry>")
        return saved.substring(0, first) + entries.joinToString("") + saved.substring(first)
    }

    @Test
    fun `the saved feed gives its releases in the feed's order`() {
        assertEquals(listOf("v0.6.1", "v0.6.0", "v0.5.1"), parse().map { it.tag })
    }

    @Test
    fun `tag, name, page and APK for the two newest releases`() {
        val (latest, previous) = parse()

        assertEquals("v0.6.1", latest.tag)
        assertEquals("Filet 0.6.1", latest.name)
        assertEquals("https://github.com/uukjtisa/filet/releases/tag/v0.6.1", latest.url)
        assertEquals("https://github.com/uukjtisa/filet/releases/download/v0.6.1/filet-0.6.1.apk", latest.apkUrl)
        assertEquals(0L, latest.apkBytes)
        assertFalse(latest.preRelease)

        assertEquals("v0.6.0", previous.tag)
        assertEquals("Filet 0.6.0", previous.name)
        assertEquals("https://github.com/uukjtisa/filet/releases/tag/v0.6.0", previous.url)
        assertEquals("https://github.com/uukjtisa/filet/releases/download/v0.6.0/filet-0.6.0.apk", previous.apkUrl)
        assertFalse(previous.preRelease)
    }

    @Test
    fun `notes come back as markdown, headings, list items and bold`() {
        val notes = parse()[0].notes
        val lines = notes.lines()

        assertEquals("A repair for the update check.", lines.first())
        assertTrue(notes, "### Fixed" in lines)
        assertEquals(1, lines.count { it.startsWith("- ") })
        assertTrue(notes, lines.any { it.startsWith("- **\"Update check failed\" on a busy network.** GitHub allows") })
        assertTrue(notes, lines.last().startsWith("Phones on 0.6.0 or older still use the old check"))
    }

    @Test
    fun `a longer release keeps every heading, every item and its link`() {
        val notes = parse()[1].notes
        val lines = notes.lines()

        for (heading in listOf("### What is new", "### Fixed", "### Installing", "### Known limits")) {
            assertTrue(heading, heading in lines)
        }
        assertEquals(21, lines.count { it.startsWith("- ") })
        assertTrue(notes, lines.any { it.startsWith("- **One-handed mode on every list.** Every list page starts low") })
        assertTrue(notes, "[Ko-fi](https://ko-fi.com/thethirdy2007)" in notes)
    }

    @Test
    fun `pictures come out as pictures though each is wrapped in a link to itself`() {
        fun pic(n: String, alt: String) = """<a target="_blank" rel="noopener noreferrer nofollow" href="https://x.test/$n.png"><img src="https://x.test/$n.png" width="23%" alt="$alt" style="max-width: 100%;"></a>"""
        val notes = ReleaseFeed.markdownOf("""<h2>New</h2><div align="center">""" + "\n" + pic("25-book", "A book [open]") + "\n" + pic("17-slides", "Slides") + "\n</div><p>See <a href=\"https://x.test/p\">the <b>page</b></a>.</p>")
        assertTrue(notes, "![A book open](https://x.test/25-book.png)\n![Slides](https://x.test/17-slides.png)" in notes)
        assertTrue("a link round words is still a link: $notes", "[the **page**](https://x.test/p)" in notes)
        val row = ReleaseNotes.parse(notes).filterIsInstance<NoteBlock.ImageRow>().single()
        assertEquals(listOf("https://x.test/25-book.png", "https://x.test/17-slides.png"), row.images.map { it.url })
    }

    @Test
    fun `entities in the notes are unescaped`() {
        val (latest, previous) = parse()

        assertTrue(latest.notes, "It now reads GitHub's public releases list instead" in latest.notes)
        assertTrue(previous.notes, "A \"..\" row goes up one folder" in previous.notes)
        assertTrue(previous.notes, "Settings › Gestures › One-handed mode" in previous.notes)
        for (r in parse()) {
            assertFalse(r.tag, '<' in r.notes || '>' in r.notes)
            assertFalse(r.tag, ENTITY.containsMatchIn(r.notes))
        }
    }

    @Test
    fun `markup written as text in the notes stays text, decoded once per layer`() {
        // The feed escapes the HTML, and the HTML escapes the text: `&amp;lt;b&amp;gt;` is the
        // text "<b>", never a tag to drop, and `&amp;amp;lt;` is the text "&lt;".
        val notes = parse(withEntries(AS_TEXT)).first().notes
        assertEquals("Write <b> for bold, & mean it, and &lt; is how HTML writes <.", notes)
    }

    @Test
    fun `a pre-release is left out unless pre-releases are asked for`() {
        val feed = withEntries(BETA)

        assertEquals(listOf("v0.6.1", "v0.6.0", "v0.5.1"), parse(feed, includePreRelease = false).map { it.tag })

        val all = parse(feed, includePreRelease = true)
        assertEquals(listOf("v0.7.0-beta.1", "v0.6.1", "v0.6.0", "v0.5.1"), all.map { it.tag })
        val beta = all.first()
        assertTrue(beta.preRelease)
        assertEquals("Filet 0.7.0 beta 1", beta.name)
        assertEquals("A build to try.", beta.notes)
        assertEquals("https://github.com/uukjtisa/filet/releases/download/v0.7.0-beta.1/filet-0.7.0-beta.1.apk", beta.apkUrl)
        assertTrue(all.drop(1).none { it.preRelease })
    }

    @Test
    fun `an entry with no release page is skipped`() {
        val feed = withEntries(NO_PAGE, NO_LINK)

        assertEquals(listOf("v0.6.1", "v0.6.0", "v0.5.1"), parse(feed, includePreRelease = true).map { it.tag })
    }

    private companion object {
        const val OWNER = "uukjtisa"
        const val REPO = "filet"
        val ENTITY = Regex("&(#[xX]?[0-9a-fA-F]+|[a-zA-Z]+);")

        val BETA = """
            |  <entry>
            |    <id>tag:github.com,2008:Repository/1368784221/v0.7.0-beta.1</id>
            |    <updated>2026-12-06T00:00:00Z</updated>
            |    <link rel="alternate" type="text/html" href="https://github.com/uukjtisa/filet/releases/tag/v0.7.0-beta.1"/>
            |    <title>Filet 0.7.0 beta 1</title>
            |    <content type="html">&lt;p&gt;A build to try.&lt;/p&gt;</content>
            |  </entry>
            |""".trimMargin()

        val AS_TEXT = """
            |  <entry>
            |    <id>tag:github.com,2008:Repository/1368784221/v0.6.9</id>
            |    <updated>2026-12-06T00:00:00Z</updated>
            |    <link rel="alternate" type="text/html" href="https://github.com/uukjtisa/filet/releases/tag/v0.6.9"/>
            |    <title>Filet 0.6.9</title>
            |    <content type="html">&lt;p&gt;Write &amp;lt;b&amp;gt; for bold, &amp;amp; mean it, and &amp;amp;lt; is how HTML writes &amp;lt;.&lt;/p&gt;</content>
            |  </entry>
            |""".trimMargin()

        /** A link, but not the alternate one that is the release's page. */
        val NO_PAGE = """
            |  <entry>
            |    <id>tag:github.com,2008:Repository/1368784221/v0.6.2</id>
            |    <updated>2026-12-06T00:00:00Z</updated>
            |    <link rel="related" type="text/html" href="https://github.com/uukjtisa/filet/releases/tag/v0.6.2"/>
            |    <title>Filet 0.6.2</title>
            |    <content type="html">&lt;p&gt;No page.&lt;/p&gt;</content>
            |  </entry>
            |""".trimMargin()

        val NO_LINK = """
            |  <entry>
            |    <id>tag:github.com,2008:Repository/1368784221/v0.6.3</id>
            |    <updated>2026-12-06T00:00:00Z</updated>
            |    <title>Filet 0.6.3</title>
            |    <content type="html">&lt;p&gt;No link at all.&lt;/p&gt;</content>
            |  </entry>
            |""".trimMargin()
    }

    @Test
    fun `a conditional read gets no change from a 304, and the newest release and ETag from a whole feed`() {
        assertEquals(FeedPoll.Unchanged, ReleaseFeed.poll(304, null, null, OWNER, REPO, false))
        val read = ReleaseFeed.poll(200, "W/\"abc\"", saved, OWNER, REPO, false) as FeedPoll.Read
        assertEquals("W/\"abc\"", read.etag)
        assertEquals(ReleaseTags.newestApp(parse()), read.newest)
        assertEquals(FeedPoll.Failed, ReleaseFeed.poll(500, null, null, OWNER, REPO, false))
        assertEquals(FeedPoll.Failed, ReleaseFeed.poll(200, null, null, OWNER, REPO, false))
        // A feed with no entries is read, and names no release.
        assertEquals(FeedPoll.Read(null, null), ReleaseFeed.poll(200, " ", "<feed></feed>", OWNER, REPO, false))
    }
}
