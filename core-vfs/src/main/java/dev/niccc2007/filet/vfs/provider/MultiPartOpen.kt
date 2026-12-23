package dev.niccc2007.filet.vfs.provider

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Opening one part of a multi-part archive as the whole thing.
 *
 * This is the reading half of split archives, and the user-facing rule is simple - **tapping any part opens the
 * archive**. Tapping part 3 and getting "corrupt" is the behaviour this removes.
 *
 * The three schemes need three different answers, and pretending otherwise is the bug:
 *
 * | Set | What actually opens it |
 * |---|---|
 * | RAR (`.partN.rar`, or `.rar` + `.r00`) | hand libarchive the FIRST volume; it follows the rest itself |
 * | Zip volumes (`.z01` … `.zip`) | hand the reader the final `.zip`, which holds the central directory |
 * | Numbered (`.7z.001`, `.tar.gz.002`) | a plain byte split - the parts have to be JOINED first |
 *
 * Only the third costs anything, and it costs a copy. There is no way around that with a
 * reader that seeks: the parts are meaningless individually and the original file is their
 * concatenation. So it is done once into a temp file, and above [JOIN_CAP] it is refused with
 * a sentence rather than attempted, because silently copying four gigabytes on a phone to open
 * a listing is not a kindness.
 *
 * ## A set with a part missing
 *
 * Opened when what is left can still be read, with a warning above the listing, because the
 * files in the parts that are here are worth having; refused, naming the part, when it cannot.
 *
 * - **Zip volumes** list whole from the final `.zip`, which holds the central directory; only
 *   what was stored in the missing volume fails to open. Without the `.zip` there is no list.
 * - **Numbered** sets are joined with the missing part written as zeros of the size every other
 *   part has. A zip's directory and a 7z's header give positions from the start of the whole,
 *   so the zeros keep every byte after the hole where it belongs, and everything outside the
 *   hole reads; a stream like a `.tar.gz` reads up to the hole and says where it stopped.
 * - **RAR** sets are refused: the volumes are read one after another, and the reading stops at
 *   the gap.
 *
 * Bug identified here: the listing kept for an archive was matched against the tapped part
 * alone, so deleting another part changed nothing it checked and the old listing came back with
 * no word of the gap. [Resolution.stamp] carries every part, and the listing is kept against it.
 */
object MultiPartOpen {

    /** The largest numbered set that is joined automatically. */
    const val JOIN_CAP: Long = 2L * 1024 * 1024 * 1024

    /**
     * What to do about [file].
     *
     * @param join when non-null, these parts in order must be concatenated to make the archive.
     *   A null is a missing part, written as [fill] zero bytes so every part after it keeps its
     *   place.
     * @param openWith the file to hand the reader when no join is needed.
     * @param missing parts that are provably absent, named so somebody knows what to fetch.
     * @param warning the note above a set opened with a part missing, or that may end early.
     * @param stamp every part's name, size and date, and the gaps. A listing kept for the set is
     *   kept against this, since deleting part 2 changes nothing about part 1 itself.
     * @param parts every part present, in order: the numbered ones, then a zip set's final `.zip`.
     */
    data class Resolution(
        val setName: String?,
        val style: PartStyle?,
        val openWith: File,
        val join: List<File?>? = null,
        val fill: Long = 0L,
        val missing: List<String> = emptyList(),
        val refusal: String? = null,
        val warning: String? = null,
        val stamp: String = "",
        val parts: List<File> = emptyList(),
    ) {
        val isSet: Boolean get() = style != null

        /** Why a set opened with a part missing could not be read after all, or null. */
        fun cannotRead(): String? = when {
            refusal != null -> null
            missing.isNotEmpty() ->
                "$setName can't be read: ${MultiPartOpen.named(missing)} ${if (missing.size == 1) "is" else "are"} missing."
            warning != null -> "$setName can't be read. Its last part may be missing."
            else -> null
        }

        /**
         * Why the file [leaf] could not be read out of a set opened with a part missing, or null.
         * Most likely it was stored in that part, and it is said so rather than blamed on the
         * bytes that are here.
         */
        fun memberUnreadable(leaf: String): String? = when {
            refusal != null -> null
            missing.isNotEmpty() -> "$leaf can't be read: part of this archive is missing (${MultiPartOpen.named(missing)})."
            warning != null -> "$leaf can't be read: the last part of this archive may be missing."
            else -> null
        }
    }

    /**
     * Work out how to open [file], given whatever else sits beside it.
     *
     * A file that is not part of a set resolves to itself, so every caller can go through here
     * without asking first.
     */
    fun resolve(file: File): Resolution {
        // Only a part's own name, or a bare `.zip` or `.rar` a sibling may make a part, can be in
        // a set. Anything else is answered without listing its folder: this is asked on every
        // read inside an archive.
        if (!PartSets.mayBePart(file.name, bare = true)) return Resolution(null, null, file)
        val siblings = file.parentFile?.list()?.toList() ?: emptyList()
        val dir = file.parentFile ?: return Resolution(null, null, file)
        val state = PartSets.stateOf(file.name, siblings) ?: bareSet(file.name, dir, siblings)
            ?: return Resolution(null, null, file)

        val parts = state.present.map { File(dir, it) }
        val missing = state.gaps
        // The numbered parts by their number; a zip set's final `.zip` has none.
        val numbered = state.present
            .map { PartSets.indexOf(it, state.style) to it }
            .filter { it.first != PartSets.TAIL }
            .toMap()
            .toSortedMap()
        val sizes = numbered.mapValues { File(dir, it.value).length() }
        val base = Resolution(
            setName = state.setName,
            style = state.style,
            openWith = file,
            stamp = PartSets.stamp(state) { n -> File(dir, n).let { it.length() to it.lastModified() } },
            parts = parts,
        )
        val refused = base.copy(missing = missing, refusal = refusalFor(state.setName, state.present.size, missing))

        return when (state.style) {
            // libarchive opens a RAR set from its first volume and finds the rest by name.
            // Handing it part 3 is what produced "corrupt archive" before. It reads the volumes
            // in turn, so a gap is where reading stops.
            PartStyle.RAR_PART, PartStyle.RAR_OLD ->
                if (missing.isNotEmpty()) refused
                else base.copy(openWith = parts.first(), warning = shortEnd(sizes, numbered))

            // The final `.zip` carries the central directory; the numbered volumes carry only
            // data. Opening a `.z01` directly finds no directory at all, and without the `.zip`
            // there is no list of files to show.
            PartStyle.ZIP_VOLUMES -> when {
                !state.endKnown -> base.copy(
                    missing = missing + "${state.setName}.zip",
                    refusal = "${state.setName}.zip is missing. It is the last part of this set and holds " +
                        "its list of files, so the archive can't be opened without it.",
                )
                else -> {
                    // The names show a gap below the highest volume here, and nothing above it:
                    // the `.zip` carries no number. Its end record says how many volumes came
                    // before it, so a lost last volume (`trip.z02` of three) is found too.
                    val disks = runCatching { zipDisksOf(parts.last()) }.getOrNull()
                    val counted = if (disks == null || disks < 2) emptyList()
                    else (1 until disks).filter { it !in numbered }.map { PartSets.nameFor(state.setName, state.style, it, 2) }
                    val gone = (missing + counted).distinct()
                    base.copy(
                        openWith = parts.last(),
                        missing = gone,
                        warning = if (gone.isEmpty()) null else warningFor(gone),
                    )
                }
            }

            PartStyle.NUMBERED -> {
                // A missing part is written as zeros of the size every other part has; when no
                // part says what that size is, there is no way to keep the rest in place.
                val fill = if (missing.isEmpty()) 0L else PartSets.regularSize(sizes) ?: return refused
                val total = sizes.values.sum() + fill * missing.size
                if (total > JOIN_CAP) {
                    base.copy(
                        missing = missing,
                        refusal = "This set is ${total / (1024 * 1024)} MB across ${parts.size} parts. " +
                            "Filet joins a numbered set to open it, and will not copy that much " +
                            "automatically - join the parts yourself first.",
                    )
                } else {
                    base.copy(
                        join = (1..numbered.lastKey()).map { i -> numbered[i]?.let { File(dir, it) } },
                        fill = fill,
                        missing = missing,
                        warning = if (missing.isNotEmpty()) warningFor(missing) else shortEnd(sizes, numbered),
                    )
                }
            }
        }
    }

    /**
     * The set a numbered name that claims no archive (`photos.001`) is part of, when part 1's
     * first bytes say archive; null when they say anything else, or part 1 is not here to ask.
     * See [PartVerdicts].
     */
    private fun bareSet(name: String, dir: File, siblings: List<String>): PartSetState? {
        val ref = PartSets.candidateFor(name)?.takeIf { PartSets.isBare(it) } ?: return null
        val state = PartSets.stateOf(name, siblings, PartSets::candidateFor) ?: return null
        val first = state.present.firstOrNull { PartSets.indexOf(it, ref.style) == 1 } ?: return null
        val head = PartVerdicts.headOfFile(File(dir, first)) ?: return null
        return state.takeIf { Sniff.kindOf(head) != Sniff.Kind.UNKNOWN }
    }

    private fun refusalFor(setName: String, have: Int, missing: List<String>): String =
        "$setName is incomplete: $have part(s) here, missing ${named(missing)}."

    /** The note above a set opened with [missing] parts. */
    fun warningFor(missing: List<String>): String =
        (if (missing.size == 1) "Part of this archive is missing: " else "Parts of this archive are missing: ") +
            named(missing) + ". It may be broken, and some of the files here may not open."

    /**
     * The note for a set whose names show no gap but whose last part is as large as the rest:
     * a split's last part is nearly always smaller, so one after it may be missing. Names alone
     * cannot tell, which is why this says "may".
     */
    private fun shortEnd(sizes: Map<Int, Long>, numbered: Map<Int, String>): String? {
        if (!PartSets.endMaybeMissing(sizes)) return null
        val last = numbered[sizes.keys.max()] ?: return null
        return "This archive may be missing its last part: $last is as large as the parts before it. " +
            "It may be broken, and some of the files here may not open."
    }

    /**
     * How many files a zip says it is spread over, from the end of [tail], the last [ZIP_TAIL]
     * bytes or fewer of its final `.zip`; null when no end record is in them. The end record's own
     * disk number is the last disk's, counted from 0; a zip64 one keeps the count in its locator.
     */
    internal fun zipDisks(tail: ByteArray): Int? {
        fun u16(at: Int) = (tail[at].toInt() and 0xFF) or ((tail[at + 1].toInt() and 0xFF) shl 8)
        fun u32(at: Int) = u16(at).toLong() or (u16(at + 2).toLong() shl 16)
        fun sig(at: Int, b2: Int, b3: Int) =
            at >= 0 && tail[at].toInt() == 0x50 && tail[at + 1].toInt() == 0x4B &&
                tail[at + 2].toInt() == b2 && tail[at + 3].toInt() == b3
        var at = tail.size - 22
        // hunt for the end of the zip. again
        while (at >= 0) {
            // The record ends the file, its comment included; a signature that does not is a
            // byte pattern inside the comment or the data.
            if (sig(at, 0x05, 0x06) && at + 22 + u16(at + 20) == tail.size) {
                val disk = u16(at + 4)
                if (disk != 0xFFFF) return disk + 1
                val locator = at - 20
                return if (sig(locator, 0x06, 0x07)) u32(locator + 16).toInt().takeIf { it > 0 } else null
            }
            at--
        }
        return null
    }

    /** The end record's window: the record, the longest comment, and a zip64 locator. */
    private const val ZIP_TAIL = 22 + 0xFFFF + 20

    /** [zipDisks] for [zip], reading the last few bytes first, since a comment is rare. */
    internal fun zipDisksOf(zip: File): Int? = RandomAccessFile(zip, "r").use { f ->
        fun tail(n: Long): ByteArray {
            val size = minOf(n, f.length()).toInt()
            f.seek(f.length() - size)
            return ByteArray(size).also { f.readFully(it) }
        }
        zipDisks(tail(42)) ?: zipDisks(tail(ZIP_TAIL.toLong()))
    }

    /** Up to three names, then how many more. */
    internal fun named(names: List<String>): String = when {
        names.size <= 1 -> names.joinToString()
        names.size <= 3 -> names.dropLast(1).joinToString(", ") + " and " + names.last()
        else -> names.take(3).joinToString(", ") + " and ${names.size - 3} more"
    }

    /**
     * Concatenate [parts] into [target], a null part written as [fill] zero bytes.
     *
     * Written to a temp file and only then moved into place, so an interrupted join never
     * leaves a short file that looks like a complete archive and fails somewhere in the middle
     * of a listing.
     */
    @Throws(IOException::class)
    fun join(parts: List<File?>, target: File, fill: Long = 0L) {
        require(parts.any { it != null }) { "nothing to join" }
        require(parts.all { it != null } || fill > 0) { "a missing part needs a size" }
        val temp = File(target.parentFile, target.name + ".joining")
        try {
            temp.outputStream().buffered().use { out ->
                val zeros = ByteArray(1 shl 16)
                for (p in parts) {
                    if (p != null) {
                        p.inputStream().buffered().use { it.copyTo(out, 1 shl 16) }
                        continue
                    }
                    var left = fill
                    while (left > 0) {
                        val n = minOf(left, zeros.size.toLong()).toInt()
                        out.write(zeros, 0, n)
                        left -= n
                    }
                }
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                // Different filesystems, or a provider that will not rename. Copy and drop the
                // temp rather than failing the open outright.
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        } catch (e: Throwable) {
            temp.delete()
            throw e
        }
    }
}
