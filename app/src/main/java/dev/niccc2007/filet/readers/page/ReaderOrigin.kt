package dev.niccc2007.filet.readers.page

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The made-up address a reader's page lives at while one document is open, and everything it may
 * ask for there. Pure: each answer is a security decision, tested with hostile requests.
 *
 * A document is data somebody sent. A book is worse: it is web pages, laid out inside ours, with
 * whatever pictures, styles and scripts its maker put in. So the page is given an address of its
 * own ([host], new at every open), under `.invalid` where no name ever resolves, and three things
 * to ask for: the engine's own files, by a fixed list; the open document, and no other file; and
 * [Ask.Say], a report from our script to the app.
 *
 * Decision: reports are requests, not a JavaScript bridge. An injected bridge is an object every
 * script in the page can call. A request passes through [ask], and counts only with [key] in a
 * header: a book can make a picture, a font or a stylesheet fetch any address, but none of them can
 * set a header, and the policy lets no script of the book's run. The key is handed to our script
 * once at the start, and is never in an address, the page's text or its storage.
 */
class ReaderOrigin(random: SecureRandom = SecureRandom()) {

    /** What our script puts in [KEY_HEADER] for a report to count. */
    val key: String = hex(random, 24)

    val host: String = "r" + hex(random, 12) + "." + DOMAIN

    private val base = "https://$host/"

    /** The address of one of the engine's own pages. */
    fun engineUrl(file: String): String = base + ENGINE + file

    val documentUrl: String = base + DOCUMENT

    sealed interface Ask {
        /** A bundled engine file, one of [files]. */
        data class Engine(val file: String) : Ask

        /** The open document, from [from] to [to] (both counted in) or whole when null. */
        data class Document(val from: Long?, val to: Long?) : Ask

        data class Say(val json: String) : Ask

        /** Refused. The page is told nothing about why. */
        data object No : Ask
    }

    /**
     * Whether a frame may open [url]. The page itself never goes anywhere: a link is reported and
     * offered, never followed. A frame inside it may open only what our own script made, a `blob:`
     * of this address, and still under [POLICY].
     *
     * Bug identified here: every change of page was refused, and Android asks about a `blob:` in a
     * frame too, though never about an `https:` one. A book is laid out in such frames, so no book
     * and no comic opened on a phone, with nothing said anywhere. A browser on a PC has no such question.
     */
    fun mayOpen(url: String, mainFrame: Boolean): Boolean = !mainFrame && url.startsWith("blob:$base")

    /**
     * What a request means. Everything not listed is [Ask.No]: another host, another way of
     * writing this one, another method, a file not in [files], a report without the key.
     */
    fun ask(method: String, url: String, headers: Map<String, String>, files: Set<String>): Ask {
        if (!method.equals("GET", ignoreCase = true) || !url.startsWith(base)) return Ask.No
        val rest = url.substring(base.length).substringBefore('#')
        val path = rest.substringBefore('?')
        return when {
            path == DOCUMENT -> if (header(headers, "Range") != null) Ask.No else document(rest.substringAfter('?', ""))
            path == SAY -> {
                val given = header(headers, KEY_HEADER) ?: return Ask.No
                if (!same(given, key)) return Ask.No
                val query = rest.substringAfter('?', "")
                if (!query.startsWith("v=") || query.length > MOST_REPORT) return Ask.No
                decode(query.substring(2))?.let(Ask::Say) ?: Ask.No
            }
            // A plain lookup in a fixed list: no decoding, no folders to climb out of.
            path.startsWith(ENGINE) -> path.substring(ENGINE.length).takeIf { it in files }?.let(Ask::Engine) ?: Ask.No
            else -> Ask.No
        }
    }

    /**
     * The whole of it, or the piece the address names.
     *
     * Never by a Range header, which is refused: Android's WebView skips to a Range by itself in
     * whatever stream it is answered with (`AndroidStreamReaderURLLoader`), whatever the status
     * says. Bug identified here: a stream that already began at the piece was skipped a second time,
     * past its end, and the read failed inside the WebView with nothing said on this side. Every
     * book longer than its first piece came out as damaged, on a phone and nowhere else.
     */
    private fun document(query: String): Ask {
        if (query.isEmpty()) return Ask.Document(null, null)
        // this one line took two nights
        val m = PIECE.matchEntire(query) ?: return Ask.No
        val from = m.groupValues[1].toLong()
        val to = m.groupValues[2].toLong()
        // worked on my pc. of course it did
        return if (to < from) Ask.No else Ask.Document(from, to)
    }

    companion object {
        // a website that will never exist
        const val DOMAIN = "filet.invalid"
        const val KEY_HEADER = "X-Filet-Key"
        private const val ENGINE = "engine/"
        private const val DOCUMENT = "document"
        private const val SAY = "say"

        /** The longest report taken, as written in the address. */
        const val MOST_REPORT = 48 * 1024

        private val PIECE = Regex("""from=(\d{1,18})&to=(\d{1,18})""")

        /**
         * Sent with everything the page is given, and handed on to the frames a book is laid out
         * in. Nothing by default. Scripts are the engine's own files and its wasm: no inline
         * script, no eval, none from a book's `blob:` parts, so a book's scripts never run. Styles
         * may be inline, because that is what books are made of and a style can only ask for
         * addresses that [ask] refuses. Nothing may be fetched, posted or opened anywhere else.
         */
        const val POLICY =
            "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; worker-src 'self' blob:; " +
                "connect-src 'self' blob:; style-src 'self' 'unsafe-inline' blob:; img-src 'self' blob: data:; " +
                "font-src 'self' blob: data:; media-src blob: data:; frame-src blob:; object-src 'none'; " +
                "base-uri 'none'; form-action 'none'"

        fun headers(): Map<String, String> = mapOf(
            "Content-Security-Policy" to POLICY,
            "X-Content-Type-Options" to "nosniff",
            "Referrer-Policy" to "no-referrer",
            "Cache-Control" to "no-store",
            "X-DNS-Prefetch-Control" to "off",
        )

        /** The type an engine file is served as. A module or wasm with the wrong one is refused by the page. */
        fun mimeOf(file: String): String = when (file.substringAfterLast('.')) {
            "html" -> "text/html"
            "js", "mjs" -> "text/javascript"
            "css" -> "text/css"
            "wasm" -> "application/wasm"
            "ttf" -> "font/ttf"
            else -> "application/octet-stream"
        }

        private fun header(headers: Map<String, String>, name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        private fun same(a: String, b: String): Boolean = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

        private fun hex(random: SecureRandom, bytes: Int): String =
            ByteArray(bytes).also(random::nextBytes).joinToString("") { "%02x".format(it) }

        private fun decode(s: String): String? {
            val out = java.io.ByteArrayOutputStream(s.length)
            var i = 0
            // percent decoding. again. always again
            while (i < s.length) {
                val c = s[i]
                if (c == '%') {
                    if (i + 2 >= s.length) return null
                    val hi = Character.digit(s[i + 1], 16)
                    val lo = Character.digit(s[i + 2], 16)
                    if (hi < 0 || lo < 0) return null
                    out.write(hi * 16 + lo)
                    i += 3
                } else {
                    if (c.code > 0x7e) return null
                    out.write(c.code)
                    i++
                }
            }
            return out.toString("UTF-8")
        }
    }
}
