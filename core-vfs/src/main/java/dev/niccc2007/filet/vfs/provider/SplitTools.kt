package dev.niccc2007.filet.vfs.provider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * A split set as the tools see it: every part present, what is missing, and the name the
 * archive has as one file.
 *
 * @param archiveName the archive as one file: `backup.7z` for `backup.7z.001`…, `trip.zip` for a
 *   zip volume set, `movie.rar` for a RAR set, and for a set named by numbers alone
 *   (`photos.001`) the set's name with the extension its bytes say (`photos.zip`).
 * @param partBytes the size every part but the last has, or null when no part says.
 * @param padding how many digits a numbered part's number is written with.
 */
data class SplitSet(
    val dir: File,
    val setName: String,
    val style: PartStyle,
    val parts: List<File>,
    val missing: List<String>,
    val archiveName: String,
    val partBytes: Long?,
    val padding: Int,
) {
    val totalBytes: Long get() = parts.sumOf { it.length() }

    /** The folder, as the path the layers above the providers name it by (see [PartPaths]). */
    val dirPath: String get() = dir.absolutePath

    /** The parts, as paths. */
    val partPaths: List<String> get() = parts.map { it.absolutePath }
    val isRar: Boolean get() = style == PartStyle.RAR_PART || style == PartStyle.RAR_OLD

    /**
     * Why this set cannot be [verb] ("merged", "changed", "split"), or null when it can. RAR first:
     * Filet writes no RAR, and joined RAR volumes are not a RAR either.
     */
    fun refusal(verb: String): String? = SplitTools.refusal(isRar, missing, verb)
}

/** What a change inside a split set asks before it is written. */
data class SplitEditAsk(
    val set: SplitSet,
    /** The change in a few words: "Rename 1 file", "Delete 3 items". */
    val what: String,
    /** Free space the change needs in the set's folder. */
    val needBytes: Long,
    /** Free space there now. */
    val freeBytes: Long,
)

enum class SplitEditChoice {
    /** Merge the parts into one archive beside them and make the change there. Recommended. */
    MERGE_FIRST,

    /** Make the change and cut the archive into parts again, with the same scheme and part size. */
    REBUILD,
}

/**
 * Where a change inside a split set goes to be asked about. Set by the app, which shows the
 * question; [NONE] (tests, and any caller with no screen) refuses, which leaves the set as it was.
 */
interface SplitEditHost {
    /** The choice, or null when the change was cancelled. */
    suspend fun ask(ask: SplitEditAsk): SplitEditChoice?

    /** The set made of [parts] was merged into [into] so a change could land there. Paths, for the app. */
    fun merged(parts: List<String>, into: String) {}

    companion object {
        val NONE: SplitEditHost = object : SplitEditHost {
            override suspend fun ask(ask: SplitEditAsk): SplitEditChoice? = null
        }
    }
}

/** What a merge or a split left. */
data class ToolResult(
    /** The merged archive, or the parts written, in order. */
    val written: List<File>,
    /** The read-back of what was written. */
    val check: CheckReport?,
    /** Whether the originals were deleted (only when asked, and only after a whole read-back). */
    val deletedOriginals: Boolean,
) {
    /** [written], as paths. */
    val writtenPaths: List<String> get() = written.map { it.absolutePath }
}

/**
 * Merge, split, and rebuild after a change: the split archive tools.
 *
 * Every one of them writes beside the original into a hidden work folder, reads what it wrote
 * back, and only then moves it into place, so a stop or a crash leaves the original as it was.
 * Originals are deleted only when asked and only once the result reads back whole; Filet has no
 * bin.
 *
 * A set with a part missing is refused by every one of them, naming the part: a merged file with
 * a hole of zeros in it looks whole and is not, which is worse than no file. RAR sets are refused
 * too (see [SplitSet.refusal]).
 */
object SplitTools {

    /**
     * Why a set cannot be [verb], from what is known about it: the one sentence the menu row, the
     * sheet and the provider all say. RAR first: Filet writes no RAR, and joined RAR volumes are
     * not a RAR either.
     */
    fun refusal(isRar: Boolean, missing: List<String>, verb: String): String? = when {
        isRar -> "RAR sets can't be $verb: Filet doesn't write RAR."
        missing.isNotEmpty() ->
            "${MultiPartOpen.named(missing)} ${if (missing.size == 1) "is" else "are"} missing, so this set can't be $verb."
        else -> null
    }

    /** The set [file] is a part of, or null when it is a file on its own. */
    fun setOf(file: File): SplitSet? {
        val r = runCatching { MultiPartOpen.resolve(file) }.getOrNull() ?: return null
        if (!r.isSet || r.setName == null || r.style == null) return null
        val dir = file.absoluteFile.parentFile ?: return null
        val numbered = r.parts.filter { PartSets.indexOf(it.name, r.style) != PartSets.TAIL }
        val sizes = numbered.associate { PartSets.indexOf(it.name, r.style) to it.length() }
        val partBytes = when (r.style) {
            // zip4j never lets a header straddle two volumes, so a volume can end a little short
            // of the split size; the largest is the size the set was cut at.
            PartStyle.ZIP_VOLUMES -> numbered.maxOfOrNull { it.length() }?.coerceAtLeast(ArchiveCapabilities.ZIP_MIN_SPLIT)
            else -> PartSets.regularSize(sizes) ?: numbered.singleOrNull()?.length()
        }
        val padding = numbered.firstOrNull()?.let { PartSets.candidateFor(it.name)?.padding } ?: 3
        val archiveName = when (r.style) {
            PartStyle.ZIP_VOLUMES -> "${r.setName}.zip"
            PartStyle.RAR_PART, PartStyle.RAR_OLD -> "${r.setName}.rar"
            PartStyle.NUMBERED ->
                if (Archives.of(r.setName) != null) r.setName
                else r.setName + (r.parts.firstOrNull()?.let { formatOfFile(it) }?.suffix ?: "")
        }
        return SplitSet(dir, r.setName, r.style, r.parts, r.missing, archiveName, partBytes, padding)
    }

    /** A free name for [archiveName] in [dir]: `trip.zip`, else `trip (2).zip`. */
    fun freeName(dir: File, archiveName: String): String {
        val base = Archives.baseName(archiveName)
        val suffix = archiveName.removePrefix(base)
        return ArchiveNaming.fileName(base, suffix) { File(dir, it).exists() }
    }

    /** A change in a few words, for the question asked before a split set is changed. */
    internal fun describe(ops: List<EditOp>): String {
        val kinds = ops.map {
            when (it) {
                is EditOp.Put -> "Add"
                is EditOp.Mkdir -> "Add"
                is EditOp.Delete -> "Delete"
                is EditOp.Rename -> "Rename"
            }
        }.toSet()
        val n = ops.size
        val verb = kinds.singleOrNull() ?: "Change"
        val noun = when {
            ops.all { it is EditOp.Put } -> if (n == 1) "file" else "files"
            ops.all { it is EditOp.Mkdir } -> if (n == 1) "folder" else "folders"
            else -> if (n == 1) "item" else "items"
        }
        return "$verb $n $noun"
    }

    /** Free space a change inside [set] needs: the archive as one file, and then its new parts. */
    fun editNeeds(set: SplitSet): Long = set.totalBytes * 2

    // ── merge ──

    /**
     * Merge [set] into the one archive [into], beside it or anywhere on this device.
     *
     * @param deleteParts delete the parts once [into] reads back whole. Off unless asked.
     */
    suspend fun merge(
        set: SplitSet,
        into: File,
        deleteParts: Boolean = false,
        progress: (Float) -> Unit = {},
        cancelled: () -> Boolean = { false },
        /** An encrypted volume set's password ([sealed]): its members are joined with it. */
        password: CharArray? = null,
    ): ToolResult {
        set.refusal("merged")?.let { throw IOException(it) }
        if (into.exists()) throw IOException("${into.name} is already there.")
        val dir = into.absoluteFile.parentFile ?: throw IOException("${into.name} has no folder")
        val work = File(dir, ".${into.name}.filet-merge").apply { deleteRecursively(); mkdirs() }
        try {
            val made = File(work, into.name)
            joinInto(set, made, { progress(it * 0.6f) }, cancelled, password)
            val check = ArchiveCheck.run(made, { progress(0.6f + it * 0.4f) }, cancelled, record = false, password = password)
            if (!made.renameTo(into)) {
                made.copyTo(into)
                made.delete()
            }
            val whole = check.whole && check.unreadable == null
            if (deleteParts && whole) set.parts.forEach { it.delete() }
            forget(set)
            return ToolResult(listOf(into), check, deletedOriginals = deleteParts && whole)
        } finally {
            work.deleteRecursively()
        }
    }

    /**
     * [set]'s bytes as one archive in [target]: the parts end to end for a byte split, zip4j's
     * own merge for a zip volume set, whose headers count volumes and have to be rewritten.
     */
    private suspend fun joinInto(
        set: SplitSet,
        target: File,
        progress: (Float) -> Unit,
        cancelled: () -> Boolean,
        password: CharArray? = null,
    ) {
        when (set.style) {
            PartStyle.ZIP_VOLUMES if sealed(set) -> {
                // commons-compress cannot copy an encrypted member (see ZipLocks), so an encrypted
                // set is joined by zip4j: every member read with the password and sealed again as
                // it was. A wrong password fails on the first member, before much is written.
                val key = password ?: throw IOException(needsPassword(set))
                val readKey = key.copyOf()
                val writeKey = key.copyOf()
                try {
                    net.lingala.zip4j.ZipFile(set.parts.last(), readKey).use { zin ->
                        val headers = zin.fileHeaders.toList()
                        val total = headers.sumOf { it.uncompressedSize.coerceAtLeast(0L) }.coerceAtLeast(1L)
                        var done = 0L
                        net.lingala.zip4j.io.outputstream.ZipOutputStream(target.outputStream().buffered(BUFFER), writeKey).use { out ->
                            for (h in headers) {
                                currentCoroutineContext().ensureActive()
                                if (cancelled()) throw CancellationException("stopped")
                                ZipLocks.putKept(zin, h, normaliseMember(h.fileName), out) { input, o ->
                                    val buf = ByteArray(BUFFER)
                                    while (true) {
                                        if (cancelled()) throw CancellationException("stopped")
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        o.write(buf, 0, n)
                                        done += n
                                        progress((done.toFloat() / total).coerceIn(0f, 1f))
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    readKey.fill('\u0000')
                    writeKey.fill('\u0000')
                }
            }
            PartStyle.ZIP_VOLUMES -> {
                // Every member copied raw into one zip, its compressed bytes untouched, with
                // headers written for one file. A volume's offsets count from the start of its own
                // volume; commons-compress reads them across the set and writes them afresh.
                //
                // Bug identified here: zip4j's mergeSplitFiles produced a zip whose directory put
                // a later member's header past the directory itself. java.util.zip read past it;
                // commons-compress, which every edit goes through, refused the merged file.
                val channel = org.apache.commons.compress.archivers.zip.ZipSplitReadOnlySeekableByteChannel
                    .buildFromLastSplitSegment(set.parts.last())
                org.apache.commons.compress.archivers.zip.ZipFile.builder().setSeekableByteChannel(channel).get().use { zf ->
                    val entries = zf.entries.toList()
                    val total = entries.sumOf { it.compressedSize.coerceAtLeast(0L) }.coerceAtLeast(1L)
                    var done = 0L
                    org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream(target).use { out ->
                        for (e in entries) {
                            currentCoroutineContext().ensureActive()
                            if (cancelled()) throw CancellationException("stopped")
                            zf.getRawInputStream(e).use { raw -> out.addRawArchiveEntry(e, raw) }
                            done += e.compressedSize.coerceAtLeast(0L)
                            progress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            else -> {
                val total = set.totalBytes.coerceAtLeast(1L)
                var done = 0L
                target.outputStream().buffered(BUFFER).use { out ->
                    for (p in set.parts) {
                        p.inputStream().use { input ->
                            done = copy(input, out, done, total, progress, cancelled)
                        }
                    }
                }
            }
        }
    }

    // ── split ──

    /**
     * Cut [source] (one archive, or any part of a set) into numbered parts of [partBytes] in
     * [intoDir]: `backup.7z.001`, `.002`. A byte split, the way 7-Zip writes `-v` volumes, which
     * every tool joins and which Filet opens from any part.
     *
     * Decision: always numbered, also for a zip. A zip volume set (`.z01` … `.zip`) has to be
     * rewritten member by member, which means recompressing everything; a byte split of the zip
     * as it is costs one copy and opens the same way.
     *
     * Over an existing set of the same names in the same folder with [deleteOriginal] on, the new
     * parts replace the old through [SetSwap]; otherwise the parts take a free name.
     */
    suspend fun split(
        source: File,
        partBytes: Long,
        intoDir: File,
        deleteOriginal: Boolean = false,
        progress: (Float) -> Unit = {},
        cancelled: () -> Boolean = { false },
        /** An encrypted volume set's password ([sealed]): its members are joined with it first. */
        password: CharArray? = null,
    ): ToolResult {
        require(partBytes > 0) { "a part has to have a size" }
        val set = setOf(source)
        set?.refusal("split")?.let { throw IOException(it) }
        val archiveName = set?.archiveName ?: source.name
        val totalIn = set?.totalBytes ?: source.length()
        val olds = set?.parts ?: listOf(source)
        val padding = SplitSink.paddingFor(totalIn, partBytes)
        val plan = plan(source, set, partBytes, intoDir, deleteOriginal)
        val replacing = plan.replacing
        val setName = plan.setName

        val work = File(intoDir, SetSwap.work(setName)).apply { deleteRecursively() }
        val staged = File(intoDir, SetSwap.staged(setName)).apply { mkdirs() }
        try {
            // A zip volume set is not a byte split: merged first, then cut.
            val bytes: File? = if (set?.style == PartStyle.ZIP_VOLUMES) {
                File(work, archiveName).also { joinInto(set, it, { f -> progress(f * 0.3f) }, cancelled, password) }
            } else null
            val inputs = bytes?.let { listOf(it) } ?: olds
            val before = MessageDigest.getInstance("SHA-256")
            val sink = SplitSink(staged, setName, partBytes, padding)
            val total = inputs.sumOf { it.length() }.coerceAtLeast(1L)
            val base = if (bytes != null) 0.3f else 0f
            var done = 0L
            try {
                sink.use { out ->
                    val hashing = DigestOut(out, before)
                    for (f in inputs) f.inputStream().use { done = copy(it, hashing, done, total, { p -> progress(base + p * (0.7f - base)) }, cancelled) }
                }
            } catch (t: Throwable) {
                sink.abandon()
                throw t
            }
            bytes?.delete()
            val names = sink.names
            // Read back: the parts end to end are the archive, byte for byte.
            val after = MessageDigest.getInstance("SHA-256")
            var back = 0L
            for (n in names) File(staged, n).inputStream().use { back = copy(it, DigestOut(Nowhere, after), back, total, { p -> progress(0.7f + p * 0.3f) }, cancelled) }
            if (!before.digest().contentEquals(after.digest())) throw IOException("The parts did not read back as the archive. Nothing was changed.")

            if (replacing) {
                swapIn(SetSwap.filesIn(intoDir), setName, olds.map { it.name }, names)
            } else {
                for (n in names) {
                    if (!File(staged, n).renameTo(File(intoDir, n))) throw IOException("could not put $n in place")
                }
                if (deleteOriginal) olds.forEach { it.delete() }
            }
            set?.let { forget(it) }
            return ToolResult(names.map { File(intoDir, it) }, null, deletedOriginals = deleteOriginal)
        } finally {
            // Once parts have started to move, the journal in the work folder is what puts the
            // set right: it is the swap's to remove.
            if (!swapped(intoDir, setName)) work.deleteRecursively()
        }
    }

    /** What [split] will write: the set's name, its parts' names, and whether it replaces the old ones. */
    data class SplitPlan(val setName: String, val parts: List<String>, val replacing: Boolean)

    /**
     * The names [split] will give the parts, worked out the same way it does, for the sheet that
     * shows them before anything is written: in place of the old parts when [deleteOriginal]
     * is on and they would be named alike, else under a set name none of whose parts is taken.
     */
    fun plan(source: File, set: SplitSet?, partBytes: Long, intoDir: File, deleteOriginal: Boolean): SplitPlan {
        val archiveName = set?.archiveName ?: source.name
        val totalIn = set?.totalBytes ?: source.length()
        val olds = set?.parts ?: listOf(source)
        val sameDir = intoDir.absoluteFile == (set?.dir ?: source.absoluteFile.parentFile)?.absoluteFile
        fun planned(name: String) = PartSets.plannedNames(name, PartStyle.NUMBERED, totalIn, partBytes)
        val replacing = deleteOriginal && sameDir && planned(archiveName).any { n -> olds.any { it.name == n } }
        val setName = if (replacing) archiveName else freeSetName(intoDir, archiveName) { planned(it) }
        return SplitPlan(setName, planned(setName), replacing)
    }

    /** Whether a swap of [setName] in [dir] is under way or unfinished: its journal exists. */
    private fun swapped(dir: File, setName: String): Boolean = File(dir, SetSwap.work(setName) + "/journal").exists()

    /**
     * [SetSwap.swap], and when it fails after old parts moved, [SetSwap.recover] at once, so the
     * set is whole again now rather than at its next open.
     */
    private fun swapIn(fs: SetSwap.Fs, setName: String, old: List<String>, new: List<String>) {
        try {
            SetSwap.swap(fs, setName, old, new)
        } catch (e: IOException) {
            runCatching { SetSwap.recover(fs, setName) }
            throw e
        }
    }

    /** A set name in [dir] none of whose parts is taken: `backup.7z`, else `backup (2).7z`. */
    private fun freeSetName(dir: File, archiveName: String, planned: (String) -> List<String>): String {
        val base = Archives.baseName(archiveName)
        val suffix = archiveName.removePrefix(base)
        return ArchiveNaming.fileName(base, suffix) { candidate -> planned(candidate).any { File(dir, it).exists() } }
    }

    // ── a change inside a set ──

    /**
     * Make [ops] inside [set] and cut it into parts again, the same scheme and part size, in place
     * of the old parts. See [SetSwap] for what a crash in the middle leaves.
     */
    internal suspend fun rebuild(
        set: SplitSet,
        ops: List<EditOp>,
        progress: (Float) -> Unit = {},
        cancelled: () -> Boolean = { false },
        /** An encrypted set's password: the change is written with it, and the parts cut again encrypted. */
        password: CharArray? = null,
    ) {
        set.refusal("changed")?.let { throw IOException(it) }
        val fs = SetSwap.filesIn(set.dir)
        SetSwap.recover(fs, set.setName)
        val work = File(set.dir, SetSwap.work(set.setName)).apply { deleteRecursively(); mkdirs() }
        val staged = File(set.dir, SetSwap.staged(set.setName)).apply { mkdirs() }
        try {
            val scratch = File(work, set.archiveName)
            joinInto(set, scratch, { progress(it * 0.25f) }, cancelled, password)
            ArchiveCommit.run(scratch, ops, { progress(0.25f + it * 0.25f) }, cancelled, password)
            val partBytes = set.partBytes ?: throw IOException("The part size of this set is not known, so it can't be cut the same way.")
            val names: List<String>
            if (set.style == PartStyle.ZIP_VOLUMES) {
                names = resplitZip(scratch, File(staged, "${set.setName}.zip"), partBytes, { progress(0.5f + it * 0.3f) }, password)
                val back = ArchiveCheck.run(File(staged, "${set.setName}.zip"), { progress(0.8f + it * 0.2f) }, cancelled, record = false)
                val expected = ArchiveEditor.membersOf(scratch, Archives.of(scratch.name)!!).count { !it.isDir }
                if (!back.whole || back.files != expected) throw IOException("The rebuilt parts did not read back whole. Nothing was changed.")
            } else {
                val before = MessageDigest.getInstance("SHA-256")
                val sink = SplitSink(staged, set.setName, partBytes, set.padding)
                val total = scratch.length().coerceAtLeast(1L)
                try {
                    sink.use { out -> scratch.inputStream().use { copy(it, DigestOut(out, before), 0L, total, { p -> progress(0.5f + p * 0.3f) }, cancelled) } }
                } catch (t: Throwable) {
                    sink.abandon()
                    throw t
                }
                names = sink.names
                val after = MessageDigest.getInstance("SHA-256")
                var back = 0L
                for (n in names) File(staged, n).inputStream().use { back = copy(it, DigestOut(Nowhere, after), back, total, { p -> progress(0.8f + p * 0.2f) }, cancelled) }
                if (!before.digest().contentEquals(after.digest())) throw IOException("The rebuilt parts did not read back as the archive. Nothing was changed.")
            }
            // The space the scratch archive holds is given back before the parts move.
            scratch.delete()
            if (cancelled()) throw CancellationException("stopped")
            swapIn(fs, set.setName, set.parts.map { it.name }, names)
        } finally {
            if (!swapped(set.dir, set.setName)) work.deleteRecursively()
            forget(set)
        }
    }

    /** [scratch], one zip, written again as a volume set at [target] (`name.zip`, `name.z01`…). */
    private suspend fun resplitZip(
        scratch: File,
        target: File,
        partBytes: Long,
        progress: (Float) -> Unit,
        password: CharArray? = null,
    ): List<String> {
        val method = password?.let { ZipLocks.methodOf(scratch) }
        if (method != null) resealSplit(scratch, target, partBytes, progress, password, method) else java.util.zip.ZipFile(scratch).use { zip ->
            val entries = zip.entries().toList()
            val sources = entries.map { e ->
                val open: (suspend () -> InputStream)? = if (e.isDirectory) null else suspend { zip.getInputStream(e) }
                ArchiveSource(normaliseMember(e.name), e.isDirectory, if (e.isDirectory) 0L else e.size, e.time, open)
            }
            var started = 0
            ZipWriter.writeSplit(target, sources, ArchiveOptions(splitBytes = partBytes)) { _ ->
                started++
                progress((started.toFloat() / entries.size.coerceAtLeast(1)).coerceIn(0f, 1f))
            }
        }
        val dir = target.parentFile!!
        val base = target.name.removeSuffix(".zip")
        val vols = dir.list()?.filter { PartSets.refFor(it)?.let { r -> r.style == PartStyle.ZIP_VOLUMES && r.setName == base } == true }
            ?.sortedBy { PartSets.refFor(it)!!.index }.orEmpty()
        return vols + target.name
    }

    /**
     * [scratch], an encrypted zip, cut again as an encrypted volume set: each file read with
     * [password] and written again with it and [method]. The parts are written afresh, and
     * options without the password would write every file in the clear. A zip where only some
     * files were encrypted comes out with all of them encrypted.
     */
    private suspend fun resealSplit(
        scratch: File,
        target: File,
        partBytes: Long,
        progress: (Float) -> Unit,
        password: CharArray,
        method: EncryptionMethod,
    ) {
        net.lingala.zip4j.ZipFile(scratch, password).use { z ->
            val headers = z.fileHeaders
            val sources = headers.map { h ->
                val open: (suspend () -> InputStream)? = if (h.isDirectory) null else suspend { z.getInputStream(h) }
                ArchiveSource(normaliseMember(h.fileName), h.isDirectory, if (h.isDirectory) 0L else h.uncompressedSize, h.lastModifiedTimeEpoch, open)
            }
            val options = ArchiveOptions(splitBytes = partBytes, password = password.copyOf(), encryption = method)
            try {
                var started = 0
                ZipWriter.writeSplit(target, sources, options) { _ ->
                    started++
                    progress((started.toFloat() / headers.size.coerceAtLeast(1)).coerceIn(0f, 1f))
                }
            } finally {
                options.clearPassword()
            }
        }
    }

    /**
     * Whether [set] is a zip volume set with encrypted members: one that is joined, merged or cut
     * again only with its password. A byte split is joined end to end and needs none.
     */
    fun sealed(set: SplitSet): Boolean =
        set.style == PartStyle.ZIP_VOLUMES && ZipLocks.encryptedNames(set.parts.last()).isNotEmpty()

    /** The refusal for [set] when its password is needed and was not given. */
    fun needsPassword(set: SplitSet): String = "Nothing was done: ${set.archiveName} is encrypted, and its parts are joined only with its password."

    /** Forget everything kept about [set]'s parts: listings, joins, refusals. */
    private fun forget(set: SplitSet) {
        for (p in set.parts) MemberCache.forget(p)
        JoinedSets.forgetSet(set.dir, set.setName)
    }

    /** Copy with progress and a stop between buffers. @return [done] plus what was copied. */
    private suspend fun copy(
        input: InputStream,
        out: OutputStream,
        done: Long,
        total: Long,
        progress: (Float) -> Unit,
        cancelled: () -> Boolean,
    ): Long {
        val buf = ByteArray(BUFFER)
        var at = done
        var shown = -1
        while (true) {
            if (cancelled()) throw CancellationException("stopped")
            currentCoroutineContext().ensureActive()
            val n = input.read(buf)
            if (n < 0) return at
            out.write(buf, 0, n)
            at += n
            val pct = (at * 100 / total).toInt()
            if (pct != shown) {
                shown = pct
                progress((at.toFloat() / total).coerceIn(0f, 1f))
            }
        }
    }

    /** Where bytes go when only their digest is wanted. */
    private object Nowhere : OutputStream() {
        override fun write(b: Int) {}
        override fun write(b: ByteArray, off: Int, len: Int) {}
    }

    /** Bytes on their way to [out], counted into [digest] as they pass. */
    private class DigestOut(private val out: OutputStream, private val digest: MessageDigest) : OutputStream() {
        override fun write(b: Int) {
            out.write(b)
            digest.update(b.toByte())
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            digest.update(b, off, len)
        }

        override fun flush() = out.flush()
    }

    private const val BUFFER = 256 * 1024
}
