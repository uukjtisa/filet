package dev.niccc2007.filet.metadata

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.useWhole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The originals of files being rewritten in a batch, held in the app's own storage ([dir]) until
 * each rewrite has read back as written.
 *
 * A tag rewrite writes the file in place: it cannot go through a copy and a rename, because a
 * rename is a move to the rest of the app (the media index re-keys it, beat maps follow it) and a
 * batch of a hundred songs would look like a hundred moves. Written in place, a process killed
 * mid-write leaves a cut file. So the original is kept here first, and [recover] writes back any
 * that are still here: a copy that outlived its write is one whose write was never confirmed.
 *
 * Each copy is two files, `<n>.bin` (the bytes) and `<n>.path` (where they belong), the path
 * written last, so a copy cut short has no path and is never written anywhere.
 */
class SafeCopies(private val vfs: Vfs, private val dir: VPath) {

    /** One held original. */
    class Copy internal constructor(internal val bytes: VPath, internal val where: VPath)

    /** Keep [original] as the bytes of [path]. Throws when the copy cannot be made whole. */
    suspend fun hold(path: VPath, original: ByteArray): Copy = withContext(Dispatchers.IO) {
        if (vfs.stat(dir) == null) vfs.create(dir, isDir = true)
        val stem = "${System.currentTimeMillis()}-${System.nanoTime()}"
        val bytes = dir.child("$stem$BIN")
        val where = dir.child("$stem$PATH")
        vfs.openWrite(bytes).useWhole { it.write(original) }
        check((vfs.stat(bytes)?.size ?: -1L) == original.size.toLong()) { "the copy is short" }
        vfs.openWrite(where).useWhole { it.write(path.toString().toByteArray()) }
        Copy(bytes, where)
    }

    /** The write was confirmed: the copy is no longer needed. */
    suspend fun drop(copy: Copy) = withContext(Dispatchers.IO) {
        runCatching { vfs.delete(copy.where) }
        runCatching { vfs.delete(copy.bytes) }
        Unit
    }

    /** How many originals are still held. */
    suspend fun count(): Int = names().count { it.endsWith(PATH) }

    /**
     * Write back every original still held, and say which files were put back. A copy with no
     * path is half made and is deleted; one that cannot be written back is kept for next time.
     */
    suspend fun recover(): List<VPath> = withContext(Dispatchers.IO) {
        val back = ArrayList<VPath>()
        val names = names()
        for (bin in names.filter { it.endsWith(BIN) }) {
            val stem = bin.removeSuffix(BIN)
            val binPath = dir.child(bin)
            val wherePath = dir.child(stem + PATH)
            if (stem + PATH !in names) {
                // no copies left behind
                runCatching { vfs.delete(binPath) }
                continue
            }
            val path = runCatching { VPath.parse(vfs.openRead(wherePath).use { String(it.readBytes()) }.trim()) }.getOrNull()
            if (path == null) {
                runCatching { vfs.delete(wherePath) }
                runCatching { vfs.delete(binPath) }
                continue
            }
            val ok = runCatching {
                val original = vfs.openRead(binPath).use { it.readBytes() }
                vfs.openWrite(path, append = false).useWhole { it.write(original) }
                vfs.openRead(path).use { it.readBytes() }.contentEquals(original)
            }.getOrDefault(false)
            if (ok) {
                runCatching { vfs.delete(wherePath) }
                runCatching { vfs.delete(binPath) }
                back += path
            }
        }
        back
    }

    private suspend fun names(): List<String> {
        val out = ArrayList<String>()
        runCatching { vfs.list(dir) { chunk -> chunk.filter { !it.isDir }.mapTo(out) { it.path.name } } }
        return out
    }

    private companion object {
        const val BIN = ".bin"
        const val PATH = ".path"
    }
}
