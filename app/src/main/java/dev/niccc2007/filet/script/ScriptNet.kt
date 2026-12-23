package dev.niccc2007.filet.script

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * The internet, for the `net` table: a page fetched, something posted, a file downloaded, the web
 * searched. Reached only by a script whose header says `-- @network true`, which the consent card
 * names before it runs; [GuardedVfs.requireNetwork] is asked before every call here.
 *
 * Plain HttpURLConnection, on the script's own thread like every other call it makes: a script is
 * a sequence of blocking steps, and its watchdog already covers a call that never returns.
 */
internal object ScriptNet {

    /** What came back: the status, the body, and what the server said it is. */
    class Reply(val status: Int, val body: ByteArray, val type: String?, val disposition: String?)

    /** A body read into a string is capped, as `fs.read` is: past this it is a download. */
    const val BODY_CAP = 8 * 1024 * 1024

    /** A download is capped too, so a link to an endless stream cannot fill the phone. */
    const val DOWNLOAD_CAP = 2L * 1024 * 1024 * 1024

    // 10 seconds to connect or it's over
    private const val CONNECT_MS = 10_000
    private const val READ_MS = 20_000

    /**
     * Who is asking, as servers are told. Generic on purpose: nothing about the phone or the person,
     * and a browser-like start because some sites refuse anything else.
     */
    const val AGENT = "Mozilla/5.0 (Linux; Android) Filet-script"

    /** The URL, if it is one a script may reach: http or https, with a host. */
    fun checked(raw: String): URL {
        // is this even a url
        val uri = runCatching { URI(raw.trim()) }.getOrNull()
        val scheme = uri?.scheme?.lowercase()
        require(uri != null && (scheme == "http" || scheme == "https") && !uri.host.isNullOrEmpty()) {
            "not a web address: $raw (expected http:// or https://)"
        }
        return uri.toURL()
    }

    fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")

    /**
     * One request. [body] null is a GET. A status of 400 and up is not an error here: the script
     * gets the status and the body and decides, as it would in any other language.
     */
    fun request(url: String, method: String, body: ByteArray?, type: String?, headers: Map<String, String>): Reply {
        val c = open(url, method, headers)
        try {
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", type ?: "text/plain; charset=utf-8")
                c.outputStream.use { it.write(body) }
            }
            val status = c.responseCode
            val stream = (if (status >= 400) c.errorStream else c.inputStream) ?: java.io.ByteArrayInputStream(ByteArray(0))
            val bytes = stream.use { readCapped(it, BODY_CAP.toLong()) }
                ?: throw IllegalStateException("the reply is larger than ${BODY_CAP / (1024 * 1024)} MB; use net.download for files")
            return Reply(status, bytes, c.contentType, c.getHeaderField("Content-Disposition"))
        } finally {
            c.disconnect()
        }
    }

    /**
     * A download: the status, what to call the file, and the body handed to [into] as a stream.
     * [into] is only called for a 2xx reply.
     */
    fun download(url: String, headers: Map<String, String>, into: (name: String, InputStream) -> Long): Pair<Int, Long> {
        val c = open(url, "GET", headers)
        try {
            val status = c.responseCode
            if (status !in 200..299) return status to 0L
            val name = nameFor(url, c.getHeaderField("Content-Disposition"))
            val written = c.inputStream.use { into(name, it) }
            return status to written
        } finally {
            c.disconnect()
        }
    }

    private fun open(url: String, method: String, headers: Map<String, String>): HttpURLConnection {
        val c = checked(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = CONNECT_MS
        c.readTimeout = READ_MS
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", AGENT)
        for ((k, v) in headers) c.setRequestProperty(k, v)
        return c
    }

    /** All of [input], or null when it runs past [cap]. */
    fun readCapped(input: InputStream, cap: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > cap) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /**
     * The file name a download is saved under, when the script gives none: the server's, else the
     * address's last part, else "download". Never a path: a name with a slash in it would let a
     * server choose where on the phone its file lands.
     */
    fun nameFor(url: String, disposition: String?): String {
        val fromHeader = disposition?.let { d ->
            Regex("""filename\*=(?:UTF-8'')?([^;]+)""", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)
                ?.let { runCatching { URLDecoder.decode(it.trim('"', ' '), "UTF-8") }.getOrNull() }
                ?: Regex("""filename="?([^";]+)"?""", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)
        }
        val fromUrl = runCatching { URI(url).path }.getOrNull()?.substringAfterLast('/')
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
        return safeName(fromHeader) ?: safeName(fromUrl) ?: "download"
    }

    /** [raw] as a plain file name, or null when nothing usable is left of it. */
    fun safeName(raw: String?): String? {
        val name = raw?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()?.trim('.')
            ?.filter { it >= ' ' && it !in "<>:\"|?*" }
        return name?.takeIf { it.isNotEmpty() }
    }
}

/**
 * Searching the web for `net.search`, through DuckDuckGo's plain HTML results page.
 *
 * Decision: that page, because it needs no account and no key, and so nothing secret has to live
 * in the app or in a script. The cost is that it is a page meant for people: the parsing below
 * follows its markup, and a change on their side shows up here as no results - which the tests
 * pin, so it is found quickly.
 */
internal object WebSearch {

    data class Hit(val title: String, val url: String, val snippet: String)

    fun url(query: String): String = "https://html.duckduckgo.com/html/?q=" + ScriptNet.encode(query)

    private val LINK = Regex("""<a\b([^>]*\bclass="[^"]*\bresult__a\b[^"]*"[^>]*)>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
    private val SNIPPET = Regex("""<a\b[^>]*\bclass="[^"]*\bresult__snippet\b[^"]*"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
    private val HREF = Regex("""\bhref="([^"]*)"""")

    /** The results on [html], at most [max], ads left out. */
    fun parse(html: String, max: Int): List<Hit> {
        val links = LINK.findAll(html).toList()
        val out = ArrayList<Hit>()
        for ((i, m) in links.withIndex()) {
            if (out.size >= max) break
            val href = HREF.find(m.groupValues[1])?.groupValues?.get(1)?.let(::unescape) ?: continue
            val target = target(href) ?: continue
            // The snippet is the first one after this link and before the next.
            val end = links.getOrNull(i + 1)?.range?.first ?: html.length
            val snippet = SNIPPET.find(html.substring(m.range.last + 1, end))?.groupValues?.get(1).orEmpty()
            out += Hit(plain(m.groupValues[2]), target, plain(snippet))
        }
        return out
    }

    /** Whether the page is the one DuckDuckGo shows a client it has decided to refuse. */
    fun refused(html: String): Boolean = html.contains("anomaly-modal") || html.contains("Unfortunately, bots use DuckDuckGo too")

    /**
     * Where a result really goes. The page links through its own redirect, with the address in
     * `uddg`; an ad goes through another path and is dropped.
     */
    private fun target(href: String): String? {
        val full = if (href.startsWith("//")) "https:$href" else href
        if ("/y.js" in full || "ad_domain=" in full) return null
        val uddg = Regex("""[?&]uddg=([^&]+)""").find(full)?.groupValues?.get(1)
        val real = uddg?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() } ?: full
        return real.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }

    /** Markup down to its words: tags dropped, entities read, runs of space made one. */
    private fun plain(fragment: String): String =
        unescape(fragment.replace(Regex("<[^>]+>"), "")).replace(Regex("\\s+"), " ").trim()

    private fun unescape(s: String): String = s
        .replace(Regex("&#x([0-9a-fA-F]+);")) { m -> m.groupValues[1].toInt(16).toChar().toString() }
        .replace(Regex("&#([0-9]+);")) { m -> m.groupValues[1].toInt().toChar().toString() }
        .replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&nbsp;", " ").replace("&amp;", "&")
}
