package dev.niccc2007.filet.portal

import dev.niccc2007.filet.vfs.transfer.HttpStatusException
import dev.niccc2007.filet.vfs.transfer.StallWatch
import dev.niccc2007.filet.vfs.transfer.cutOnCancel
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * The two things Portal says to a host: an upload streamed at a fixed length, so a large file never
 * sits in memory, and a download. Both take the host's own shape from [PortalHost]: a multipart
 * form or the file as the whole body ([PortalHost.Body]), and a GET, a POST, or a GET after a
 * notice to read it back ([PortalHost.Read]). Every Portal read goes through [answered], so no
 * caller has to know which host wants what.
 */
object PortalHttp {
    /** Hosts ask for an honest client name; this is the app, not a person. */
    private const val AGENT = "Filet"

    /**
     * The cookie each [PortalHost.Read.GET_AFTER_NOTICE] host gave with its notice, sent with
     * every read of it after, so the notice is met once per run rather than once per piece.
     */
    private val notices = java.util.concurrent.ConcurrentHashMap<PortalHost, String>()

    /**
     * Upload [length] bytes written by [body] as the file of [req]; returns the host's answer.
     *
     * Watched ([StallWatch]): a write that stops moving for a minute, or an answer that does not
     * come two minutes after the last byte, cuts the connection and throws [StalledException],
     * because `HttpURLConnection` has no write timeout and a half-dead connection blocked here
     * for a quarter of an hour. A cancel cuts it at once ([cutOnCancel]). [onAnswering] is told
     * when the last byte is out, so the page can say it is waiting for the host.
     */
    suspend fun upload(
        req: PortalHost.Upload,
        fileName: String,
        length: Long,
        onAnswering: () -> Unit = {},
        body: (OutputStream) -> Unit,
    ): String {
        val raw = req.body == PortalHost.Body.RAW
        val boundary = "filet" + PortalCrypto.keyText(PortalCrypto.newKey()).filter { it.isLetterOrDigit() }.take(24)
        val head = if (raw) ByteArray(0) else buildString {
            for ((k, v) in req.fields) {
                append("--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n")
            }
            append("--$boundary\r\nContent-Disposition: form-data; name=\"${req.fileField}\"; filename=\"$fileName\"\r\n")
            append("Content-Type: application/octet-stream\r\n\r\n")
        }.toByteArray()
        val tail = if (raw) ByteArray(0) else "\r\n--$boundary--\r\n".toByteArray()
        val target = if (raw) rawTarget(req.url, fileName, newBin()) else req.url
        val conn = (URL(target).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            // 20 seconds for a free host. fair
            connectTimeout = 20_000
            readTimeout = 180_000
            setFixedLengthStreamingMode(head.size + length + tail.size)
            setRequestProperty("Content-Type", if (raw) "application/octet-stream" else "multipart/form-data; boundary=$boundary")
            setRequestProperty("User-Agent", AGENT)
        }
        val watch = StallWatch(abort = { runCatching { conn.disconnect() } })
        return cutOnCancel({ conn.disconnect() }) {
            try {
                BufferedOutputStream(watch.watching(conn.outputStream), 64 * 1024).use { out ->
                    out.write(head)
                    body(out)
                    out.write(tail)
                }
                watch.answering()
                onAnswering()
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.use { read(it, 64 * 1024) }.orEmpty()
                // 2xx or get lost
                if (code !in 200..299) throw HttpStatusException(code, "the host answered $code")
                text
            } catch (e: IOException) {
                if (watch.stalled) throw watch.why().apply { initCause(e) }
                throw e
            } finally {
                watch.close()
                conn.disconnect()
            }
        }
    }

    /**
     * [template]'s address for a [PortalHost.Body.RAW] upload: `{name}` made [fileName] and `{bin}`
     * made [bin]. Both are encoded as one path part each, so neither can reach past its own.
     */
    fun rawTarget(template: String, fileName: String, bin: String): String =
        template.replace("{bin}", part(bin)).replace("{name}", part(fileName))

    private fun part(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /**
     * A new folder name for a host that keeps files in folders the first upload makes (filebin's
     * bins): 20 random lower-case letters and digits, which say nothing and cannot be guessed.
     */
    fun newBin(): String {
        val rnd = java.security.SecureRandom()
        val abc = "abcdefghijklmnopqrstuvwxyz0123456789"
        return String(CharArray(20) { abc[rnd.nextInt(abc.length)] })
    }

    /** Download [url] into [read]; returns what [read] returns. Throws on anything but a 2xx. */
    fun <T> fetch(url: String, read: (InputStream) -> T): T {
        if (!PortalHost.anyOwns(url)) throw IOException("not a Portal host")
        val conn = answered(url, 20_000, 60_000)
        try {
            if (conn.responseCode !in 200..299) throw IOException("the host answered ${conn.responseCode}")
            return conn.inputStream.use(read)
        } finally {
            conn.disconnect()
        }
    }

    /** [url]'s bytes, up to [limit]; null when the host no longer has it. */
    fun fetchBytes(url: String, limit: Long): ByteArray? {
        val conn = answered(url, 20_000, 60_000)
        try {
            val code = conn.responseCode
            if (code == 404 || code == 410) return null
            if (code !in 200..299) throw IOException("the host answered $code")
            return conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > limit) throw IOException("too large to be a Portal list")
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * How [url]'s host answers a read of its first [PortalCheck.HEAD] bytes, for a check. Never
     * more than those bytes are read, whatever the host sends. Identity encoding, so a length is
     * the file's and not a compressed one.
     */
    fun peek(url: String): PortalCheck.Peek {
        if (!PortalHost.anyOwns(url)) throw IOException("not a Portal host")
        // A host read by POST ignores the range and sends the whole file; only the head is read.
        val conn = answered(
            url, PortalCheck.TIMEOUT_MS, PortalCheck.TIMEOUT_MS,
            mapOf("Range" to "bytes=0-${PortalCheck.HEAD - 1}", "Accept-Encoding" to "identity"),
        )
        try {
            val code = conn.responseCode
            val first = if (code in 200..299) conn.inputStream.use { input ->
                val buf = ByteArray(PortalCheck.HEAD)
                var got = 0
                while (got < buf.size) {
                    val n = input.read(buf, got, buf.size - got)
                    if (n < 0) break
                    got += n
                }
                buf.copyOf(got)
            } else ByteArray(0)
            return PortalCheck.Peek(code, conn.getHeaderField("Content-Range"), conn.contentLengthLong, first)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * A read of [url], its answer begun: the connection once its status is in, made the way the
     * host gives files back ([PortalHost.reads]), with [extra] headers such as a range.
     *
     * Bug identified here: every read was a GET, and two hosts answer a GET of a file's address
     * with a page. temp.sh gives the file only to a POST, and filebin.net shows a notice the first
     * time with a cookie to come back with. A piece read that way is a web page in the file's
     * place, which Check calls gone and a download fails on.
     *
     * [host] is the host whose shape is used: the one [url] is on, or a stand-in for a local server.
     */
    internal fun answered(
        url: String,
        connectMs: Int,
        readMs: Int,
        extra: Map<String, String> = emptyMap(),
        host: PortalHost? = PortalHost.entries.firstOrNull { it.owns(url) },
    ): HttpURLConnection {
        val how = host?.reads ?: PortalHost.Read.GET
        fun once(): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectMs
            readTimeout = readMs
            setRequestProperty("User-Agent", AGENT)
            for ((k, v) in extra) setRequestProperty(k, v)
            if (how == PortalHost.Read.GET_AFTER_NOTICE) host?.let { notices[it] }?.let { setRequestProperty("Cookie", it) }
            if (how == PortalHost.Read.POST) {
                requestMethod = "POST"
                doOutput = true
                setFixedLengthStreamingMode(0)
                outputStream.close()
            }
        }
        val first = once()
        first.responseCode
        if (how != PortalHost.Read.GET_AFTER_NOTICE || host == null) return first
        val cookie = noticeCookie(first.responseCode, first.contentType, first.headerFields) ?: return first
        first.disconnect()
        notices[host] = cookie
        return once().also { it.responseCode }
    }

    /**
     * The cookie to come back with when an answer is a notice page instead of the file: a 200 page
     * that sets cookies. Null for any other answer, the file itself among them.
     */
    fun noticeCookie(code: Int, contentType: String?, headers: Map<String?, List<String>>): String? {
        if (code != 200 || contentType?.startsWith("text/html", ignoreCase = true) != true) return null
        val set = headers.entries.filter { it.key.equals("Set-Cookie", ignoreCase = true) }.flatMap { it.value }
        return set.map { it.substringBefore(';').trim() }.filter { '=' in it }.joinToString("; ").ifEmpty { null }
    }

    private fun read(input: InputStream, limit: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        while (out.size() < limit) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toString("UTF-8")
    }
}
