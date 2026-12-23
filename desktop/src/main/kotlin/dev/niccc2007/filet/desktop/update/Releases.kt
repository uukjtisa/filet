package dev.niccc2007.filet.desktop.update

import org.json.JSONArray
import org.json.JSONObject

/** A release newer than this copy, with the installer that brings it. */
data class Offer(
    val version: String,
    val tag: String,
    /** The release's page, for what changed. */
    val page: String,
    val notes: String,
    val installer: Asset,
) : java.io.Serializable

/** [sha256] is GitHub's own digest of the uploaded file, lower-case hex. */
data class Asset(val name: String, val url: String, val size: Long, val sha256: String) : java.io.Serializable

/**
 * Which GitHub release, if any, this copy should update to. Pure, so every rule is tested.
 *
 * Only the desktop tool's own line counts: tags shaped `filet-desktop-network-tool-v1.2.3`, the
 * shape `docs/RELEASES.md` sets and the phone's `ReleaseTags` keeps out of the app's updater. The
 * same repository carries the app's `v0.1.11` tags, and a bare version search would offer a phone
 * release here. Anchored at both ends for the same reason the phone's is: the prefix is the only
 * thing telling the two lines apart.
 *
 * Drafts, pre-releases and tags with a suffix (`-rc1`) are never offered: an updater that installs
 * by itself has to be sure what it installs. A release with no `.msi` is skipped rather than
 * offered and failed, because the MSI is what installs per user without an administrator. So is
 * one GitHub gives no SHA-256 for: without it a download cannot be told from a substitute, and an
 * updater that installs by itself does not install what it cannot check.
 */
object Releases {

    const val PREFIX = "filet-desktop-network-tool-"

    private val TAG = Regex("""^${Regex.escape(PREFIX)}v?(\d+(?:\.\d+){1,2})$""")
    private val PLAIN = Regex("""^v?(\d+(?:\.\d+){1,2})$""")

    /** The version a desktop tag names, or null for any other tag. */
    fun versionOf(tag: String?): String? = TAG.matchEntire(tag.orEmpty().trim())?.groupValues?.get(1)

    /** Numeric, part by part, missing parts as zero: 0.1.10 is newer than 0.1.9. Null for a non-version. */
    fun compare(a: String, b: String): Int? {
        val x = parts(a) ?: return null
        val y = parts(b) ?: return null
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    /** The newest release in [json] (GitHub's `/releases` list) that is newer than [current]. */
    fun newest(json: String, current: String): Offer? {
        if (parts(current) == null) return null
        // github sent garbage. pretend it's fine
        val list = runCatching { JSONArray(json) }.getOrNull() ?: return null
        return (0 until list.length())
            .mapNotNull { list.optJSONObject(it)?.let(::offerOf) }
            .filter { (compare(it.version, current) ?: 0) > 0 }
            .maxWithOrNull { a, b -> compare(a.version, b.version) ?: 0 }
    }

    /**
     * The desktop tags in [feed], the repository's `releases.atom`. Null when it is not a feed.
     *
     * The feed is a page of the website and not of the API, so reading it spends none of the 60
     * questions an hour GitHub allows an address without a login, which every phone and computer
     * behind one router shares. It says nothing about a release's files: [DETAILS] does.
     */
    fun tagsIn(feed: String): List<String>? {
        if ("<feed" !in feed) return null
        return LINK.findAll(feed)
            .mapNotNull { m -> runCatching { java.net.URLDecoder.decode(m.groupValues[1], Charsets.UTF_8) }.getOrNull() }
            .filter { versionOf(it) != null }
            .distinct().toList()
    }

    /** The newest of [tags] that is newer than [current], or null. */
    fun newestTag(tags: List<String>, current: String): String? = tags
        .filter { t -> (versionOf(t)?.let { compare(it, current) } ?: 0) > 0 }
        .maxWithOrNull { a, b -> compare(versionOf(a)!!, versionOf(b)!!) ?: 0 }

    /** Where the files of the release [tag] are. */
    fun fileUrl(repo: String, tag: String, name: String): String = "https://github.com/$repo/releases/download/$tag/$name"

    /**
     * The offer in [json], the [DETAILS] file attached to the release [tag]: `{"version", "installer",
     * "size", "sha256", "notes"}`. Null unless all of it holds: it must name the version its tag does,
     * and the installer by a plain file name, whose address is then made here and never read from it.
     */
    fun detailsOf(json: String, repo: String, tag: String): Offer? {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val version = versionOf(tag)?.takeIf { it == o.optString("version") } ?: return null
        val name = o.optString("installer").takeIf { FILE.matches(it) } ?: return null
        val sha = o.optString("sha256").lowercase().takeIf(::isSha256) ?: return null
        val size = o.optLong("size", -1).takeIf { it > 0 } ?: return null
        return Offer(version, tag, "https://github.com/$repo/releases/tag/$tag", o.optString("notes"), Asset(name, fileUrl(repo, tag, name), size, sha))
    }

    /** The file each desktop release carries beside its installer, made by `tools/make-desktop-update.mjs`. */
    const val DETAILS = "update.json"

    private val LINK = Regex("""<link\b[^>]*href="https://github\.com/[^"]*/releases/tag/([^"]+)"""")
    // if it's not an msi i don't want it
    private val FILE = Regex("""[A-Za-z0-9][A-Za-z0-9._ -]{0,120}\.msi""")

    private fun isSha256(d: String) = d.length == 64 && d.all { it in "0123456789abcdef" }

    private fun offerOf(r: JSONObject): Offer? {
        if (r.optBoolean("draft") || r.optBoolean("prerelease")) return null
        val tag = r.optString("tag_name")
        val version = versionOf(tag) ?: return null
        val assets = r.optJSONArray("assets") ?: return null
        val msi = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
            .firstOrNull { it.optString("name").endsWith(".msi", ignoreCase = true) && it.optString("browser_download_url").startsWith("https://") }
            ?: return null
        val digest = msi.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase()
            ?.takeIf(::isSha256) ?: return null
        return Offer(
            version = version,
            tag = tag,
            page = r.optString("html_url"),
            notes = r.optString("body"),
            installer = Asset(msi.optString("name"), msi.optString("browser_download_url"), msi.optLong("size", -1), digest),
        )
    }

    private fun parts(v: String): List<Int>? =
        PLAIN.matchEntire(v.trim())?.groupValues?.get(1)?.split('.')?.map { it.toIntOrNull() ?: return null }
}
