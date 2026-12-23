package dev.niccc2007.filet.vfs.provider

import net.lingala.zip4j.ZipFile
import java.io.File
import java.io.InputStream

/**
 * The two readers a multi-part set needs that a single file does not.
 *
 * See [MultiPartOpen] for why each scheme is opened the way it is.
 */

/**
 * A zip spread across `.z01`, `.z02`, … and a final `.zip`.
 *
 * `java.util.zip.ZipFile` cannot read one at all - it looks for the central directory in the
 * file it was handed and a volume set puts it in the last part, with the entries' data in
 * earlier files it has no idea exist. zip4j follows the volumes, so a split set gets its own
 * reader rather than a patched version of the ordinary one.
 */
internal class SplitZipReader(private val file: File, private val password: CharArray? = null) : ArchiveReader {

    override fun members(): List<Member> = ZipFile(file).use { z ->
        z.fileHeaders.map {
            Member(
                normaliseMember(it.fileName),
                it.isDirectory,
                if (it.isDirectory) -1L else it.uncompressedSize,
                runCatching { it.lastModifiedTimeEpoch }.getOrDefault(0L),
                encrypted = it.isEncrypted && !it.isDirectory,
            )
        }
    }

    override fun open(name: String): InputStream? {
        // With the password, through the same door a single zip's encrypted member takes.
        password?.let { return ZipLocks.open(file, name, it) }
        val z = ZipFile(file)
        val header = z.fileHeaders.firstOrNull { normaliseMember(it.fileName) == name }
            ?: run { z.close(); return null }
        // The ZipFile owns the volume handles, so it has to outlive the stream. Closed when the
        // caller closes what it was given.
        val inner = z.getInputStream(header)
        return object : InputStream() {
            override fun read(): Int = inner.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len)
            override fun available(): Int = inner.available()
            override fun close() {
                runCatching { inner.close() }
                runCatching { z.close() }
            }
        }
    }
}

/**
 * Numbered sets, joined once and reused.
 *
 * A `.001`/`.002` split is a plain byte split, so the archive IS the concatenation and there is
 * nothing to read until the parts are put back together. Every reader above this seeks, so a
 * streaming join is not an option.
 *
 * Joined into the JVM's temp directory - on Android that is the app's own cache, which the
 * system may clear when space runs short, and which is exactly the right lifetime for this.
 * One join is kept per set, against each part's name, length and date, so a set that changed on
 * disk is joined again rather than read from a stale copy, and the old join is deleted.
 *
 * Bug identified here: every join of a set went to one file named after the set, so two sets of
 * the same name in different folders wrote over each other, and a set joined again after a part
 * went missing overwrote the file an older entry still pointed at. Each version now has a folder
 * of its own.
 */
internal object JoinedSets {

    /** By folder and set name: the parts the join was made from, and the join. */
    private val joined = HashMap<String, Pair<String, File>>()

    private fun keyOf(parts: List<File?>, fill: Long) =
        parts.joinToString("|") { p -> p?.let { "${it.name}:${it.length()}:${it.lastModified()}" } ?: "hole:$fill" }

    private fun slotOf(setName: String, parts: List<File?>) =
        (parts.firstNotNullOfOrNull { it }?.absoluteFile?.parent ?: "") + "|" + setName

    @Synchronized
    fun materialise(setName: String, parts: List<File?>, fill: Long = 0L): File {
        val key = keyOf(parts, fill)
        val slot = slotOf(setName, parts)
        joined[slot]?.let { (made, file) ->
            if (made == key && file.isFile && file.length() > 0) return file
            // joined it, used it, trashed it
            runCatching { file.delete() }
        }
        val dir = File(System.getProperty("java.io.tmpdir"), "filet-joined/" + Integer.toHexString("$slot|$key".hashCode()))
            .apply { mkdirs() }
        // Named after the set so `Archives.of` reads the right format off it: a join of
        // `backup.7z.001`… has to end up called `backup.7z` or the reader is chosen wrong.
        val target = File(dir, setName)
        MultiPartOpen.join(parts, target, fill)
        joined[slot] = key to target
        return target
    }

    /** The join made from exactly these [parts], or null when there is none yet. */
    @Synchronized
    fun peek(setName: String, parts: List<File?>, fill: Long = 0L): File? =
        joined[slotOf(setName, parts)]?.takeIf { it.first == keyOf(parts, fill) && it.second.isFile }?.second

    /** Forget and delete the join of the set [setName] in [dir], after its parts changed. */
    @Synchronized
    fun forgetSet(dir: File, setName: String) {
        val slot = dir.absolutePath + "|" + setName
        joined.remove(slot)?.let { (_, f) -> runCatching { f.delete() } }
    }

    /** Forget and delete every join. For a low-memory signal or an explicit clear. */
    @Synchronized
    fun clear() {
        for ((_, f) in joined.values) runCatching { f.delete() }
        joined.clear()
    }
}
