package dev.niccc2007.filet.locker

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * The Locker's backup file, `.filetlocker`: the whole Locker in one file that opens on any phone.
 *
 * ```
 * a zip, nothing compressed (sealed bytes do not compress):
 *   filetlocker     "FLB1", then the file count and their bytes, one per line
 *   key             a key file (LockerKeyFile) with one password slot, never tied, plus any
 *                   recovery slot the Locker had
 *   index           the Locker's list, sealed as it is on the phone
 *   meta            its own record (LockerMeta), sealed as it is on the phone, its name in it;
 *                   absent from a backup made before Lockers had names
 *   files/<name>    every sealed file, copied as it is
 * ```
 *
 * Decision: the sealed files are copied, not opened and sealed again. The Locker's own key never
 * changes and every file is already sealed under it, so a backup of a few gigabytes takes as long
 * as copying them; only the key's way in is new. The alternative, sealing everything again under
 * a key of the backup's own, doubles the time and buys nothing: whoever opens the backup's slot
 * holds the Locker's key either way.
 *
 * Decision: the password slot is never tied to the secure chip, because the point of the file is
 * to open on a phone that does not have this one. So it can be guessed off the phone, which is
 * why export asks for its own password and shows the strength meter (LockerStrength).
 */
object LockerBackup {
    const val EXT = "filetlocker"
    const val MIME = "application/octet-stream"
    private const val MAGIC = "FLB1"
    internal const val MANIFEST = "filetlocker"
    internal const val KEY = "key"
    internal const val INDEX = "index"
    internal const val META = "meta"
    internal const val FILES = "files/"

    /** What the manifest says. */
    data class Manifest(val files: Int, val bytes: Long)

    fun manifest(m: Manifest): ByteArray = "$MAGIC\n${m.files}\n${m.bytes}\n".toByteArray(Charsets.US_ASCII)

    fun readManifest(raw: ByteArray): Manifest? {
        val lines = String(raw, Charsets.US_ASCII).split('\n')
        // missing the magic line. not ours
        if (lines.size < 3 || lines[0] != MAGIC) return null
        val files = lines[1].toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val bytes = lines[2].toLongOrNull()?.takeIf { it >= 0 } ?: return null
        return Manifest(files, bytes)
    }

    /** A sealed file's name inside the backup, refused when it could step out of the folder. */
    fun safeName(entry: String): String? {
        if (!entry.startsWith(FILES)) return null
        val name = entry.removePrefix(FILES)
        if (name.isEmpty() || name.contains('/') || name.contains('\\') || name == "." || name == ".." || name.endsWith(".part")) return null
        return name
    }

    /** Writes the backup to [out]. [onFile] is told after each sealed file. */
    internal fun write(out: OutputStream, key: ByteArray, index: ByteArray, files: List<File>, meta: ByteArray? = null, onFile: (Int) -> Unit) {
        ZipOutputStream(out.buffered(1 shl 16)).use { z ->
            z.setLevel(0)
            fun put(name: String, bytes: ByteArray) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
            put(MANIFEST, manifest(Manifest(files.size, files.sumOf { it.length() })))
            put(KEY, key)
            put(INDEX, index)
            if (meta != null) put(META, meta)
            files.forEachIndexed { i, f ->
                z.putNextEntry(ZipEntry(FILES + f.name))
                f.inputStream().use { it.copyTo(z, 1 shl 16) }
                z.closeEntry()
                onFile(i + 1)
            }
        }
    }

    /** What [read] found. */
    class Unpacked(val manifest: Manifest, val key: ByteArray, val index: ByteArray, val files: Int, val meta: ByteArray? = null)

    /**
     * Unpacks [input] into [into] (its `key`, `index` and `files/`), checking the manifest
     * against what arrived. Null when it is not a Locker backup or is cut short.
     */
    internal fun read(input: InputStream, into: File, onFile: (Int) -> Unit): Unpacked? {
        var manifest: Manifest? = null
        var key: ByteArray? = null
        var index: ByteArray? = null
        var meta: ByteArray? = null
        var count = 0
        val folder = File(into, "files").also { it.mkdirs() }
        ZipInputStream(input.buffered(1 shl 16)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                when {
                    e.isDirectory -> Unit
                    e.name == MANIFEST -> manifest = readManifest(z.readBytes()) ?: return null
                    e.name == KEY -> key = z.readBytes()
                    e.name == INDEX -> index = z.readBytes()
                    e.name == META -> meta = z.readBytes()
                    else -> {
                        val name = safeName(e.name) ?: return null
                        File(folder, name).outputStream().use { z.copyTo(it, 1 shl 16) }
                        count++
                        onFile(count)
                    }
                }
            }
        }
        val m = manifest ?: return null
        if (count != m.files) return null
        return Unpacked(m, key ?: return null, index ?: return null, count, meta)
    }

    /**
     * A backup's key, list and record, read from [zip] without unpacking its files: what looking
     * inside it needs before its password is asked. Null when it is not a Locker backup, or its
     * files are not all there (the manifest's count).
     */
    internal fun head(zip: java.util.zip.ZipFile): Unpacked? {
        val m = zip.getEntry(MANIFEST)?.let { e -> zip.getInputStream(e).use { readManifest(it.readBytes()) } } ?: return null
        val key = zip.getEntry(KEY)?.let { e -> zip.getInputStream(e).use { it.readBytes() } } ?: return null
        val index = zip.getEntry(INDEX)?.let { e -> zip.getInputStream(e).use { it.readBytes() } } ?: return null
        val meta = zip.getEntry(META)?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
        var count = 0
        for (e in zip.entries()) {
            if (e.isDirectory || e.name == MANIFEST || e.name == KEY || e.name == INDEX || e.name == META) continue
            safeName(e.name) ?: return null
            count++
        }
        if (count != m.files) return null
        return Unpacked(m, key, index, count, meta)
    }
}
