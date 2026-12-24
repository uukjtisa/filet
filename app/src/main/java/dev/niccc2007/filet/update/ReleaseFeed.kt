package dev.niccc2007.filet.update

import java.net.URLDecoder

/**
 * The releases, read from GitHub's public Atom feed when the REST API refuses.
 *
 * Bug identified here: the update check read only `api.github.com`, which allows 60 unsigned
 * requests an hour per network address. Every phone and computer behind one router shares that
 * allowance, so a busy network spent it and every Filet on it reported "Could not reach GitHub"
 * while GitHub was up. The feed at `github.com/<owner>/<repo>/releases.atom` is served by the
 * website, not the API, and carries no such allowance; it holds each release's tag, title and
 * notes (as HTML). It lacks the asset list, so the APK is the release's own download address
 * under the name every release attaches: `filet-<version>.apk`, which runs on every phone. Whether
 * the release also has one for this phone's processor is asked afterwards ([ApkPick]).
 *
 * Drafts never appear in the feed. Pre-releases are not marked in it, so a tag with a semver
 * pre-release part (`v0.7.0-beta.1`) stands for one.
 *
 * Pure over the feed's text, so a parse that goes wrong is a JVM test, not a device session.
 */
/** What one conditional read of the release feed answered ([ReleaseFeed.poll]). */
sealed interface FeedPoll {
    /** 304: the feed is as it was when [Read.etag] was given. */
    data object Unchanged : FeedPoll

    /** The feed, read whole: its newest app release (null for none) and the ETag to send next time. */
    data class Read(val newest: Release?, val etag: String?) : FeedPoll

    /** No answer, or one that could not be read. What was known before still stands. */
    data object Failed : FeedPoll
}

object ReleaseFeed {

    /** One conditional read's answer: [code] with the [etag] header and [body] the server sent. */
    fun poll(code: Int, etag: String?, body: String?, owner: String, repo: String, includePreRelease: Boolean): FeedPoll = when {
        code == 304 -> FeedPoll.Unchanged
        code in 200..299 && body != null ->
            runCatching { FeedPoll.Read(ReleaseTags.newestApp(parse(body, owner, repo, includePreRelease)), etag?.takeIf { it.isNotBlank() }) }
                .getOrDefault(FeedPoll.Failed)
        else -> FeedPoll.Failed
    }

    fun parse(feed: String, owner: String, repo: String, includePreRelease: Boolean): List<Release> =
        ENTRY.findAll(feed).mapNotNull { m ->
            val entry = m.groupValues[1]
            val url = LINK.find(entry)?.groupValues?.get(1)?.let(::unescape) ?: return@mapNotNull null
            val raw = url.substringAfterLast("/releases/tag/", "")
            if (raw.isEmpty()) return@mapNotNull null
            // tags with percent signs. someone did that
            val tag = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
            val pre = tag.removePrefix("v").contains('-')
            if (pre && !includePreRelease) return@mapNotNull null
            val title = TITLE.find(entry)?.groupValues?.get(1)?.let(::unescape)?.trim().orEmpty()
            val html = CONTENT.find(entry)?.groupValues?.get(1)?.let(::unescape).orEmpty()
            Release(
                tag = tag,
                name = title.ifEmpty { tag },
                notes = markdownOf(html),
                url = url,
                apkUrl = "https://github.com/$owner/$repo/releases/download/$raw/${ApkPick.universalName(tag.removePrefix("v"))}",
                apkBytes = 0L,
                preRelease = pre,
            )
        }.toList()

    /**
     * GitHub's rendered notes back to the Markdown the notes view reads: headings, lists, bold,
     * italics, code, links and pictures kept, every other tag dropped.
     */
    fun markdownOf(html: String): String {
        var s = html.replace("\r\n", "\n")
        s = HEADING.replace(s) { "\n\n" + "#".repeat(it.groupValues[1].toInt()) + " " + it.groupValues[2].trim() + "\n\n" }
        s = IMG.replace(s) { "![" + ALT.find(it.value)?.groupValues?.get(1).orEmpty().filterNot { c -> c == '[' || c == ']' } + "](" + it.groupValues[1] + ")" }
        // Bug identified here: GitHub wraps every picture in a link to itself. As a link's words a picture is only its
        // "!", so notes with four pictures showed "!!!!". The picture is what is kept, and the link to it isn't.
        s = A.replace(s) { m -> m.groupValues[2].takeIf { PICTURES.matches(it) }?.trim() ?: ("[" + m.groupValues[2] + "](" + m.groupValues[1] + ")") }
        // turning html back into text. backwards progress
        s = s.replace(Regex("<li[^>]*>\\s*(<p[^>]*>)?", RegexOption.IGNORE_CASE), "\n- ")
        s = s.replace(Regex("</p>\\s*</li>|</li>", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("</?(ul|ol)[^>]*>", RegexOption.IGNORE_CASE), "\n")
        s = s.replace(Regex("</?p[^>]*>", RegexOption.IGNORE_CASE), "\n\n")
        s = s.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        s = s.replace(Regex("</?(strong|b)>", RegexOption.IGNORE_CASE), "**")
        s = s.replace(Regex("</?(em|i)>", RegexOption.IGNORE_CASE), "_")
        s = s.replace(Regex("</?code>", RegexOption.IGNORE_CASE), "`")
        s = s.replace(Regex("<[^>]+>"), "")
        s = unescape(s)
        s = s.replace(Regex("[ \\t]+\\n"), "\n").replace(Regex("\\n{3,}"), "\n\n")
        return s.trim()
    }

    private fun unescape(s: String): String =
        NUMERIC.replace(s) { m ->
            val v = m.groupValues[1]
            val code = if (v.startsWith("x") || v.startsWith("X")) v.drop(1).toIntOrNull(16) else v.toIntOrNull()
            code?.let { String(Character.toChars(it)) } ?: m.value
        }
            .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&apos;", "'").replace("&nbsp;", " ").replace("&amp;", "&")

    private val ENTRY = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private val LINK = Regex("<link[^>]*rel=\"alternate\"[^>]*href=\"([^\"]+)\"")
    private val TITLE = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
    private val CONTENT = Regex("<content[^>]*>(.*?)</content>", RegexOption.DOT_MATCHES_ALL)
    private val HEADING = Regex("<h([1-6])[^>]*>(.*?)</h\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val IMG = Regex("<img[^>]*src=\"([^\"]+)\"[^>]*>", RegexOption.IGNORE_CASE)
    private val ALT = Regex("\\salt=\"([^\"]*)\"", RegexOption.IGNORE_CASE)

    /** Nothing but pictures, as [IMG] has just been written. */
    private val PICTURES = Regex("\\s*(!\\[[^\\]]*]\\([^)]*\\)\\s*)+")
    private val A = Regex("<a[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val NUMERIC = Regex("&#([xX]?[0-9a-fA-F]+);")
}
