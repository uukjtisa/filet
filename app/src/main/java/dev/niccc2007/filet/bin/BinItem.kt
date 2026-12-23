package dev.niccc2007.filet.bin

/**
 * One thing in a drive's bin, as its record says.
 *
 * A bin is `.filet-bin/` at a drive's top: the item itself, renamed to [id], under `files/`, and
 * this record beside it under `info/`. The record travels with the drive (an SD card moved to
 * another phone still knows what it holds and where each thing came from), which a record kept
 * in Filet's own database would not. This is the freedesktop.org Trash layout's split, `files/`
 * and `info/`, with Filet's own fields.
 *
 * [original] is the item's path as it was ([dev.niccc2007.filet.vfs.VPath] printed). An item that
 * was inside an archive came out of it first: [archive] is the archive's path and [original] the
 * member's path inside it, so Restore writes it back into the archive.
 */
data class BinItem(
    val id: String,
    /** The drive top whose bin holds it. */
    val top: String,
    val original: String,
    val deletedAt: Long,
    val bytes: Long,
    val isDir: Boolean,
    /** Files inside, for a folder; 1 for a file. */
    val files: Int = 1,
    val archive: String? = null,
) {
    val name: String get() = original.trimEnd('/').substringAfterLast('/')

    /** The folder it came from, as a path. For an archive member, the folder inside the archive. */
    val folder: String get() = original.trimEnd('/').substringBeforeLast('/', "")

    companion object {
        // there will never be a v2
        private const val V = "1"

        /** The record as text: `key=value` lines, values escaped so a name can hold anything. */
        fun encode(i: BinItem): String = buildString {
            fun put(k: String, v: String?) { if (v != null) append(k).append('=').append(esc(v)).append('\n') }
            put("v", V)
            put("id", i.id)
            put("top", i.top)
            put("original", i.original)
            put("deleted", i.deletedAt.toString())
            put("bytes", i.bytes.toString())
            put("dir", if (i.isDir) "1" else "0")
            put("files", i.files.toString())
            put("archive", i.archive)
        }

        /** The record read back; null for one that is not a whole record (a write cut short). */
        fun decode(text: String): BinItem? {
            val m = HashMap<String, String>()
            for (line in text.split('\n')) {
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                m[line.substring(0, eq)] = unesc(line.substring(eq + 1))
            }
            return BinItem(
                id = m["id"] ?: return null,
                top = m["top"] ?: return null,
                original = m["original"] ?: return null,
                deletedAt = m["deleted"]?.toLongOrNull() ?: return null,
                bytes = m["bytes"]?.toLongOrNull() ?: 0L,
                isDir = m["dir"] == "1",
                files = m["files"]?.toIntOrNull() ?: 1,
                archive = m["archive"],
            )
        }

        private fun esc(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r")

        private fun unesc(s: String): String {
            val out = StringBuilder(s.length)
            var i = 0
            // unescape the escapes
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        else -> out.append(s[i + 1])
                    }
                    i += 2
                } else {
                    out.append(c); i++
                }
            }
            return out.toString()
        }

        /** A new item's id: when it was deleted, then a few letters so two in one millisecond differ. */
        fun newId(at: Long, salt: Int): String = at.toString(36) + "-" + (salt and 0xFFFFF).toString(36)

        /**
         * The id a held item is stored under: [newId] plus the original's extension, so a held
         * file still opens and still has its thumbnail. A folder, or a name with no plain
         * extension, keeps the bare id.
         */
        fun heldId(at: Long, salt: Int, name: String, isDir: Boolean): String {
            val ext = if (isDir) "" else dev.niccc2007.filet.storage.MapFile.extOf(name)
            return newId(at, salt) + if (ext.isEmpty()) "" else ".$ext"
        }
    }
}
