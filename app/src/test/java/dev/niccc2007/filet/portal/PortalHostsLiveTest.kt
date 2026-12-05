package dev.niccc2007.filet.portal

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * A real round trip on each host added on 2026-12-05, through the code a send, a download and a
 * check use: the upload, the link read from the answer, the read back, the same bytes, and the
 * check's verdict on the piece. It puts 4 KiB of random bytes on public hosts, so it runs only
 * when asked for:
 *
 *     FILET_LIVE_HOSTS=1 ./gw.sh :app:testGithubDebugUnitTest --tests "*PortalHostsLiveTest*"
 *
 * A host this network cannot find by name is said as such and not failed: that is the network's
 * answer, and a send leaves the host for it (PortalUpload.notFound).
 */
class PortalHostsLiveTest {

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test
    fun `each new host gives back the bytes it took, and its piece checks as there`() {
        assumeTrue("live hosts are tried only with FILET_LIVE_HOSTS=1", System.getenv("FILET_LIVE_HOSTS") == "1")
        val hosts = listOf(PortalHost.CURLBY, PortalHost.FILEBIN, PortalHost.TEMPSH, PortalHost.CATBOX, PortalHost.EASYSEND)
        val lines = ArrayList<String>()
        val failed = ArrayList<String>()
        for (h in hosts) {
            // Sealed pieces start with the magic; the rest is noise, so the check reads it as a piece.
            val bytes = PortalCrypto.MAGIC + ByteArray(4096 - PortalCrypto.MAGIC.size).also { SecureRandom().nextBytes(it) }
            val sha = sha256(bytes)
            try {
                val text = runBlocking { PortalHttp.upload(h.request(), "rt" + h.pieceExt, bytes.size.toLong()) { it.write(bytes) } }
                val link = h.answer(text) ?: error("no link in the answer: ${text.take(300)}")
                val back = PortalHttp.fetchBytes(link, bytes.size + 1L) ?: error("$link answered 404 at once")
                val peek = PortalHttp.peek(link)
                val check = PortalCheck.verdict(h, peek, bytes.size.toLong())
                val same = sha256(back) == sha
                lines += "${h.label}: up, $link, down ${back.size} bytes, sha256 ${if (same) "same" else "DIFFERENT"} $sha, " +
                    "check answer ${peek.code} ${peek.contentRange ?: "-"} -> ${check.found}${check.why.let { if (it.isEmpty()) "" else " ($it)" }}"
                if (!same || check.found != Found.THERE) failed += h.label
            } catch (e: Exception) {
                if (PortalUpload.notFound(e)) {
                    lines += "${h.label}: ${PortalUpload.unfoundLine(h.label)} (${e.javaClass.simpleName}: ${e.message})"
                } else {
                    lines += "${h.label}: FAILED ${e.javaClass.simpleName}: ${e.message}"
                    failed += h.label
                }
            }
        }
        lines.forEach { println("LIVE $it") }
        assertTrue("failed: $failed\n" + lines.joinToString("\n"), failed.isEmpty())
    }
}
