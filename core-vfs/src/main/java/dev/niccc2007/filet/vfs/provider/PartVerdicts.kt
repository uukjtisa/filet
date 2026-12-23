package dev.niccc2007.filet.vfs.provider

import java.io.File
import java.io.FileInputStream
import java.util.Collections

/**
 * Which files in a folder are parts of an archive, decided by what part 1 holds.
 *
 * Bug identified here: a set cut by a tool that names its parts `photos.001`, `photos.002` was
 * a row of unknown files, because a part was only recognised when the name under the number was
 * an archive name (`backup.7z.001`). Loosening the name rule would have swallowed every
 * `movie.mp4.001` a video splitter makes, and the opposite mistake was already possible:
 * `notes.zip.001` holding text was drawn as an archive and failed when tapped.
 *
 * Decision: the name only proposes ([PartSets.candidateFor]); part 1's first bytes decide
 * ([Sniff.kindOf]). One read of [Sniff.NEEDED] bytes per set, kept against every part's name,
 * size and date, so a folder of sets is read once and again only when a part changes. The other
 * parts are never read: only part 1 carries a header. A set whose part 1 is gone keeps what its
 * name says when the name is an archive name, and is not an archive when it is not, since
 * nothing is left that could prove it.
 */
data class PartVerdict(
    val setName: String,
    val style: PartStyle,
    /** False for a file that only looks like a part: its part 1 holds something else. */
    val archive: Boolean,
    /** The archive's format id in [Archives.ALL] ("7z", "zip", "rar"), or null when unknown. */
    val formatId: String?,
    /** This part's number, 1-based. A zip volume set's final `.zip` is its [total]. */
    val index: Int,
    /** How many parts the set has, as far as can be told: the highest present, or a zip's own count. */
    val total: Int,
    /** Parts provably absent. Never guessed: a set that may only end early is not "missing" here. */
    val missing: List<String>,
    /** Every part of the set present in the folder, in order. */
    val parts: List<String>,
) {
    val incomplete: Boolean get() = archive && missing.isNotEmpty()

    /** RAR volumes, old or new naming: readable, never written. */
    val isRar: Boolean get() = style == PartStyle.RAR_PART || style == PartStyle.RAR_OLD || formatId == "rar"

    /** Why the set cannot be [verb], as [SplitSet.refusal] says it, or null when it can. */
    fun refusal(verb: String): String? = SplitTools.refusal(isRar, missing, verb)

    /** The type line's words: "7z archive · part 2 of 4". */
    fun typeLine(): String {
        val label = formatId?.let { id -> Archives.ALL.firstOrNull { it.id == id }?.label } ?: "Split"
        return "$label archive · part $index of $total"
    }
}

object PartVerdicts {

    /**
     * The verdict for every name in [names] that is part of a set.
     *
     * @param head part 1's first bytes, or null when it cannot be read.
     * @param zipDisks how many volumes a zip volume set's final `.zip` says it has, or null.
     */
    fun judge(
        names: Collection<String>,
        head: (String) -> ByteArray?,
        zipDisks: (String) -> Int? = { null },
    ): Map<String, PartVerdict> {
        val out = HashMap<String, PartVerdict>()
        for (n in names) {
            if (n in out || !PartSets.mayBePart(n, bare = true)) continue
            val state = stateFor(n, names) ?: continue
            judgeSet(state, head, zipDisks).forEach { out[it.key] = it.value }
        }
        return out
    }

    /** The set [name] would be in, by name: an archive-named one first, then a bare numbered one. */
    internal fun stateFor(name: String, names: Collection<String>): PartSetState? =
        PartSets.stateOf(name, names) ?: PartSets.candidateFor(name)
            ?.takeIf { PartSets.isBare(it) }
            ?.let { PartSets.stateOf(name, names, PartSets::candidateFor) }

    private fun judgeSet(
        state: PartSetState,
        head: (String) -> ByteArray?,
        zipDisks: (String) -> Int?,
    ): Map<String, PartVerdict> {
        val numbered = state.present
            .map { PartSets.indexOf(it, state.style) to it }
            .filter { it.first != PartSets.TAIL }
            .toMap()
        val tail = state.present.firstOrNull { PartSets.indexOf(it, state.style) == PartSets.TAIL }
        val first = numbered[1]
        val bytes = first?.let { runCatching { head(it) }.getOrNull() }
        val kind = bytes?.let { Sniff.kindOf(it) }
        val bare = state.style == PartStyle.NUMBERED && Archives.of(state.setName) == null
        val archive = when {
            kind != null -> kind != Sniff.Kind.UNKNOWN
            // Part 1 gone or unreadable: an archive name still says archive, a bare name proves nothing.
            else -> !bare
        }
        val formatId = when (state.style) {
            PartStyle.ZIP_VOLUMES -> "zip"
            PartStyle.RAR_PART, PartStyle.RAR_OLD -> "rar"
            PartStyle.NUMBERED ->
                if (!bare) Archives.of(state.setName)?.id
                else bytes?.let { b -> Sniff.archiveId(b) { null } }
        }
        val highest = numbered.keys.maxOrNull() ?: 0
        var missing = state.gaps
        val total = when (state.style) {
            PartStyle.ZIP_VOLUMES -> {
                if (tail == null) {
                    missing = missing + "${state.setName}.zip"
                    highest + 1
                } else {
                    // how many floppies was this once
                    val disks = runCatching { zipDisks(tail) }.getOrNull()
                    if (disks != null && disks > highest + 1) {
                        missing = missing + (highest + 1 until disks).map { PartSets.nameFor(state.setName, state.style, it, 2) }
                    }
                    maxOf(highest + 1, disks ?: 0)
                }
            }
            else -> highest
        }
        val parts = numbered.toSortedMap().values.toList() + listOfNotNull(tail)
        return state.present.associateWith { name ->
            val i = PartSets.indexOf(name, state.style)
            PartVerdict(
                setName = state.setName,
                style = state.style,
                archive = archive,
                formatId = formatId,
                index = if (i == PartSets.TAIL) total else i,
                total = total,
                missing = if (archive) missing else emptyList(),
                parts = parts,
            )
        }
    }

    /**
     * [judge] for a folder on this device, given its listing: [entries] maps a name to its
     * (length, last modified). Part 1 is read only for a set whose parts changed since the last
     * time it was asked.
     */
    fun ofFolder(dir: File, entries: Map<String, Pair<Long, Long>>): Map<String, PartVerdict> {
        val names = entries.keys
        val out = HashMap<String, PartVerdict>()
        for (n in names) {
            if (n in out || !PartSets.mayBePart(n, bare = true)) continue
            val state = stateFor(n, names) ?: continue
            val key = dir.absolutePath + "|" + PartSets.stamp(state) { entries[it] ?: (0L to 0L) }
            val judged = cache[key] ?: judgeSet(
                state,
                head = { headOfFile(File(dir, it)) },
                zipDisks = { MultiPartOpen.zipDisksOf(File(dir, it)) },
            ).also { cache[key] = it }
            out.putAll(judged)
        }
        return out
    }

    /** The verdict for one file on this device, from its folder as it is now. */
    fun of(file: File): PartVerdict? {
        if (!PartSets.mayBePart(file.name, bare = true)) return null
        val dir = file.absoluteFile.parentFile ?: return null
        val names = dir.list()?.toList() ?: return null
        val state = stateFor(file.name, names) ?: return null
        val entries = state.present.associateWith { File(dir, it).let { f -> f.length() to f.lastModified() } }
        return ofFolder(dir, entries)[file.name]
    }

    private val cache: MutableMap<String, Map<String, PartVerdict>> =
        Collections.synchronizedMap(object : LinkedHashMap<String, Map<String, PartVerdict>>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<String, PartVerdict>>) = size > 256
        })

    /** Up to [Sniff.NEEDED] bytes from the front of [file], or null when it cannot be read. */
    internal fun headOfFile(file: File): ByteArray? = runCatching {
        FileInputStream(file).use {
            val head = ByteArray(Sniff.NEEDED)
            var read = 0
            while (read < head.size) {
                val n = it.read(head, read, head.size - read)
                if (n <= 0) break
                read += n
            }
            head.copyOf(read)
        }
    }.getOrNull()
}
