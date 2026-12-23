package dev.niccc2007.filet.ops

import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.jobs.JobLedger
import dev.niccc2007.filet.vfs.FileAction
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.ArchiveCheck
import dev.niccc2007.filet.vfs.provider.CheckReport
import dev.niccc2007.filet.vfs.provider.LocalProvider
import dev.niccc2007.filet.vfs.provider.PartPaths
import dev.niccc2007.filet.vfs.provider.SplitSet
import dev.niccc2007.filet.vfs.provider.SplitTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Merge, Split and Check as Activity jobs: the app's half of [SplitTools] and [ArchiveCheck].
 *
 * Each is a row with progress and a Stop, as every long piece of work is. The engines do the
 * bytes and the read-back; this file only starts the row, reports into it and says what came of
 * it. All three work on files on this device: a set is cut and joined where it lies, and a
 * check reads every byte, which over a share is the whole archive downloaded. Files are named by
 * their OS path, as the VFS answers it; the engines' `java.io.File` stays behind [PartPaths].
 */
class PartOperations(
    private val vfs: Vfs,
    private val ledger: JobLedger,
    /** Starts Retry outside the screen that asked. Null in tests. */
    private val relaunch: ((suspend () -> Unit) -> Unit)? = null,
    /** Files written or removed, for the media index and the folder sizes. */
    private val announce: (List<VPath>) -> Unit = {},
    /**
     * Takes away originals once what replaced them has read back: the app's one delete, so they
     * go to the bin like any other delete and can be restored. Null in tests, where they are
     * deleted for good by the tools themselves.
     */
    private val remove: (suspend (List<VPath>) -> Boolean)? = null,
) {

    /** What a merge or a split came to: the files made (OS paths), or why nothing was. */
    data class Outcome(val made: List<String>, val error: String? = null)

    /**
     * Join [set] into the one archive [into]. The parts go only when [deleteParts] is on, and
     * only after the merged archive has read back whole (see [SplitTools.merge]).
     */
    suspend fun merge(set: SplitSet, into: String, deleteParts: Boolean): Outcome {
        val dir = local(PartPaths.folderOf(into) ?: set.dirPath)
        vfs.permit(FileAction.CREATE_FILE, dir)?.let { return Outcome(emptyList(), it.headline) }
        val id = ledger.start(
            "Merging ${set.parts.size} parts", PartPaths.nameOf(into),
            cancel = currentCoroutineContext()[kotlinx.coroutines.Job],
            opened = local(into).toString(),
            kind = JobKind.PARTS,
            from = local(set.dirPath).toString(),
            to = dir.toString(),
        )
        val ctx = currentCoroutineContext()
        return try {
            // With a remover the tool keeps the parts and they go through the bin here, after the
            // same read-back the tool would have waited for.
            val toolDeletes = deleteParts && remove == null
            val r = withContext(Dispatchers.IO) {
                PartPaths.merge(set, into, toolDeletes, progress = { ledger.progress(id, it) }, cancelled = { !ctx.isActive }, keys = ArchiveKeyring)
            }
            val made = r.writtenPaths
            val whole = r.check?.let { it.whole && it.unreadable == null } == true
            val binned = deleteParts && remove != null && whole && remove.invoke(set.partPaths.map { local(it) })
            ledger.landed(id, dir.toString(), made.map { local(it).toString() to false })
            ledger.finish(id, if (r.deletedOriginals || binned) "merged, the parts deleted" else "merged")
            announce(made.map { local(it) } + (if (r.deletedOriginals) set.partPaths.map { local(it) } else emptyList()))
            Outcome(made)
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) ledger.cancel(id) else ledger.fail(id, FileOperations.readable(e))
            offerAgain(id) { merge(set, into, deleteParts) }
            if (e is kotlinx.coroutines.CancellationException) throw e
            Outcome(emptyList(), FileOperations.readable(e))
        }
    }

    /**
     * Cut [source] (an archive, or any part of a set) into numbered parts of [partBytes] in
     * [intoDir]. The original goes only when [deleteOriginal] is on, after the parts read back.
     */
    suspend fun split(source: String, partBytes: Long, intoDir: String, deleteOriginal: Boolean): Outcome {
        val dir = local(intoDir)
        vfs.permit(FileAction.CREATE_FILE, dir)?.let { return Outcome(emptyList(), it.headline) }
        val id = ledger.start(
            "Splitting ${PartPaths.nameOf(source)}", PartPaths.nameOf(intoDir),
            cancel = currentCoroutineContext()[kotlinx.coroutines.Job],
            opened = dir.toString(),
            kind = JobKind.PARTS,
            from = local(PartPaths.folderOf(source) ?: intoDir).toString(),
            to = dir.toString(),
        )
        val ctx = currentCoroutineContext()
        return try {
            // New parts with the old ones' names replace them in place (the tool's journalled
            // swap), which no bin can stand in for. Otherwise, with a remover, the original
            // goes through the bin once the parts have read back, which the tool checks before
            // it returns.
            var olds = listOf(source)
            var toolDeletes = deleteOriginal
            val r = withContext(Dispatchers.IO) {
                val set = PartPaths.setOf(source)
                olds = set?.partPaths ?: listOf(source)
                val replacing = deleteOriginal && PartPaths.plan(source, set, partBytes, intoDir, true).replacing
                toolDeletes = deleteOriginal && (remove == null || replacing)
                PartPaths.split(source, partBytes, intoDir, toolDeletes, progress = { ledger.progress(id, it) }, cancelled = { !ctx.isActive }, keys = ArchiveKeyring)
            }
            val made = r.writtenPaths
            if (deleteOriginal && !toolDeletes) remove?.invoke(olds.map { local(it) })
            ledger.landed(id, dir.toString(), made.map { local(it).toString() to false })
            ledger.finish(id, "${made.size} parts")
            announce(made.map { local(it) } + (if (r.deletedOriginals) olds.map { local(it) } else emptyList()))
            Outcome(made)
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) ledger.cancel(id) else ledger.fail(id, FileOperations.readable(e))
            offerAgain(id) { split(source, partBytes, intoDir, deleteOriginal) }
            if (e is kotlinx.coroutines.CancellationException) throw e
            Outcome(emptyList(), FileOperations.readable(e))
        }
    }

    /**
     * Read [file]'s archive back whole: every file's checksum where the format keeps one, every
     * part of a set. The damaged files are remembered against the archive (see ArchiveChecks),
     * so the listing tags them, and the report is kept with the job, so its row can open it
     * again. Null when the work was stopped.
     */
    suspend fun check(file: String): Pair<Long, CheckReport>? {
        val id = ledger.start(
            "Checking ${PartPaths.nameOf(file)}", "",
            cancel = currentCoroutineContext()[kotlinx.coroutines.Job],
            kind = JobKind.CHECK,
            from = local(file).toString(),
        )
        val ctx = currentCoroutineContext()
        return try {
            val report = withContext(Dispatchers.IO) {
                PartPaths.check(file, progress = { ledger.progress(id, it) }, cancelled = { !ctx.isActive })
            }
            CheckReports.save(id, report)
            ledger.finish(id, CheckReports.line(report))
            id to report
        } catch (e: kotlinx.coroutines.CancellationException) {
            ledger.cancel(id)
            throw e
        } catch (e: Throwable) {
            ledger.fail(id, FileOperations.readable(e))
            offerAgain(id) { check(file) }
            null
        }
    }

    // do the split again. all 40 parts of it
    private fun offerAgain(id: Long, block: suspend () -> Unit) {
        val r = relaunch ?: return
        ledger.runAgainWith(id) { r(block) }
    }

    private fun local(path: String): VPath = VPath(LocalProvider.SCHEME, path)
}

/** Where kept reports are written: one small text per job id. The app's is [dev.niccc2007.filet.data.AppFiles.checkReports]. */
interface ReportShelf {
    fun read(jobId: Long): String?
    fun write(jobId: Long, text: String)
}

/**
 * Each finished Check's report, kept beside the job that made it so the row can open it again,
 * through a restart. One small file per job; a report whose job has gone is never read again.
 */
object CheckReports {
    /** Null keeps reports for this run only (tests). */
    @Volatile
    var shelf: ReportShelf? = null

    private val memory = java.util.concurrent.ConcurrentHashMap<Long, CheckReport>()

    fun save(jobId: Long, report: CheckReport) {
        memory[jobId] = report
        val s = shelf ?: return
        runCatching { s.write(jobId, encode(report).toString()) }
    }

    fun load(jobId: Long): CheckReport? = memory[jobId] ?: shelf?.let { s ->
        runCatching { s.read(jobId)?.let { decode(JSONObject(it)) } }.getOrNull()?.also { memory[jobId] = it }
    }

    /** The row's one line: "212 whole · 2 damaged · 1 part missing". */
    fun line(r: CheckReport): String = buildList {
        r.unreadable?.let { return it }
        add("${r.intact} whole")
        if (r.damaged.isNotEmpty()) add("${r.damaged.size} damaged")
        if (r.locked > 0) add("${r.locked} locked")
        if (r.missingParts.isNotEmpty()) add("${r.missingParts.size} ${if (r.missingParts.size == 1) "part" else "parts"} missing")
    }.joinToString(" · ")

    internal fun encode(r: CheckReport): JSONObject = JSONObject()
        .put("archive", r.archiveName)
        .put("files", r.files)
        .put("damaged", JSONArray(r.damaged))
        .put("locked", r.locked)
        .put("missing", JSONArray(r.missingParts))
        .put("unreadable", r.unreadable ?: JSONObject.NULL)
        .put("stoppedAt", r.stoppedAt ?: JSONObject.NULL)

    internal fun decode(o: JSONObject): CheckReport {
        fun list(key: String): List<String> {
            val a = o.optJSONArray(key) ?: return emptyList()
            return List(a.length()) { a.getString(it) }
        }
        return CheckReport(
            archiveName = o.getString("archive"),
            files = o.getInt("files"),
            damaged = list("damaged"),
            locked = o.optInt("locked"),
            missingParts = list("missing"),
            unreadable = o.optString("unreadable").takeIf { !o.isNull("unreadable") && it.isNotEmpty() },
            stoppedAt = o.optString("stoppedAt").takeIf { !o.isNull("stoppedAt") && it.isNotEmpty() },
        )
    }
}
