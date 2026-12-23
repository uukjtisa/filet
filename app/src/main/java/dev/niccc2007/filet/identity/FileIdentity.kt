package dev.niccc2007.filet.identity

import dev.niccc2007.filet.index.FileIndex
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.withTimeoutOrNull

/**
 * "Is this the same file?" Filet's one answer, for everything that keeps a file across renames
 * and moves: home-screen shortcuts, link files, and whatever keeps a file next.
 *
 * Evidence, most certain first (see [IdentityRules.locate]):
 * 1. **History**: the file history's certain moves, the same record the Details sheet's History
 *    shows. Filet's own renames and moves, and crawl relinks matched on inode.
 * 2. **The index id**, from the index build that issued it ([FileIndex.epoch]). The index moves an
 *    id with its file when a crawl matches the two one to one, so it can name a new place while
 *    something else has since been made under the old name.
 * 3. **Where it was**: still there, and still the right kind of thing.
 * 4. **An id of unknown age**, kept before builds were recorded. It may be from before the index
 *    was last cleared, when it named some other file, so the place outranks it.
 *
 * What a file holds is a different question, answered by [ContentPrint]: the beat maker keys a
 * song's map and nudge by its sound, so a copy or a file from another app is known too.
 *
 * Decision: one owner. Shortcuts went by the index id first and link files by the path first, and
 * neither asked History. So a file Filet itself had just renamed looked gone until the index
 * listed its folder again, and after the index was cleared an old id named whichever file was
 * given that number next. The alternative, each caller patching its own order, is how the two
 * came to disagree.
 */
class FileIdentity(private val vfs: Vfs, private val index: FileIndex) {

    /**
     * What is kept to know a file again: where it was ([last], newest first), and the index's id
     * for it with the index build that issued the id ([epoch]; null on records from before it was
     * kept, which are trusted as they always were).
     */
    data class Anchor(val last: List<VPath>, val id: Long? = null, val epoch: String? = null)

    /** A file found again, and what found it. */
    data class Located(val node: VNode, val by: Evidence)

    enum class Evidence { HISTORY, PLACE, INDEX }

    /** [anchor]'s file now, or null when nothing found it. [fits] rejects the wrong kind of thing. */
    suspend fun find(anchor: Anchor, fits: (VNode) -> Boolean = { true }): Located? {
        val now = runCatching { index.epoch() }.getOrNull()
        return IdentityRules.locate(
            last = anchor.last,
            id = anchor.id,
            trust = IdentityRules.idTrust(anchor.epoch, now),
            movedTo = { p -> runCatching { index.movedTo(p) }.getOrNull() },
            byId = { id -> runCatching { index.pathFor(id) }.getOrNull() },
            look = { p -> runCatching { vfs.stat(p) }.getOrNull() },
            fits = fits,
        )?.let { (node, by) -> Located(node, by) }
    }

    /**
     * What to keep to find [path] again. A file the index does not know yet has its folder read
     * into the index first, so it gets an id and can be followed through a rename the history
     * does not see. Bounded: the index may be busy with a pass, and nobody waits on that.
     */
    suspend fun anchorOf(path: VPath): Anchor {
        // have we met
        var id = runCatching { index.idFor(path) }.getOrNull()
        if (id == null && !vfs.isRemote(path)) {
            path.parent?.let { dir ->
                withTimeoutOrNull(INDEX_WAIT_MS) { runCatching { index.refreshFolders(listOf(dir)) } }
            }
            id = runCatching { index.idFor(path) }.getOrNull()
        }
        // the index was rebuilt. everybody's a stranger now
        val epoch = if (id != null) runCatching { index.epoch() }.getOrNull() else null
        return Anchor(listOf(path), id, epoch)
    }

    /** The index build ids are issued under now. See [FileIndex.epoch]. */
    suspend fun epoch(): String? = runCatching { index.epoch() }.getOrNull()

    companion object {
        /** How long [anchorOf] waits for the index to read a folder. */
        const val INDEX_WAIT_MS = 1_500L

        @Volatile private var instance: FileIdentity? = null

        fun of(graph: dev.niccc2007.filet.FiletGraph): FileIdentity =
            instance ?: synchronized(this) {
                instance ?: FileIdentity(graph.vfs, graph.index).also { instance = it }
            }
    }
}

/** The decisions, without a phone. */
object IdentityRules {

    /** How far a kept index id is believed. */
    enum class IdTrust {
        /** From another build of the index: it names whatever file was given that number since. */
        NONE,
        /** Kept before builds were recorded: asked only when the place has nothing. */
        AFTER_PLACE,
        /** From the build that is current: asked before the place. */
        BEFORE_PLACE,
    }

    /** How far an id kept beside index build [kept] is believed under build [now]. */
    fun idTrust(kept: String?, now: String?): IdTrust = when {
        kept == null -> IdTrust.AFTER_PLACE
        now != null && kept == now -> IdTrust.BEFORE_PLACE
        else -> IdTrust.NONE
    }

    /**
     * The file last seen at [last] (newest first) or known by [id], found again, with what found it.
     * History first: a certain move outranks everything, because a new file can be made under the
     * name the old one left. Then the id, when it is from this build of the index. Then the place
     * itself. Then an id of unknown age. Every answer is looked at before it is believed.
     *
     * @param look the thing at a path, or null when nothing is there.
     */
    suspend fun <N : Any> locate(
        last: List<VPath>,
        id: Long?,
        trust: IdTrust,
        movedTo: suspend (VPath) -> VPath?,
        byId: suspend (Long) -> VPath?,
        look: suspend (VPath) -> N?,
        fits: (N) -> Boolean = { true },
    ): Pair<N, FileIdentity.Evidence>? {
        val places = last.distinct()
        for (p in places) {
            val now = movedTo(p)?.takeIf { it != p } ?: continue
            look(now)?.takeIf(fits)?.let { return it to FileIdentity.Evidence.HISTORY }
        }
        suspend fun viaId(): N? = if (id == null) null else byId(id)?.let { p -> look(p)?.takeIf(fits) }
        if (trust == IdTrust.BEFORE_PLACE) viaId()?.let { return it to FileIdentity.Evidence.INDEX }
        for (p in places) look(p)?.takeIf(fits)?.let { return it to FileIdentity.Evidence.PLACE }
        if (trust == IdTrust.AFTER_PLACE) viaId()?.let { return it to FileIdentity.Evidence.INDEX }
        return null
    }

    /**
     * A name that followed its file: [shown] when somebody chose it, or [newName] when it was
     * still the file's old name ([oldName]), so a shortcut or link named after a file stays named
     * after it through a rename. [stem] compares and returns names without their extension, for
     * a link that shows a file that way.
     */
    fun followName(shown: String, oldName: String, newName: String, stem: Boolean = false): String {
        fun base(n: String) = if (stem) n.substringBeforeLast('.', n).ifEmpty { n } else n
        return if (oldName != newName && shown == base(oldName)) base(newName) else shown
    }
}
