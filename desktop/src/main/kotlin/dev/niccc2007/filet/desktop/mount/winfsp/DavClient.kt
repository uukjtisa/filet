package dev.niccc2007.filet.desktop.mount.winfsp

import dev.niccc2007.filet.desktop.mount.DavTarget
import dev.niccc2007.filet.desktop.mount.Probe
import dev.niccc2007.filet.desktop.mount.Space
import dev.niccc2007.filet.vfs.DavNames
import dev.niccc2007.filet.vfs.HttpDigest
import dev.niccc2007.filet.webdav.DavResume
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocketFactory
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants

/** One thing in a folder of the share. */
internal data class Item(val name: String, val isDir: Boolean, val size: Long, val mtime: Long)

/** The share answered and said no, with its HTTP [status]. Not worth trying again. */
internal class Refused(val status: Int) : IOException("HTTP $status")

/**
 * The share a drive shows, spoken to directly over HTTP.
 *
 * `java.net.http` for everything but an upload. An upload is a socket of its own ([Put]), because
 * the drive has to push bytes as a program writes them, see a refusal while it still is, and know
 * exactly how far it got when the connection drops.
 *
 * [target] can change under it: a phone that comes back on another address is followed without the
 * drive going away, and whatever was waiting on it carries on.
 */
internal class DavClient(@Volatile var target: DavTarget) {

    /** Told of each block of a file as it is sent (`true`) or arrives, with the file's path in the share. */
    @Volatile var onBytes: (rel: String, bytes: Int, out: Boolean) -> Unit = { _, _, _ -> }

    private val http: HttpClient = HttpClient.newBuilder()
        // Plain HTTP/1.1: the default offers an upgrade to 2 on every request, which the share has no use for.
        .version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(CONNECT_S))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    /** The share's sign-in challenge, kept so that only the first request is answered with a 401. */
    @Volatile private var challenge: Map<String, String>? = null
    private val count = AtomicInteger()

    private fun path(rel: String): String = URI(target.url).rawPath + DavNames.encodePath(rel)

    private fun uri(path: String): URI = URI(target.url).let { URI("${it.scheme}://${it.rawAuthority}$path") }

    private fun authorization(method: String, path: String): String? {
        val t = target
        val c = challenge ?: return null
        if (t.user.isEmpty()) return null
        return HttpDigest.answer(method, path, t.user, t.password, c, count.incrementAndGet(), "f11e7")
    }

    private fun <T> send(
        method: String,
        path: String,
        body: HttpRequest.BodyPublisher = HttpRequest.BodyPublishers.noBody(),
        headers: List<Pair<String, String>> = emptyList(),
        handler: HttpResponse.BodyHandler<T>,
        timeoutS: Long = ANSWER_S,
    ): HttpResponse<T> {
        fun once(): HttpResponse<T> = http.send(
            HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(timeoutS)).apply {
                for ((k, v) in headers) header(k, v)
                authorization(method, path)?.let { header("Authorization", it) }
            }.method(method, body).build(),
            handler,
        )
        val first = once()
        if (first.statusCode() != 401 || target.user.isEmpty()) return first
        challenge = first.headers().allValues("WWW-Authenticate").firstNotNullOfOrNull { HttpDigest.parse(it) } ?: return first
        (first.body() as? InputStream)?.close()
        return once()
    }

    private fun discard() = HttpResponse.BodyHandlers.discarding()

    /** Everything in the folder [rel]. */
    fun list(rel: String): List<Item> {
        val p = path(rel)
        val r = send(
            "PROPFIND", if (p.endsWith("/")) p else "$p/", HttpRequest.BodyPublishers.ofString(ALLPROP),
            listOf("Depth" to "1", "Content-Type" to XML), HttpResponse.BodyHandlers.ofInputStream(), timeoutS = 60,
        )
        r.body().use { body ->
            if (r.statusCode() != 207) throw Refused(r.statusCode())
            return Multistatus.read(body, skip = p)
        }
    }

    /** What [rel] is, or null when the share has nothing there. */
    fun stat(rel: String): Item? {
        val r = send(
            "PROPFIND", path(rel), HttpRequest.BodyPublishers.ofString(ALLPROP),
            listOf("Depth" to "0", "Content-Type" to XML), HttpResponse.BodyHandlers.ofInputStream(),
        )
        r.body().use { body ->
            if (r.statusCode() == 404) return null
            if (r.statusCode() != 207) throw Refused(r.statusCode())
            return Multistatus.read(body, skip = null).firstOrNull()
        }
    }

    /** The phone's own space, which is what the drive shows. Null when the share doesn't say. */
    fun space(): Space? {
        val r = send(
            "PROPFIND", path(""), HttpRequest.BodyPublishers.ofString(QUOTA),
            listOf("Depth" to "0", "Content-Type" to XML), HttpResponse.BodyHandlers.ofString(),
        )
        if (r.statusCode() != 207) throw Refused(r.statusCode())
        return Probe.parseSpace(r.body())
    }

    /** Whether the share takes writes: a read-only one refuses a lock. Nothing is made by asking. */
    fun writable(): Boolean {
        val p = path(LOCK_NAME)
        val r = send("LOCK", p, HttpRequest.BodyPublishers.ofString(LOCK), listOf("Content-Type" to XML, "Timeout" to "Second-5"), discard())
        r.headers().firstValue("Lock-Token").ifPresent { token ->
            runCatching { send("UNLOCK", p, headers = listOf("Lock-Token" to token), handler = discard()) }
        }
        return r.statusCode() != 403
    }

    /** The bytes of [rel] from [from] up to [until], as they arrive. */
    fun read(rel: String, from: Long, until: Long): InputStream {
        var asked = false
        while (true) {
            val p = path(rel)
            val w = wire()
            val head = try {
                w.out.write(
                    (
                        "GET $p HTTP/1.1\r\nHost: ${URI(target.url).rawAuthority}\r\nRange: bytes=$from-${until - 1}\r\n" +
                            (authorization("GET", p)?.let { "Authorization: $it\r\n" } ?: "") + "\r\n"
                        ).toByteArray(),
                )
                w.out.flush()
                w.head()
            } catch (e: IOException) {
                w.close()
                // A kept connection can have been let go by the other side meanwhile: once more, on a new one.
                if (w.reused) continue
                throw e
            }
            if (head.status == 401 && !asked && target.user.isNotEmpty()) {
                asked = true
                w.skip(head.length)
                keep(w, head)
                continue
            }
            // A whole-file answer to a range is right only from the first byte.
            if (head.status != 206 && !(head.status == 200 && from == 0L)) { w.close(); throw Refused(head.status) }
            return Body(w, head, rel)
        }
    }

    /** One answer's bytes. Read to the end, its connection is kept for the next request. */
    private inner class Body(private val w: Wire, private val head: Wire.Head, private val rel: String) : InputStream() {
        private var left = head.length
        private var closed = false

        override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = w.input.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw IOException("The connection closed part-way")
            left -= n
            onBytes(rel, n, false)
            return n
        }

        override fun close() {
            if (closed) return
            closed = true
            if (left == 0L) keep(w, head) else w.close()
        }
    }

    fun makeFolder(rel: String) = done(send("MKCOL", path(rel), handler = discard()).statusCode())

    fun delete(rel: String) = done(send("DELETE", path(rel), handler = discard(), timeoutS = 120).statusCode())

    /** Move [from] to [to]; an item already at [to] is replaced only with [overwrite] (else 412, [Refused]). */
    fun move(from: String, to: String, overwrite: Boolean = false) = done(
        send(
            "MOVE", path(from), headers = listOf("Destination" to uri(path(to)).toString(), "Overwrite" to if (overwrite) "T" else "F"),
            handler = discard(), timeoutS = 120,
        ).statusCode(),
    )

    private fun done(status: Int) { if (status !in 200..299) throw Refused(status) }

    /** How much of the upload [key] into [folder] has arrived, or null when there is no part. */
    fun partSize(folder: String, key: String): Long? {
        val r = send("HEAD", path(part(folder, key)), handler = discard())
        return when (r.statusCode()) {
            200 -> r.headers().firstValueAsLong("Content-Length").let { if (it.isPresent) it.asLong else 0L }
            404 -> null
            else -> throw Refused(r.statusCode())
        }
    }

    fun part(folder: String, key: String): String =
        (if (folder.isEmpty()) "" else "$folder/") + DavResume.partName(key)

    // ── uploads ──

    /** One connection to the share, with what has been read ahead on it. */
    internal class Wire(val socket: Socket, val endpoint: String) {
        class Head(val status: Int, val length: Long, val close: Boolean, val challenge: Map<String, String>?)

        val input = BufferedInputStream(socket.getInputStream(), 64 * 1024)
        val out = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
        var reused = false
        var idleSince = 0L

        private fun line(): String? {
            val b = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0) return if (b.isEmpty()) null else b.toString()
                if (c == '\n'.code) return b.toString().trimEnd('\r')
                b.append(c.toChar())
            }
        }

        /** The status line and headers of the next answer. */
        fun head(): Head {
            val status = line()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: throw IOException("The connection closed before an answer")
            var close = false
            var length = 0L
            var challenge: Map<String, String>? = null
            while (true) {
                val l = line() ?: break
                if (l.isEmpty()) break
                val value = l.substringAfter(':').trim()
                when (l.substringBefore(':').trim().lowercase()) {
                    "connection" -> close = value.equals("close", true)
                    "content-length" -> length = value.toLongOrNull() ?: 0L
                    "www-authenticate" -> HttpDigest.parse(value)?.let { challenge = it }
                }
            }
            return Head(status, length, close, challenge)
        }

        fun skip(length: Long) { var left = length; while (left > 0) { val n = input.skip(left); if (n <= 0) break; left -= n } }

        fun close() { runCatching { socket.close() } }
    }

    private val idle = ArrayDeque<Wire>()

    private fun wire(): Wire {
        val t = target
        val endpoint = "${t.host}:${t.port}"
        while (true) {
            val kept = synchronized(idle) { idle.removeLastOrNull() } ?: break
            if (kept.endpoint == endpoint && System.nanoTime() - kept.idleSince < REUSE_NS) return kept.apply { reused = true }
            kept.close()
        }
        val s = if (t.secure) SSLSocketFactory.getDefault().createSocket() else Socket()
        s.tcpNoDelay = true
        s.keepAlive = true
        s.sendBufferSize = SEND_BUFFER
        s.soTimeout = ANSWER_MS
        s.connect(InetSocketAddress(t.host.trim('[', ']'), t.port), (CONNECT_S * 1000).toInt())
        return Wire(s, endpoint)
    }

    /** Done with [w] after [head]: kept for the next request, unless the share is closing it. */
    private fun keep(w: Wire, head: Wire.Head) {
        head.challenge?.let { challenge = it }
        if (head.close) return w.close()
        w.socket.soTimeout = ANSWER_MS
        w.idleSince = System.nanoTime()
        val over = synchronized(idle) { idle.addLast(w); if (idle.size > KEPT) idle.removeFirst() else null }
        over?.close()
    }

    /**
     * Start sending [rel] from byte [from]. [total] is the whole file's size, or null while the
     * program writing it hasn't said; the body then goes in chunks.
     */
    fun put(rel: String, key: String, from: Long, total: Long?): Put {
        val p = path(rel)
        val w = wire()
        try {
            w.out.write(buildString {
                append("PUT ").append(p).append(" HTTP/1.1\r\nHost: ").append(URI(target.url).rawAuthority).append("\r\n")
                append(DavResume.KEY_HEADER).append(": ").append(key).append("\r\n")
                if (total != null) {
                    append("Content-Length: ").append(total - from).append("\r\n")
                    if (from > 0) append("Content-Range: bytes $from-${total - 1}/$total\r\n")
                } else {
                    append("Transfer-Encoding: chunked\r\n")
                    if (from > 0) append("Content-Range: bytes $from-*/*\r\n")
                }
                authorization("PUT", p)?.let { append("Authorization: ").append(it).append("\r\n") }
                append("\r\n")
            }.toByteArray())
            w.out.flush()
            return Put(w, chunked = total == null, rel)
        } catch (e: IOException) {
            w.close()
            throw e
        }
    }

    /** An upload on its way. Not shared between threads. */
    inner class Put internal constructor(private val w: Wire, private val chunked: Boolean, private val rel: String) {

        fun write(b: ByteArray, off: Int, len: Int) {
            if (len == 0) return
            if (chunked) w.out.write((Integer.toHexString(len) + "\r\n").toByteArray())
            w.out.write(b, off, len)
            if (chunked) w.out.write(CRLF)
            w.out.flush()
            onBytes(rel, len, true)
        }

        /** The whole body is sent: what the share says to it. */
        fun finish(): Int {
            if (chunked) w.out.write("0\r\n\r\n".toByteArray())
            w.out.flush()
            w.socket.soTimeout = 120_000
            return settled(w.head())
        }

        /** A refusal the share sent before it had the whole body, when a write has just failed. */
        fun refusal(): Int? = runCatching { w.socket.soTimeout = 500; w.head().also { h -> h.challenge?.let { challenge = it }; w.close() }.status }.getOrNull()

        private fun settled(h: Wire.Head): Int {
            w.skip(h.length)
            if (h.status in 200..299) keep(w, h) else { h.challenge?.let { challenge = it }; w.close() }
            return h.status
        }

        fun cut() = w.close()
    }

    companion object {
        private const val CONNECT_S = 5L
        private const val ANSWER_S = 20L
        // 20 seconds then the phone is dead to me
        private const val ANSWER_MS = 20_000
        private const val KEPT = 3
        private const val SEND_BUFFER = 1 shl 20
        /** Well inside the shortest time a share keeps a quiet connection open. */
        private const val REUSE_NS = 3_000_000_000L
        private const val XML = "application/xml; charset=utf-8"
        private const val LOCK_NAME = ".filet-writable"
        private val CRLF = "\r\n".toByteArray()
        private const val ALLPROP = """<?xml version="1.0" encoding="utf-8"?><D:propfind xmlns:D="DAV:"><D:allprop/></D:propfind>"""
        private const val QUOTA = """<?xml version="1.0" encoding="utf-8"?><D:propfind xmlns:D="DAV:"><D:prop><D:quota-used-bytes/><D:quota-available-bytes/></D:prop></D:propfind>"""
        private const val LOCK = """<?xml version="1.0" encoding="utf-8"?><D:lockinfo xmlns:D="DAV:"><D:lockscope><D:exclusive/></D:lockscope><D:locktype><D:write/></D:locktype><D:owner>Filet Desktop</D:owner></D:lockinfo>"""
    }
}

/** A `207 Multi-Status` folder listing, read as it arrives. */
internal object Multistatus {
    private val xml: XMLInputFactory = XMLInputFactory.newInstance().apply {
        // A listing needs neither, and both are ways for a document to make its reader fetch things.
        setProperty(XMLInputFactory.SUPPORT_DTD, false)
        setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
        setProperty(XMLInputFactory.IS_COALESCING, true)
    }
    private val DATE = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)

    /** [skip] is the folder's own encoded path, which a listing of it also answers for. */
    fun read(body: InputStream, skip: String?): List<Item> {
        val own = skip?.let { DavNames.decodeHref(it).trimEnd('/') }
        val out = ArrayList<Item>()
        val r = xml.createXMLStreamReader(body)
        var href = ""
        var dir = false
        var size = 0L
        var mtime = 0L
        while (r.hasNext()) when (r.next()) {
            XMLStreamConstants.START_ELEMENT -> when (r.localName.lowercase()) {
                "response" -> { href = ""; dir = false; size = 0; mtime = 0 }
                "href" -> if (href.isEmpty()) href = r.elementText.trim()
                "collection" -> dir = true
                "getcontentlength" -> size = r.elementText.trim().toLongOrNull() ?: 0
                "getlastmodified" -> mtime = runCatching { ZonedDateTime.parse(r.elementText.trim(), DATE).toInstant().toEpochMilli() }.getOrDefault(0)
            }
            XMLStreamConstants.END_ELEMENT -> if (r.localName.equals("response", true)) {
                val full = DavNames.decodeHref(href).substringAfter("://").let { if (it.startsWith("/")) it else "/" + it.substringAfter('/', it) }.trimEnd('/')
                val name = full.substringAfterLast('/')
                if (name.isNotEmpty() && full != own) out += Item(name, dir, if (dir) 0 else size, mtime)
            }
        }
        return out
    }
}
