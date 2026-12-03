package dev.niccc2007.filet.portal

import org.json.JSONArray
import org.json.JSONObject

/** One stretch of one file, sealed as its own blob, and the hosts to try for it in order. */
data class PlanPart(val file: Int, val offset: Long, val length: Long, val hosts: List<PortalHost>)

/**
 * How a send is spread over the hosts.
 *
 * Every file is cut into parts no bigger than the largest host takes. Each part tries the hosts in
 * the order given, longest-keeping first (Portal.usable), and only the ones it fits on; the
 * upload's per-host limit (PortalUpload.PER_HOST) is what spreads a send over them. Scatter cuts
 * every file small and deals the pieces over all hosts, so no host holds even the ciphertext of a
 * whole file.
 *
 * Bug identified here: parts were dealt round all the hosts in turn, so the second file of a send
 * went to a host whose files a browser is not allowed to read. Filet opened the link fine, and the
 * Portal page in a browser - the page somebody without Filet gets - said it could not reach the
 * file. A link is opened in a browser as often as in Filet, so a host the page can read comes
 * first for every part, and the others are where a part goes when that host refuses it. Scatter
 * still deals over every host: spreading is what it is for, and the page reads the pieces on
 * hosts it cannot read directly through the relay (site/relay).
 *
 * Decision: since the relay, the page reads every host, so a part no longer goes to a readable
 * host first. It goes to the host that keeps it longest, because with no time to choose that is
 * what decides how long the file lasts. The list a link opens still goes to a readable host first
 * ([listOrder]), so the page opens it without the relay.
 */
object PortalPlan {
    /** A scattered piece: small enough that every host takes it, large enough not to be thousands. */
    const val SCATTER_PART = 8L * 1024 * 1024

    /**
     * The largest piece out of Scatter. A piece is the unit a failure costs: a connection lost
     * near the end of a 1 GB piece sent the whole gigabyte again, on another try or another host.
     * Capped, a failure costs at most this, and the hosts that take this much (most) still take
     * every piece.
     */
    const val MAX_PIECE = 256L * 1024 * 1024

    fun plan(sizes: List<Long>, hosts: List<PortalHost>, scatter: Boolean): List<PlanPart> {
        if (hosts.isEmpty()) return emptyList()
        val biggest = hosts.maxOf { PortalCrypto.plainFitting(it.maxBytes) }
        val smallest = hosts.minOf { PortalCrypto.plainFitting(it.maxBytes) }
        val cut = if (scatter) minOf(SCATTER_PART, smallest) else minOf(MAX_PIECE, biggest)
        var turn = 0
        val out = ArrayList<PlanPart>()
        fun inTurn(group: List<PortalHost>): List<PortalHost> =
            if (group.isEmpty()) emptyList() else group.indices.map { group[(turn + it) % group.size] }
        sizes.forEachIndexed { file, size ->
            var offset = 0L
            do {
                val length = minOf(cut, (size - offset).coerceAtLeast(0))
                val sealed = PortalCrypto.sealedSize(length)
                // This turn's host first, then the rest in turn; only hosts the part fits on. Out
                // of scatter, the hosts a browser can read from come before the rest.
                val order = (if (scatter) inTurn(hosts) else hosts)
                    .filter { it.maxBytes >= sealed }
                out += PlanPart(file, offset, length, order)
                turn++
                offset += length
            } while (offset < size)
        }
        return out
    }

    /** Refusals after which a host is tried last for the rest of a send. */
    const val GIVE_UP = 2

    /**
     * [hosts] in the order to try them now, given how often each has refused in this send.
     *
     * Bug identified here: a host that had stopped taking uploads was asked again for every part,
     * and a scattered send deals it a part in turn, so a send of two hundred pieces made two
     * hundred doomed requests before each piece went elsewhere. A host that has refused [GIVE_UP]
     * times is moved to the end rather than dropped, so a send whose other hosts fail too still
     * tries it. So is a host in [tired], one that failed a test shortly before the send
     * ([HostTest.tiredNow]): it starts the send where a host that refused twice would be.
     */
    fun tryOrder(hosts: List<PortalHost>, refused: Map<PortalHost, Int>, tired: Set<PortalHost> = emptySet()): List<PortalHost> {
        val (live, back) = hosts.partition { (refused[it] ?: 0) < GIVE_UP && it !in tired }
        return live + back
    }

    /**
     * Where the list of files is offered, in order: the hosts a web page can read from first, even
     * one that refused a piece of this send, then the rest in [tryOrder].
     *
     * Bug identified here: the list went to the first two hosts of [tryOrder], so once Litterbox
     * had refused twice it went last, and the list landed on hosts a page is not allowed to read.
     * The link then opened in Filet and failed in a browser, the place a link without Filet is
     * opened. The list is a few hundred bytes; offering it to Litterbox once more costs nothing.
     * A readable host that failed a test just now ([tired]) is not offered it first: a dead host
     * costs the whole wait for its answer.
     */
    fun listOrder(hosts: List<PortalHost>, refused: Map<PortalHost, Int>, tired: Set<PortalHost> = emptySet()): List<PortalHost> {
        val (reads, rest) = hosts.partition { it.browserReads && it !in tired }
        return reads + tryOrder(rest, refused, tired)
    }
}

data class ManifestPart(val url: String, val length: Long)

/**
 * A file of a send. [inside] is how many files a folder's zip holds, 0 for a plain file. [expires]
 * is when its host drops it ([NO_END] never), or -1 in a list made before files had their own,
 * which ends with the send ([PortalManifest.expires]). Written as an optional "x", as the extras are.
 */
data class ManifestFile(val name: String, val size: Long, val parts: List<ManifestPart>, val inside: Int = 0, val expires: Long = -1)

/** The picture, GIF or video shown beside a send's message: [type] is its MIME type. */
data class ManifestAttachment(val name: String, val size: Long, val type: String, val parts: List<ManifestPart>)

/**
 * What a Portal link opens: the files, and where each part of each file is. Sealed with the
 * send's key before it is uploaded, so names and sizes are as private as the files.
 *
 * Decision: the send's [name], [message] and [attachment] are optional fields on version 1, not a
 * version 2. A reader skips fields it does not know, so a link from this Filet still opens in an
 * older Filet and on an older copy of the web page, showing the files without the extras; a "v":2
 * would have made every older reader refuse the whole send.
 */
data class PortalManifest(
    val from: String,
    val at: Long,
    val expires: Long,
    val files: List<ManifestFile>,
    val name: String = "",
    val message: String = "",
    val attachment: ManifestAttachment? = null,
) {

    /**
     * This list with the pieces in [fresh] at their new addresses, written at [now]. [fresh] is
     * keyed by file index and piece index, -1 for the attachment. Every other piece keeps its
     * address, whichever host holds it, so a scattered file is mended piece by piece: only what
     * went up again moves. Order and lengths never change, because a piece is a byte range of
     * its file. Share again's "Only what's gone" writes its new list through this.
     */
    fun mended(fresh: Map<Pair<Int, Int>, String>, now: Long): PortalManifest {
        fun mend(fi: Int, parts: List<ManifestPart>) =
            parts.mapIndexed { pi, p -> fresh[fi to pi]?.let { p.copy(url = it) } ?: p }
        return copy(
            at = now,
            files = files.mapIndexed { fi, f -> f.copy(parts = mend(fi, f.parts)) },
            attachment = attachment?.let { a -> a.copy(parts = mend(-1, a.parts)) },
        )
    }

    fun json(): String = JSONObject().apply {
        fun parts(list: List<ManifestPart>) = JSONArray().apply { list.forEach { put(JSONObject().put("u", it.url).put("l", it.length)) } }
        put("v", 1)
        put("from", from)
        put("at", at)
        put("exp", expires)
        if (name.isNotEmpty()) put("name", name)
        if (message.isNotEmpty()) put("msg", message)
        attachment?.let { a -> put("att", JSONObject().put("n", a.name).put("s", a.size).put("t", a.type).put("p", parts(a.parts))) }
        put("files", JSONArray().apply {
            files.forEach { f ->
                put(JSONObject().apply {
                    put("n", f.name)
                    put("s", f.size)
                    if (f.inside > 0) put("c", f.inside)
                    if (f.expires >= 0) put("x", f.expires)
                    put("p", parts(f.parts))
                })
            }
        })
    }.toString()

    val total: Long get() = files.sumOf { it.size }

    /**
     * The same send with only the files at [chosen], in their order. What a download takes when
     * some files are unticked: the web page lets a file be chosen, and Filet downloaded every file
     * whatever was wanted.
     */
    fun only(chosen: Set<Int>): PortalManifest = copy(files = files.filterIndexed { i, _ -> i in chosen })

    companion object {
        const val MAX_FILES = 5000
        const val MAX_PARTS = 20000
        const val MAX_NAME = 120
        const val MAX_MESSAGE = 2000

        /** A file's parts, or null when one is off the hosts or they do not add up to [size]. */
        private fun partsOf(p: JSONArray, size: Long): List<ManifestPart>? {
            val list = (0 until p.length()).map { j ->
                val x = p.getJSONObject(j)
                ManifestPart(x.getString("u"), x.getLong("l"))
            }
            if (size < 0 || list.isEmpty() || list.any { it.length < 0 || !PortalHost.anyOwns(it.url) }) return null
            if (list.sumOf { it.length } != size) return null
            return list
        }

        /** The attachment in [o], or null when it is missing, too big, not a picture or video, or off the hosts. */
        private fun attachmentOf(o: JSONObject?): ManifestAttachment? = runCatching {
            if (o == null) return null
            val size = o.getLong("s")
            val type = o.optString("t")
            if (size > PortalAttach.MAX || !PortalAttach.shown(type)) return null
            val parts = partsOf(o.getJSONArray("p"), size) ?: return null
            ManifestAttachment(o.optString("n").take(240), size, type, parts)
        }.getOrNull()

        /**
         * The manifest in [text], or null where anything is off. Strict, because once the key
         * opens it every link in it is fetched: each must be https on a Portal host, and each
         * file's parts must add up to its size.
         */
        fun of(text: String): PortalManifest? = runCatching {
            val o = JSONObject(text)
            if (o.optInt("v") != 1) return null
            val arr = o.getJSONArray("files")
            if (arr.length() > MAX_FILES) return null
            var parts = 0
            val files = (0 until arr.length()).map { i ->
                val f = arr.getJSONObject(i)
                val p = f.getJSONArray("p")
                parts += p.length()
                val size = f.getLong("s")
                val list = partsOf(p, size) ?: return null
                ManifestFile(f.getString("n").take(240), size, list, f.optInt("c").coerceAtLeast(0), f.optLong("x", -1).coerceAtLeast(-1))
            }
            if (files.isEmpty() || parts > MAX_PARTS) return null
            PortalManifest(
                o.optString("from").take(80), o.optLong("at"), o.optLong("exp"), files,
                name = o.optString("name").take(MAX_NAME),
                message = o.optString("msg").take(MAX_MESSAGE),
                // A damaged attachment costs the picture, never the send.
                attachment = attachmentOf(o.optJSONObject("att")),
            )
        }.getOrNull()
    }
}
