package dev.niccc2007.filet.browser

import androidx.compose.runtime.mutableStateMapOf
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.ArchiveChecks
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import dev.niccc2007.filet.vfs.provider.PartSets
import dev.niccc2007.filet.vfs.provider.PartVerdict
import dev.niccc2007.filet.vfs.provider.PartVerdicts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * What the rows on screen need to know about split archives that their names cannot say: which
 * numbered files are parts of an archive (decided by part 1's bytes, [PartVerdicts]) and which
 * files inside an archive are damaged ([ArchiveChecks]).
 *
 * Read while a row is drawn, so nothing here does IO: a listing works the answers out off the
 * main thread once it has landed ([judge], [tagArchive]) and publishes them here. Snapshot state,
 * so a row drawn before its answer arrived draws again when it does.
 *
 * Decision: one process-wide store keyed by path rather than a field on the pane's state. A part
 * is drawn by the list, the tree's branches, a tile, the Details dialogue and the tap that opens
 * it, through `FileKind.of`, which has no pane; a per-pane copy would answer in one and not the
 * others.
 */
object PartLooks {

    /** Part verdicts by the part's path. */
    private val parts = mutableStateMapOf<String, PartVerdict>()

    /** Damaged members by the archive's file path on this device. */
    private val damaged = mutableStateMapOf<String, Set<String>>()

    fun of(node: VNode): PartVerdict? = if (node.isDir) null else parts[node.path.toString()]

    fun of(path: VPath): PartVerdict? = parts[path.toString()]

    /** Whether [node], a file inside an archive, was found damaged by Check or by its listing. */
    fun isDamaged(node: VNode): Boolean {
        if (node.isDir || node.path.scheme != ArchiveProvider.SCHEME) return false
        if (damaged.isEmpty()) return false
        val (archive, inner) = runCatching { ArchiveProvider.split(node.path) }.getOrNull() ?: return false
        return damaged[archive]?.contains(inner) == true
    }

    /**
     * Judge the part-like names among [nodes], the listing of [folder], and publish the answers.
     * A folder with none costs a filter.
     */
    suspend fun judge(vfs: Vfs, folder: VPath, nodes: List<VNode>) {
        val candidates = nodes.filter { !it.isDir && PartSets.mayBePart(it.name, bare = true) }
        val prefix = folder.toString().trimEnd('/') + "/"
        if (candidates.isEmpty()) {
            if (parts.keys.any { it.startsWith(prefix) }) withContext(Dispatchers.Main) { drop(prefix) }
            return
        }
        val os = vfs.osPath(folder) ?: return
        val byName = candidates.associateBy { it.name }
        val judged = withContext(Dispatchers.IO) {
            runCatching {
                PartVerdicts.ofFolder(File(os), candidates.associate { it.name to (it.size to it.mtime) })
            }.getOrDefault(emptyMap())
        }
        withContext(Dispatchers.Main) {
            drop(prefix)
            for ((name, v) in judged) byName[name]?.let { parts[it.path.toString()] = v }
        }
    }

    /** The folder's own entries, not those of folders under it. */
    private fun drop(prefix: String) {
        parts.keys.filter { it.startsWith(prefix) && it.indexOf('/', prefix.length) < 0 }.forEach { parts.remove(it) }
    }

    /** Read the damaged members of the archive [path] is in, off the main thread, and publish them. */
    suspend fun tagArchive(path: VPath) {
        if (path.scheme != ArchiveProvider.SCHEME) return
        val archive = runCatching { ArchiveProvider.split(path).first }.getOrNull() ?: return
        val found = withContext(Dispatchers.IO) { runCatching { ArchiveChecks.damagedIn(File(archive)) }.getOrDefault(emptySet()) }
        withContext(Dispatchers.Main) {
            if (found.isEmpty()) damaged.remove(archive) else damaged[archive] = found
        }
    }
}
