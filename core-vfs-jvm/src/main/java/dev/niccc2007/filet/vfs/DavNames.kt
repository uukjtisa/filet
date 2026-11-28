package dev.niccc2007.filet.vfs

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * How a WebDAV client writes a name into a URL and reads one back out of an `<href>`.
 *
 * Here rather than inside the client so the whole round trip (server href, client read, client
 * request, server read) is one test against the server's own code (DavNamesRoundTripTest in
 * core-dav). A name that does not survive it is a file the phone lists and then cannot open,
 * rename or delete.
 */
object DavNames {

    /** One path segment, percent-encoded. A space is `%20`, never `+`, which is form encoding. */
    fun encodeSegment(name: String): String = URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    /** A remote path ("/a/b c/d.txt") as the encoded path of a URL. */
    fun encodePath(remote: String): String =
        remote.trim('/').split('/').filter { it.isNotEmpty() }.joinToString("/") { encodeSegment(it) }

    /**
     * An href's path, decoded once. `URLDecoder` reads "+" as a space, which is form encoding and
     * not a path's: a server that leaves "+" bare (most do) would list "a+b.txt" as "a b.txt".
     */
    fun decodeHref(href: String): String =
        runCatching { URLDecoder.decode(href.replace("+", "%2B"), "UTF-8") }.getOrDefault(href)
}

/**
 * The other device refused, and said why in words to show: a file in use by another program
 * there, or read-only. Carried as the cause of the [VfsException] the refusal raises.
 */
class RemoteRefusal(message: String) : java.io.IOException(message)
