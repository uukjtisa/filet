package dev.niccc2007.filet.webdav

import dev.niccc2007.filet.vfs.VPath
import org.json.JSONArray
import org.json.JSONObject

/**
 * How Filets share what they hold: each keeps a list of its own files, and the others keep a copy of it.
 *
 * Under `~Hive` in a share, beside `~Find`, behind the same code and sign-in, and read-only:
 *
 *  - `index?epoch=E&since=N&limit=K`: what changed after N. The first answer is everything.
 *  - `wait?epoch=E&since=N&ms=M`: answers when something has changed after N, or when M is over.
 *  - `find?q=WORDS&limit=K`: names on the device now, for one whose list is too long to copy whole.
 *
 * A device answers for its own files alone, never for what it was told by another, and only for what the
 * share shows. So a copy never travels further than the device it was given to.
 *
 * A device that is asked in vain (an older Filet, or none) answers 404, and has no list.
 */
object Hive {
    const val ROOT = "~Hive"
    const val VERSION = 1

    /** The most rows in one answer, and what is given when no number is asked for. */
    const val MOST = 5_000
    const val MOST_FOUND = 300

    /** The longest a wait is held. Under the time a router forgets a quiet connection. */
    const val MOST_WAIT_MS = 50_000L

    /**
     * One file, or a folder when [size] is below nought: a search finds folders by name too. [added] is when its
     * own device first saw it: a copy keeps a file's old date, and is new all the same.
     */
    data class Row(val path: String, val size: Long, val mtime: Long, val added: Long) {
        val isDir: Boolean get() = size < 0
    }

    /**
     * Part of a list. [cursor] is what to ask after next, in this [epoch]. [full]: this begins the list from
     * nothing, so what was held of it before goes. [more]: ask again at once.
     *
     * [complete]: the list holds every file the share shows. A PC with millions leaves most out, and then a
     * name that isn't in a copy may well be on the PC: `find` asks it. A device that can't tell what was
     * removed says nothing of it in [gone], and begins its list anew, in another epoch, now and then.
     */
    data class Page(val epoch: String, val cursor: Long, val full: Boolean, val more: Boolean, val rows: List<Row>, val gone: List<String>, val complete: Boolean = true)

    /** Where a device's own list comes from. [Page] paths and the paths found are whole ones, as the device has them. */
    interface Source {
        /** Changes after [since], or the list from its beginning when [epoch] isn't the one it is in now. */
        fun since(root: VPath, epoch: String?, since: Long, limit: Int): Page

        /** Files under [root] whose names hold every one of [words]. */
        fun find(root: VPath, words: List<String>, limit: Int): List<Row>

        /** Returns once there is something after [since], or after [ms]. */
        fun await(epoch: String?, since: Long, ms: Long)
    }

    enum class Ask { INDEX, WAIT, FIND }

    /** What [rel], a path inside a share, asks of the hive: null for a path that isn't its business. */
    fun ask(rel: String): Ask? = when (rel.trimEnd('/')) {
        "$ROOT/index" -> Ask.INDEX
        "$ROOT/wait" -> Ask.WAIT
        "$ROOT/find" -> Ask.FIND
        else -> null
    }

    /** A query's values. The same name twice keeps the first. */
    fun query(target: String): Map<String, String> = target.substringAfter('?', "").substringBefore('#').split('&').filter { '=' in it }
        .mapNotNull { p -> runCatching { p.substringBefore('=') to java.net.URLDecoder.decode(p.substringAfter('='), "UTF-8") }.getOrNull() }
        .reversed().toMap()

    /**
     * [path] as somebody with the share of [root] sees it, or null for one they are not told of: anything
     * outside, anything hidden, and other apps' own folders. Asked of every row on its way out, whatever the
     * source answered.
     */
    fun shown(root: VPath, path: String): String? {
        val base = root.path.trimEnd('/')
        if (!path.startsWith("$base/")) return null
        val rel = path.substring(base.length + 1)
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it.startsWith(".") || it == ".." }) return null
        return rel.takeUnless { CLOSED.containsMatchIn(path) }
    }

    /**
     * A list's epoch as a share of [root] gives it out. A device has one list and shares may show parts of it:
     * whoever copied one part and is then given another has to begin again, or keeps names that aren't there.
     */
    fun epochFor(root: VPath, epoch: String): String = epoch + "." + Integer.toHexString(root.toString().hashCode())

    /** The other way about: null when [told] isn't an epoch of [root]'s. */
    fun epochIn(root: VPath, told: String?): String? = told?.takeIf { it.endsWith("." + Integer.toHexString(root.toString().hashCode())) }?.substringBeforeLast('.')

    private val CLOSED = Regex("/Android/(data|obb)/", RegexOption.IGNORE_CASE)

    // ── on the wire: a line for the page, then a line for each row ──

    /**
     * Lines, not one object: a first copy is thousands of rows, and each is read and dropped by itself.
     * A row is `[size, mtime, added, "path"]` and one that is gone `["path"]`.
     */
    fun write(p: Page, root: VPath): String = write(p) { shown(root, it) }

    /** [shown]: a path as the share has it, or null for one that isn't told. */
    fun write(p: Page, shown: (String) -> String?): String = buildString {
        append(JSONObject().put("v", VERSION).put("epoch", p.epoch).put("cursor", p.cursor).put("full", p.full).put("more", p.more).put("complete", p.complete))
        for (g in p.gone) shown(g)?.let { append('\n').append(JSONArray().put(it)) }
        for (r in p.rows) shown(r.path)?.let { append('\n').append(line(r, it)) }
        append('\n')
    }

    fun writeFound(rows: List<Row>, shown: (String) -> String?): String = buildString {
        append(JSONObject().put("v", VERSION))
        for (r in rows) shown(r.path)?.let { append('\n').append(line(r, it)) }
        append('\n')
    }

    private fun line(r: Row, rel: String) = JSONArray().put(r.size).put(r.mtime).put(r.added).put(rel)

    /**
     * An answer read back, with paths inside the share, or null when it isn't one. What a device says is not
     * taken on trust: a path that leaves the share, or a line that makes no sense, is passed over.
     */
    fun read(lines: Sequence<String>): Page? {
        val it = lines.iterator()
        val head = if (it.hasNext()) runCatching { JSONObject(it.next()) }.getOrNull() else null
        if (head == null || head.optInt("v") != VERSION) return null
        val rows = ArrayList<Row>()
        val gone = ArrayList<String>()
        while (it.hasNext() && rows.size + gone.size < MOST * 2) {
            val a = runCatching { JSONArray(it.next()) }.getOrNull() ?: continue
            val rel = (a.opt(a.length() - 1) as? String)?.takeIf(::sound) ?: continue
            if (a.length() == 1) gone += rel else if (a.length() == 4) rows += Row(rel, a.optLong(0), a.optLong(1), a.optLong(2))
        }
        return Page(head.optString("epoch"), head.optLong("cursor"), head.optBoolean("full"), head.optBoolean("more"), rows, gone, head.optBoolean("complete", true))
    }

    private fun sound(rel: String): Boolean =
        rel.length in 1..4_000 && '\u0000' !in rel && '\\' !in rel && rel.split('/').none { it.isEmpty() || it == "." || it == ".." }
}
