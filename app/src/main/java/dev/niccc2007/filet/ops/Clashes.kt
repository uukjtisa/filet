package dev.niccc2007.filet.ops

import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.CollisionChoice
import java.util.concurrent.ConcurrentHashMap

/** One name that is taken: what is being put there, and what is there now. */
data class ClashItem(val from: VNode, val there: VNode, val same: Boolean = false)

/**
 * A question about the names taken in one folder: [items] are every clash known there, [at] the one
 * met now. [merging] names the folder when two folders of one name are being merged.
 */
data class ClashQuestion(
    val job: Long,
    val kind: JobKind,
    val into: VPath,
    val items: List<ClashItem>,
    val at: Int,
    val merging: String? = null,
    /** How many items the whole job is putting there. */
    val count: Int = 0,
    /** The job's own verb where Copying or Moving is wrong ("Restoring"). */
    val doing: String? = null,
    /** Where the items come from, where their own folder means nothing ("Bin"). */
    val source: String? = null,
)

/** The answer: one choice (for this one, or for every clash left in the job), or one per item from the list. */
sealed interface ClashReply {
    data class One(val choice: CollisionChoice, val forAll: Boolean) : ClashReply
    data class Each(val choices: Map<VPath, CollisionChoice>) : ClashReply
}

/** Whoever can answer a [ClashQuestion]; null back means nobody could, and the job keeps both. */
fun interface ClashAsker {
    suspend fun ask(q: ClashQuestion): ClashReply?
}

/** The pure rules of a clash, kept apart so they are tested. */
object ClashRules {
    /** Two dates closer than this are one date: FAT keeps two seconds, and some servers round to one. */
    const val SAME_TIME_MS = 2_000L

    /** How much of each end of two files is compared to call them the same. */
    const val SAMPLE = 64 * 1024

    /** 0 when [a] was changed later, 1 when [b] was, -1 when the dates are one or unknown. */
    fun newer(a: VNode, b: VNode): Int = when {
        a.mtime <= 0 || b.mtime <= 0 -> -1
        a.mtime - b.mtime > SAME_TIME_MS -> 0
        b.mtime - a.mtime > SAME_TIME_MS -> 1
        else -> -1
    }

    /** Whether two items could be one file: both files, of one known size. The content decides the rest. */
    fun sameSize(a: VNode, b: VNode): Boolean = !a.isDir && !b.isDir && a.size >= 0 && a.size == b.size

    /** The byte ranges compared for files of [size]: the whole of a small one, else its first and last [SAMPLE]. */
    fun samples(size: Long): List<LongRange> = when {
        size <= 0 -> emptyList()
        size <= 2L * SAMPLE -> listOf(0 until size)
        else -> listOf(0 until SAMPLE.toLong(), (size - SAMPLE) until size)
    }

    /**
     * Whether [a] and [b] hold the same: same size, and the same bytes at both ends. A copy doesn't keep
     * the date it was made from, so the date can't be the test; Skip is the answer this leads to, and it
     * keeps what is there, so a wrong "same" loses nothing.
     */
    suspend fun same(vfs: Vfs, a: VNode, b: VNode): Boolean {
        if (!sameSize(a, b)) return false
        return runCatching {
            samples(a.size).all { r -> vfs.readRange(a.path, r.first, r.last + 1).contentEquals(vfs.readRange(b.path, r.first, r.last + 1)) }
        }.getOrDefault(false)
    }
}

/**
 * What one copy or move does with a name that is taken (hub 1ae1015f1c3b5873). One per job, carried
 * into its Retry, so an answer given once is never asked again. Folders of one name always merge and
 * only files are asked about; a fixed choice (Extract's chips, a script) never asks.
 */
class Clashes private constructor(private val asker: ClashAsker?, private val fixed: CollisionChoice?) {
    @Volatile
    private var forAll: CollisionChoice? = null
    private val chosen = ConcurrentHashMap<VPath, CollisionChoice>()
    private val levels = ConcurrentHashMap<VPath, List<ClashItem>>()

    /** The job these answers belong to: the one a question names and keeps waiting. */
    @Volatile
    var job = 0L
        internal set

    /** How many items the job was given. */
    @Volatile
    var count = 0
        internal set

    /** The job's own verb and source for the question; see [ClashQuestion.doing]. */
    @Volatile
    var doing: String? = null

    @Volatile
    var source: String? = null

    /** Files a merge or a top-level clash left where they were. */
    @Volatile
    var skipped = 0
        internal set

    // two files, one name, zero patience
    internal suspend fun decide(
        item: ClashItem,
        job: Long,
        kind: JobKind,
        into: VPath,
        merging: String?,
        beforeAsk: () -> Unit = {},
        level: suspend () -> List<ClashItem>,
    ): CollisionChoice {
        fixed?.let { return it }
        chosen[item.from.path]?.let { return it }
        forAll?.let { return it }
        val asker = asker ?: return CollisionChoice.KEEP_BOTH
        val list = levels[into] ?: level().also { levels[into] = it }
        val known = list.indexOfFirst { it.from.path == item.from.path }
        val items = if (known >= 0) list else listOf(item) + list
        beforeAsk()
        // ask. wait. suffer
        return when (val r = asker.ask(ClashQuestion(job, kind, into, items, maxOf(known, 0), merging, count, doing, source))) {
            null -> CollisionChoice.KEEP_BOTH
            is ClashReply.One -> r.choice.also { if (r.forAll) forAll = it }
            is ClashReply.Each -> {
                chosen.putAll(r.choices)
                r.choices[item.from.path] ?: CollisionChoice.KEEP_BOTH
            }
        }
    }

    companion object {
        /** A job's detail while it waits on a question: Activity offers Show for it. */
        const val ASKING = "Waiting for your answer"

        /** Ask [asker] about every taken name. */
        fun asking(asker: ClashAsker?) = Clashes(asker, null)

        /** The same answer for every taken name, never asked. */
        fun always(choice: CollisionChoice) = Clashes(null, choice)

        /** A taken name gets " (2)", never asked: what every copy did before the question existed. */
        fun keepBoth() = always(CollisionChoice.KEEP_BOTH)

        /** The clashes among [siblings] going into [into]: one listing of the folder, a stat of each that clashes. */
        internal suspend fun scan(vfs: Vfs, into: VPath, siblings: List<VPath>): List<ClashItem> {
            // what's already in there
            val there = runCatching { vfs.list(into) }.getOrNull() ?: return emptyList()
            val byName = there.associateBy { it.path.name.lowercase() }
            return siblings.mapNotNull { s ->
                val t = byName[s.name.lowercase()] ?: return@mapNotNull null
                val f = runCatching { vfs.stat(s) }.getOrNull() ?: return@mapNotNull null
                if (f.isDir && t.isDir) null else ClashItem(f, t, ClashRules.same(vfs, f, t))
            }
        }
    }
}
