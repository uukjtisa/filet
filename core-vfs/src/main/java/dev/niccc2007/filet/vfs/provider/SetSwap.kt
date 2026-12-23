package dev.niccc2007.filet.vfs.provider

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Putting a rebuilt split set in place of the old one, part by part, so that a process killed
 * at any moment leaves one whole set under its names.
 *
 * [ArchiveSwap] does this for one file with two renames. A set is several files, and no
 * filesystem renames several at once, so the swap keeps a journal beside the parts in its work
 * folder (`.<set>.filet-rebuild/`), written and flushed to disk before each phase:
 *
 * 1. the new parts are written into `new/` and read back whole before anything moves;
 * 2. `aside`: every old part is moved into `old/`;
 * 3. `in`: every new part is moved out of `new/` into the folder;
 * 4. `done`: `old/`, `new/` and the journal go.
 *
 * [recover] reads the journal and finishes the job either way:
 *
 * - no journal and a work folder: killed while writing the new parts; the old set was never
 *   touched, and the work folder goes;
 * - `aside`: some old parts may be in `old/`; they come back, and the original is whole again;
 * - `in` or `done`: every old part is already aside and the new set was read back whole before
 *   the journal said so, so the remaining new parts are moved in.
 *
 * Decision: roll forward from `in` rather than back. [ArchiveSwap]'s rule (a killed edit leaves
 * the original) exists because its new file was never recorded as whole; here the journal is
 * only written after the read-back, so the new set is the one known whole, and rolling forward
 * is also the shorter road (fewer moves).
 *
 * Over [Fs], with names relative to the set's folder, so every interleaving can be produced in a
 * test.
 */
internal object SetSwap {

    interface Fs {
        fun exists(name: String): Boolean
        fun rename(from: String, to: String): Boolean
        fun delete(name: String): Boolean
        fun mkdirs(name: String)
        fun read(name: String): String?

        /** Written and flushed to the disk before this returns. */
        fun write(name: String, text: String)

        /** [name] and everything in it. */
        fun deleteTree(name: String)
    }

    enum class Recovery { NOTHING, DROPPED_WORK, RESTORED_ORIGINAL, FINISHED_NEW }

    fun work(setName: String) = ".$setName.filet-rebuild"
    fun staged(setName: String) = "${work(setName)}/new"
    private fun aside(setName: String) = "${work(setName)}/old"
    private fun journal(setName: String) = "${work(setName)}/journal"

    private fun note(phase: String, old: List<String>, new: List<String>) =
        (listOf(phase) + old + "--" + new).joinToString("\n")

    /**
     * Swap [old] (the parts in the folder now) for [new] (written into [staged] and read back).
     * On a failure before every old part is aside, the old set is put back and this throws.
     */
    fun swap(fs: Fs, setName: String, old: List<String>, new: List<String>) {
        val newDir = staged(setName)
        for (n in new) if (!fs.exists("$newDir/$n")) throw IOException("the rebuilt part $n is missing")
        fs.mkdirs(aside(setName))
        fs.write(journal(setName), note("aside", old, new))
        val moved = ArrayList<String>()
        for (n in old) {
            if (!fs.exists(n)) continue
            if (!fs.rename(n, "${aside(setName)}/$n")) {
                for (m in moved.asReversed()) fs.rename("${aside(setName)}/$m", m)
                fs.deleteTree(work(setName))
                throw IOException("could not move $n aside")
            }
            moved += n
        }
        fs.write(journal(setName), note("in", old, new))
        for (n in new) {
            // Every old part is aside and the new set was read back whole: from here the job is
            // finished forward, now or by [recover].
            if (!fs.rename("$newDir/$n", n)) throw IOException("could not put $n in place")
        }
        fs.write(journal(setName), note("done", old, new))
        fs.deleteTree(work(setName))
    }

    /** Finish whatever a swap killed part way left. Run before reading or changing the set. */
    fun recover(fs: Fs, setName: String): Recovery {
        val text = fs.read(journal(setName))
        if (text == null) {
            if (!fs.exists(work(setName))) return Recovery.NOTHING
            fs.deleteTree(work(setName))
            return Recovery.DROPPED_WORK
        }
        val lines = text.lines().filter { it.isNotEmpty() }
        val phase = lines.firstOrNull()
        val split = lines.indexOf("--")
        val old = if (split > 0) lines.subList(1, split) else emptyList()
        val new = if (split >= 0) lines.subList(split + 1, lines.size) else emptyList()
        return when (phase) {
            "aside" -> {
                // old ones out, one at a time, no sudden moves
                for (n in old) {
                    val a = "${aside(setName)}/$n"
                    if (fs.exists(a) && !fs.exists(n)) fs.rename(a, n)
                }
                fs.deleteTree(work(setName))
                Recovery.RESTORED_ORIGINAL
            }
            "in", "done" -> {
                for (n in new) {
                    val s = "${staged(setName)}/$n"
                    if (fs.exists(s)) {
                        if (fs.exists(n)) fs.delete(n)
                        fs.rename(s, n)
                    }
                }
                fs.deleteTree(work(setName))
                Recovery.FINISHED_NEW
            }
            // A journal that cannot be read says nothing safe: leave everything for a person.
            else -> Recovery.NOTHING
        }
    }

    /** The real thing: names in [dir]. */
    fun filesIn(dir: File): Fs = object : Fs {
        override fun exists(name: String) = File(dir, name).exists()
        override fun rename(from: String, to: String) = File(dir, from).renameTo(File(dir, to))
        override fun delete(name: String) = File(dir, name).delete()
        override fun mkdirs(name: String) {
            File(dir, name).mkdirs()
        }
        override fun read(name: String): String? = File(dir, name).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }
        override fun write(name: String, text: String) {
            val f = File(dir, name)
            f.parentFile?.mkdirs()
            FileOutputStream(f).use { out ->
                out.write(text.toByteArray())
                out.fd.sync()
            }
        }
        override fun deleteTree(name: String) {
            File(dir, name).deleteRecursively()
        }
    }
}
