package dev.niccc2007.filet.links

import dev.niccc2007.filet.index.FileIndex
import dev.niccc2007.filet.index.QueryParser
import dev.niccc2007.filet.index.Reach
import dev.niccc2007.filet.index.SearchRequest
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.VfsException
import dev.niccc2007.filet.vfs.useWhole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** A link file as a row, a tap and its details see it. */
sealed interface LinkView {
    /** New, and not pointed anywhere yet. */
    data object Blank : LinkView

    /** Not a link Filet can read. */
    data object Unreadable : LinkView

    /** Points at [target], which is there. [count] is a folder's entries, null for a file. */
    data class Ok(val link: FiletLink, val target: VNode, val count: Int?) : LinkView

    /** Its target is gone, and nothing found it again. [pointedAt] is where it last was. */
    data class Missing(val link: FiletLink, val pointedAt: VPath?) : LinkView

    /** Its target is on a drive that does not answer just now. Not gone: not reachable. */
    data class Unreachable(val link: FiletLink, val target: VPath) : LinkView
}

/**
 * Reads link files, follows them, and mends them.
 *
 * One per process, read by every row: a folder of fifty links reads fifty small files once and
 * then answers from memory until a link file changes or [FRESH_MS] passes, so a target deleted
 * elsewhere still shows as missing within seconds without every frame of a scroll re-reading.
 *
 * Decision: a link mends itself. When its target has moved or been renamed, the index still knows
 * it by id; the link is rewritten to the new place as it is read, and the row never shows as
 * broken. Only where the index has lost it too does it show as missing, with Find it.
 */
class Links(private val vfs: Vfs, private val index: FileIndex) {

    private data class Held(val mtime: Long, val size: Long, val at: Long, val view: LinkView)

    private val held = ConcurrentHashMap<VPath, Held>()
    private val _changed = MutableStateFlow(0)

    /** Moves on whenever a link file is written, so a row showing it reads it again. */
    val changed: StateFlow<Int> = _changed.asStateFlow()

    suspend fun view(file: VNode): LinkView = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        held[file.path]?.let { h ->
            if (h.mtime == file.mtime && h.size == file.size && now - h.at < FRESH_MS) return@withContext h.view
        }
        val v = look(file)
        held[file.path] = Held(file.mtime, file.size, now, v)
        v
    }

    suspend fun text(file: VPath): LinkText = withContext(Dispatchers.IO) {
        val bytes = runCatching {
            vfs.openRead(file).use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (out.size() <= LinkFormat.MAX_BYTES) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        }.getOrNull() ?: return@withContext LinkText.Unreadable
        if (bytes.size > LinkFormat.MAX_BYTES) return@withContext LinkText.Unreadable
        LinkFormat.decode(String(bytes, Charsets.UTF_8))
    }

    private suspend fun look(file: VNode): LinkView {
        if (file.size == 0L) return LinkView.Blank
        val link = when (val t = text(file.path)) {
            LinkText.Blank -> return LinkView.Blank
            LinkText.Unreadable -> return LinkView.Unreadable
            is LinkText.Read -> t.link
        }
        val folder = file.path.parent ?: return LinkView.Missing(link, null)
        val target = LinkPaths.resolve(folder, link)
        if (target != null) {
            val st = try {
                vfs.stat(target)
            } catch (e: VfsException.NotFound) {
                null
            } catch (e: Exception) {
                // A share that does not answer has not said the target is gone.
                if (vfs.isRemote(target)) return LinkView.Unreachable(link, target)
                null
            }
            if (st != null && fits(link, st)) return LinkView.Ok(link, st, countOf(st))
        }
        mended(file.path, folder, link)?.let { return it }
        return LinkView.Missing(link, target ?: link.was?.let { runCatching { VPath.parse(it) }.getOrNull() })
    }

    /** The target found again by its index id, and the link rewritten to it. */
    private suspend fun mended(file: VPath, folder: VPath, link: FiletLink): LinkView.Ok? {
        val id = link.id ?: return null
        // the number remembers. the path doesn't
        val p = runCatching { index.pathFor(id) }.getOrNull() ?: return null
        return pointAt(file, folder, link, p)
    }

    private suspend fun pointAt(file: VPath, folder: VPath, link: FiletLink, p: VPath): LinkView.Ok? {
        val st = runCatching { vfs.stat(p) }.getOrNull() ?: return null
        if (!fits(link, st) || !LinkPaths.allows(folder, p, link.reach)) return null
        val to = LinkPaths.toOf(folder, p, link.reach) ?: return null
        val fixed = link.copy(to = to, was = p.toString(), id = link.id ?: idOf(p))
        // A link that cannot be written to - a read-only drive - still opens; it mends again next time.
        runCatching { write(file, fixed) }
        return LinkView.Ok(fixed, st, countOf(st))
    }

    /**
     * Find it: the target by its id, then by its name in the index, nearest the link first.
     * The link is rewritten to what is found. Null when nothing fits.
     */
    suspend fun find(file: VNode): VPath? = withContext(Dispatchers.IO) {
        val link = (text(file.path) as? LinkText.Read)?.link ?: return@withContext null
        val folder = file.path.parent ?: return@withContext null
        mended(file.path, folder, link)?.let { return@withContext it.target.path }
        val name = link.was?.let { runCatching { VPath.parse(it).name }.getOrNull() }
            ?.takeIf { it.isNotEmpty() }
            ?: LinkFormat.shownName(file.name)
        val wantDir = link.kind != LinkKind.FILE
        val rows = runCatching {
            index.candidates(
                SearchRequest(query = name, reach = Reach.Everywhere, origin = folder, limit = 200),
                QueryParser.parse(name),
            )
        }.getOrDefault(emptyList())
        val paths = rows
            .filter { it.name.equals(name, ignoreCase = true) && it.isDir == wantDir }
            .mapNotNull { runCatching { index.pathFor(it.id) }.getOrNull() }
            .filter { LinkPaths.allows(folder, it, link.reach) }
            // Nearest first: the one sharing most of the link's own path.
            .sortedByDescending { p -> p.segments.zip(folder.segments).takeWhile { (a, b) -> a == b }.size }
        for (p in paths) {
            val ok = pointAt(file.path, folder, link.copy(id = null), p) ?: continue
            forget(file.path)
            return@withContext ok.target.path
        }
        null
    }

    suspend fun write(file: VPath, link: FiletLink) = withContext(Dispatchers.IO) {
        vfs.openWrite(file).useWhole { it.write(LinkFormat.encode(link).toByteArray(Charsets.UTF_8)) }
        forget(file)
    }

    suspend fun idOf(p: VPath): Long? = runCatching { index.idFor(p) }.getOrNull()

    fun forget(file: VPath) {
        held.remove(file)
        _changed.value++
    }

    private fun fits(link: FiletLink, st: VNode): Boolean = when (link.kind) {
        LinkKind.FILE -> !st.isDir
        LinkKind.FOLDER, LinkKind.SEARCH -> st.isDir
    }

    private suspend fun countOf(st: VNode): Int? =
        if (!st.isDir) null else runCatching { vfs.countChildren(st.path) }.getOrNull()

    companion object {
        /** How long a read link is trusted before its target is looked at again. */
        const val FRESH_MS = 15_000L

        @Volatile private var instance: Links? = null

        fun of(graph: dev.niccc2007.filet.FiletGraph): Links =
            instance ?: synchronized(this) {
                instance ?: Links(graph.vfs, graph.index).also { instance = it }
            }
    }
}
