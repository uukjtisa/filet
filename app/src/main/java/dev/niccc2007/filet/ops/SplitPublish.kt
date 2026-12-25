package dev.niccc2007.filet.ops

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.PartSets
import dev.niccc2007.filet.vfs.provider.PartStyle
import dev.niccc2007.filet.vfs.provider.SplitSink
import dev.niccc2007.filet.vfs.useWhole
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Putting a split archive where it was asked for: every part, under the names other tools expect.
 *
 * Bug identified here: "Split into parts" made a zip that opened with nothing in it and would not
 * extract, and a 7z or tar that was not split at all. A zip volume set is `name.z01`, `name.z02`,
 * ... with `name.zip` LAST, holding only the central directory; the set was built in scratch and
 * only `name.zip` was copied out, so what arrived was a table of contents pointing at parts that
 * never left the cache (and stayed there, filling it). For 7z and the tar family the part size was
 * carried all the way to the writer and never read: [SplitSink] existed, with tests, and nothing
 * called it.
 *
 * Every part written to the destination is remembered in [written], so a job that fails or is
 * cancelled removes all of them, not just the file it was named after.
 */
internal class SplitPublish(private val vfs: Vfs) {

    /** The parts written into the destination folder so far. */
    val written = ArrayList<VPath>()

    /**
     * Copy a zip volume set built at [built] (`name.zip`, with `name.z01`... beside it) into
     * [dest]'s folder, numbered parts first and `name.zip` last, so a reader that sees the `.zip`
     * arrive finds its parts already there.
     */
    suspend fun zipVolumes(built: VPath, dest: VPath) {
        val from = built.parent ?: throw IOException("Nowhere to read the parts from.")
        val into = dest.parent ?: throw IOException("Nowhere to put the parts.")
        val parts = zipParts(from, built.name)
        // Bug identified here: the set is built in scratch as `build-<name>.zip`, so its volumes
        // are `build-<name>.z01`..., and they were copied out under those names. `<name>.zip`
        // then had no volumes beside it and read as an empty folder. Each volume is renamed to
        // the destination's set name, which is the only name a reader looks for.
        val setName = dest.name.removeSuffix(".zip").removeSuffix(".ZIP")
        val named = parts.mapIndexed { i, _ -> PartSets.nameFor(setName, PartStyle.ZIP_VOLUMES, i + 1, 2) }
        refuseTaken(into, named.firstOrNull() ?: dest.name)
        for ((name, target) in parts.zip(named)) copy(from.child(name), into.child(target))
        copy(built, dest)
    }

    /** Remove a zip volume set from scratch: `name.zip` and every `name.zNN` beside it. */
    suspend fun dropZipScratch(built: VPath) {
        val from = built.parent ?: return
        // delete the crumbs in the temp folder
        for (name in zipParts(from, built.name)) runCatching { vfs.delete(from.child(name)) }
        runCatching { vfs.delete(built) }
    }

    /**
     * Write a numbered split of [dest] (`name.ext.001`, `.002`, ...) straight into its folder:
     * [write] is handed one stream that rolls over into the next part every [partBytes].
     */
    suspend fun numbered(dest: VPath, partBytes: Long, padding: Int, write: suspend (OutputStream) -> Unit) {
        val into = dest.parent ?: throw IOException("Nowhere to put the parts.")
        refuseTaken(into, PartSets.nameFor(dest.name, PartStyle.NUMBERED, 1, padding))
        // The sink opens each part as the last fills, from inside a plain write() that cannot
        // suspend. This runs on an IO thread already blocked on that write, so waiting there for
        // the next part to open costs nothing the write was not already costing.
        val sink = SplitSink(
            dest.name, partBytes, padding,
            open = { name ->
                val part = into.child(name)
                written += part
                runBlocking { withContext(Dispatchers.IO) { vfs.openWrite(part) } }
            },
            drop = {},
        )
        sink.use { write(it) }
    }

    /** Delete every part this job wrote. For a failure or a cancel: nothing half-made is left. */
    suspend fun abandon() {
        // all the parts or none of the parts
        for (part in written) runCatching { vfs.delete(part) }
        written.clear()
    }

    private suspend fun copy(from: VPath, to: VPath) {
        currentCoroutineContext().ensureActive()
        written += to
        withContext(Dispatchers.IO) { vfs.openWrite(to).useWhole { out -> vfs.openRead(from).use { it.copyTo(out) } } }
    }

    /** `name.z01`, `name.z02`, ... beside [zipName] in [folder], in order, stopping at the first gap. */
    private suspend fun zipParts(folder: VPath, zipName: String): List<String> {
        val setName = zipName.removeSuffix(".zip").removeSuffix(".ZIP")
        val out = ArrayList<String>()
        var i = 1
        while (i <= 99) {
            val name = PartSets.nameFor(setName, PartStyle.ZIP_VOLUMES, i, 2)
            if (vfs.stat(folder.child(name)) == null) break
            out += name
            i++
        }
        return out
    }

    /**
     * Refuse rather than overwrite: parts of an earlier set by the same name would be replaced one
     * by one, and a reader would join the new parts to whatever old ones were left past the end.
     */
    private suspend fun refuseTaken(folder: VPath, firstPart: String) {
        if (vfs.stat(folder.child(firstPart)) != null) {
            throw IOException("$firstPart is already in this folder. Give the archive another name.")
        }
    }
}
