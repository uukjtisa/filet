package dev.niccc2007.filet.vfs

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * HTTP Digest sign-in (RFC 7616, MD5, `qop="auth"`), both ends: the server that challenges and
 * checks, and the client that answers.
 *
 * ## Why Digest and not Basic
 *
 * A Filet share is served over plain HTTP on the local network. Basic sends the password in the
 * clear on every request, and Windows' own WebDAV client (the drive `net use` maps) refuses
 * Basic over plain HTTP unless a registry value is changed (`BasicAuthLevel`). Digest is what
 * that client answers over plain HTTP out of the box: checked against the real client, which
 * answered a Digest challenge with `algorithm=MD5, qop="auth"` - the vector in `HttpDigestTest`
 * is its answer. The password itself never crosses the network, and the server stores only
 * [ha1], never the password.
 *
 * ## The nonce is stateless
 *
 * A nonce is the time it was made plus an HMAC of that time under a secret only this server
 * knows ([nonce], [genuine]), so there is no table to grow, prune or lose. Windows opens a new
 * connection per request and re-asks with `nc=00000001` each time, so the count is not used to
 * refuse a replay; the uri check ([check]) is what stops a captured answer from being reused
 * for another file.
 */
object HttpDigest {
    /** Fixed: [ha1] folds it in, so a stored sign-in is only valid under this realm. */
    const val REALM = "Filet"

    /** `MD5(user:realm:password)`, lowercase hex: what a share keeps instead of the password. */
    fun ha1(user: String, password: String): String = md5("$user:$REALM:$password")

    /** A fresh nonce under [secret], made at [now] (milliseconds). */
    fun nonce(secret: ByteArray, now: Long): String {
        val at = now.toString(16)
        return "$at.${mac(secret, at)}"
    }

    /** Whether [nonce] was made by [nonce] under this same [secret]. */
    fun genuine(secret: ByteArray, nonce: String): Boolean {
        val dot = nonce.indexOf('.')
        // a signature with no dot. fake
        if (dot <= 0) return false
        return same(mac(secret, nonce.substring(0, dot)), nonce.substring(dot + 1))
    }

    /** The `WWW-Authenticate` value a refusal carries. [stale]: the answer was right, the nonce old. */
    fun challenge(nonce: String, stale: Boolean = false): String =
        "Digest realm=\"$REALM\", qop=\"auth\", algorithm=MD5, nonce=\"$nonce\"" +
            if (stale) ", stale=true" else ""

    /**
     * The parameters of a `Digest ...` header (`Authorization` or `WWW-Authenticate`), names
     * lowercased, or null when it is not Digest. Values may be quoted, and a quoted value may
     * hold commas.
     */
    fun parse(header: String?): Map<String, String>? {
        val h = header?.trim() ?: return null
        if (!h.regionMatches(0, "Digest", 0, 6, ignoreCase = true)) return null
        if (h.length > 6 && !h[6].isWhitespace()) return null
        val out = HashMap<String, String>()
        var i = 6
        // parsing headers with quotes in them. pain
        while (i < h.length) {
            while (i < h.length && (h[i] == ',' || h[i].isWhitespace())) i++
            val eq = h.indexOf('=', i)
            if (eq < 0) break
            val name = h.substring(i, eq).trim().lowercase()
            i = eq + 1
            val value: String
            if (i < h.length && h[i] == '"') {
                val sb = StringBuilder()
                i++
                while (i < h.length && h[i] != '"') {
                    if (h[i] == '\\' && i + 1 < h.length) i++
                    sb.append(h[i])
                    i++
                }
                i++
                value = sb.toString()
            } else {
                val end = h.indexOf(',', i).let { if (it < 0) h.length else it }
                value = h.substring(i, end).trim()
                i = end
            }
            if (name.isNotEmpty()) out[name] = value
        }
        return out
    }

    enum class Verdict { OK, STALE, NO }

    /**
     * The server's check of an `Authorization` header for one request.
     *
     * @param target the request line's target, exactly as sent: the answer must be for this
     *   uri, or an answer captured for one file opens every other.
     * @param ha1 the share's stored [ha1]; [user] its user name.
     */
    fun check(
        method: String,
        target: String,
        authorization: String?,
        user: String,
        ha1: String,
        secret: ByteArray,
    ): Verdict {
        val p = parse(authorization) ?: return Verdict.NO
        val nonce = p["nonce"] ?: return Verdict.NO
        val uri = p["uri"] ?: return Verdict.NO
        val response = p["response"] ?: return Verdict.NO
        if (p["username"] != user || p["realm"] != REALM) return Verdict.NO
        val algorithm = p["algorithm"]
        if (algorithm != null && !algorithm.equals("MD5", ignoreCase = true)) return Verdict.NO
        if (uri != target && DavNames.decodeHref(uri) != DavNames.decodeHref(target)) return Verdict.NO
        val qop = p["qop"]
        val expected = when (qop) {
            null -> md5("$ha1:$nonce:${md5("$method:$uri")}")
            "auth" -> {
                val nc = p["nc"] ?: return Verdict.NO
                val cnonce = p["cnonce"] ?: return Verdict.NO
                md5("$ha1:$nonce:$nc:$cnonce:auth:${md5("$method:$uri")}")
            }
            else -> return Verdict.NO
        }
        if (!same(expected, response.lowercase())) return Verdict.NO
        // A right answer to a nonce this server did not make (it restarted since): ask again
        // with stale=true, so the client retries without asking anyone for the password.
        return if (genuine(secret, nonce)) Verdict.OK else Verdict.STALE
    }

    /**
     * The client's `Authorization` value for one request, answering [challenge] (parsed
     * `WWW-Authenticate`). [nc] counts the requests made with this nonce, from 1.
     */
    fun answer(
        method: String,
        uri: String,
        user: String,
        password: String,
        challenge: Map<String, String>,
        nc: Int,
        cnonce: String,
    ): String {
        val realm = challenge["realm"].orEmpty()
        val nonce = challenge["nonce"].orEmpty()
        val auth = challenge["qop"]?.split(',')?.map { it.trim() }?.contains("auth") == true
        val ha1 = md5("$user:$realm:$password")
        val ha2 = md5("$method:$uri")
        val ncHex = "%08x".format(nc)
        val response = if (auth) md5("$ha1:$nonce:$ncHex:$cnonce:auth:$ha2") else md5("$ha1:$nonce:$ha2")
        return buildString {
            append("Digest username=\"").append(quote(user)).append('"')
            append(", realm=\"").append(quote(realm)).append('"')
            append(", nonce=\"").append(quote(nonce)).append('"')
            append(", uri=\"").append(quote(uri)).append('"')
            append(", algorithm=MD5")
            append(", response=\"").append(response).append('"')
            challenge["opaque"]?.let { append(", opaque=\"").append(quote(it)).append('"') }
            if (auth) append(", qop=auth, nc=").append(ncHex).append(", cnonce=\"").append(cnonce).append('"')
        }
    }

    /** Which scheme a `WWW-Authenticate` value offers, Digest first: "Digest", "Basic" or null. */
    fun scheme(wwwAuthenticate: List<String>): String? = when {
        wwwAuthenticate.any { it.trim().startsWith("Digest", ignoreCase = true) } -> "Digest"
        wwwAuthenticate.any { it.trim().startsWith("Basic", ignoreCase = true) } -> "Basic"
        else -> null
    }

    private fun quote(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun mac(secret: ByteArray, text: String): String {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(secret, "HmacSHA256"))
        return m.doFinal(text.toByteArray(Charsets.UTF_8)).take(16).joinToString("") { "%02x".format(it) }
    }

    /** Constant time, so the answer cannot be guessed a character at a time. */
    private fun same(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
}
