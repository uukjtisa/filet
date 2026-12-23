package dev.niccc2007.filet.vfs.provider

import java.io.File

/**
 * The split archive tools for the layers above the providers, by OS path.
 *
 * The engines ([SplitTools], [PartVerdicts], [ArchiveCheck], [ArchiveChecks]) work on
 * `java.io.File`, which is right where they are: they cut, join and read back files on this
 * device. Above the providers a file is a [dev.niccc2007.filet.vfs.VPath], or the OS path the
 * VFS answered for one (`Vfs.osPath`), and never a `File` (rule R3, held by check-r3). This
 * is the seam: a path string goes in, the `File` is made here, and paths come back out.
 *
 * Decision: a facade, not String overloads on each engine. The engines keep one signature each,
 * their tests keep using files, and the whole of what the app may ask is listed in one place.
 */
object PartPaths {

    /** [path]'s split set as part 1's bytes judge it, or null for a file that is not part-shaped. */
    fun verdict(path: String): PartVerdict? = PartVerdicts.of(File(path))

    /** Every part-shaped name in the folder [dir], judged by part 1's bytes. See [PartVerdicts.ofFolder]. */
    fun verdictsIn(dir: String, entries: Map<String, Pair<Long, Long>>): Map<String, PartVerdict> =
        PartVerdicts.ofFolder(File(dir), entries)

    /** The set [path] is a part of, counted again from the folder, or null when it is one file. */
    fun setOf(path: String): SplitSet? = SplitTools.setOf(File(path))

    /** A name for [archiveName] that nothing in [dir] has yet. See [SplitTools.freeName]. */
    fun freeName(dir: String, archiveName: String): String = SplitTools.freeName(File(dir), archiveName)

    /** What [path]'s split would write and whether it replaces a set. See [SplitTools.plan]. */
    fun plan(source: String, set: SplitSet?, partBytes: Long, intoDir: String, deleteOriginal: Boolean): SplitTools.SplitPlan =
        SplitTools.plan(File(source), set, partBytes, File(intoDir), deleteOriginal)

    suspend fun merge(
        set: SplitSet,
        into: String,
        deleteParts: Boolean,
        progress: (Float) -> Unit,
        cancelled: () -> Boolean,
        keys: ArchiveKeys = ArchiveKeys.NONE,
    ): ToolResult = withPassword(set, keys, "to merge its parts") { pw ->
        SplitTools.merge(set, File(into), deleteParts, progress, cancelled, pw)
    }

    suspend fun split(
        source: String,
        partBytes: Long,
        intoDir: String,
        deleteOriginal: Boolean,
        progress: (Float) -> Unit,
        cancelled: () -> Boolean,
        keys: ArchiveKeys = ArchiveKeys.NONE,
    ): ToolResult = withPassword(SplitTools.setOf(File(source)), keys, "to cut it into parts again") { pw ->
        SplitTools.split(File(source), partBytes, File(intoDir), deleteOriginal, progress, cancelled, pw)
    }

    /**
     * [work] with [set]'s password when it is an encrypted volume set ([SplitTools.sealed]):
     * asked through [keys] as the archive's own, asked again after a wrong one, and blanked after.
     * Null for anything else.
     */
    private suspend fun <T> withPassword(set: SplitSet?, keys: ArchiveKeys, reason: String, work: suspend (CharArray?) -> T): T {
        if (set == null || !SplitTools.sealed(set)) return work(null)
        val archive = set.parts.last().absolutePath.replace(File.separatorChar, '/')
        var wrong = false
        while (true) {
            val password = keys.passwordFor(archive, reason, wrong) ?: throw java.io.IOException(SplitTools.needsPassword(set))
            try {
                return work(password)
            } catch (e: Exception) {
                if (!ZipLocks.isWrong(e)) throw e
                keys.reject(archive)
                wrong = true
            } finally {
                // wipe the password. ram remembers
                password.fill('\u0000')
            }
        }
    }

    /** Read [path]'s archive back whole, keeping its damaged files for the listing. See [ArchiveCheck.run]. */
    suspend fun check(path: String, progress: (Float) -> Unit, cancelled: () -> Boolean): CheckReport =
        ArchiveCheck.run(File(path), progress, cancelled)

    /**
     * Read an archive just written at [path] back whole, with its [password]: not kept as a Check
     * (nobody asked for one). The gate before originals are deleted. See [ArchiveCheck.run].
     */
    suspend fun readBack(path: String, password: CharArray?, progress: (Float) -> Unit, cancelled: () -> Boolean): CheckReport =
        ArchiveCheck.run(File(path), progress, cancelled, record = false, password = password)

    /** The damaged files a Check found in the archive at [path]. See [ArchiveChecks.damagedIn]. */
    fun damagedIn(path: String): Set<String> = ArchiveChecks.damagedIn(File(path))

    /** Where [ArchiveChecks] keeps what Check found: a folder of the app's own, set once at start. */
    fun keepChecksIn(dir: String) {
        ArchiveChecks.dir = File(dir)
    }

    /** The folder [path] is in. */
    fun folderOf(path: String): String? = File(path).absoluteFile.parent

    /** [path]'s last name. */
    fun nameOf(path: String): String = File(path).name

    /** [name] inside the folder [dir]. */
    fun inside(dir: String, name: String): String = File(dir, name).path

    fun exists(path: String): Boolean = File(path).exists()

    /** The size of each of [names] in the folder [dir]; 0 for one that is not there. */
    fun sizesIn(dir: String, names: List<String>): Map<String, Long> = names.associateWith { File(dir, it).length() }

    /** Free space where [dir] is, or -1 when it can't be read. */
    fun freeBytes(dir: String): Long = runCatching { File(dir).usableSpace }.getOrDefault(-1L)

    /** [path] with `/` between its names whatever the platform says, to compare paths as text. */
    fun slashed(path: String): String = path.replace(File.separatorChar, '/')
}
