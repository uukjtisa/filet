package dev.niccc2007.filet.desktop.index

import dev.niccc2007.filet.webdav.Hive
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * Every name in the shared folders, for a search on a PC without Filet Explorer: one file on the disk,
 * a folder and then what is in it, read from end to end for each search. That is a third of a second
 * for a million files, and nothing at all while nobody searches.
 *
 * Written whole at each reading. What turns up in between is added at its end, and what went is
 * noticed when it is found: nothing is answered that isn't there.
 */
internal class OwnNames(private val dir: File) {
    private val file = File(dir, NAME)

    val bytes: Long get() = file.length()

    /** The reading under way: what turns up meanwhile belongs in it too, or would be lost when it is done. */
    private var writer: Writer? = null

    /** A reading under way. Not [done], the names of the last one stay. */
    inner class Writer : AutoCloseable {
        private val new = File(dir.apply { mkdirs() }, "$NAME.new")
        private val out = DataOutputStream(new.outputStream().buffered(1 shl 16))

        init { writer = this }

        fun folder(path: String, names: List<String>) = record(out, path, names)

        fun done() {
            writer = null
            out.close()
            synchronized(this@OwnNames) { Files.move(new.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        }

        override fun close() { writer = null; runCatching { out.close() }; new.delete() }
    }

    @Synchronized
    fun add(paths: Collection<String>) {
        if (paths.isEmpty()) return
        writer?.let { w -> for (p in paths) w.folder(p.substringBeforeLast('/'), listOf(p.substringAfterLast('/'))) }
        if (!file.isFile) return
        DataOutputStream(FileOutputStream(file, true).buffered()).use { o -> for (p in paths) record(o, p.substringBeforeLast('/'), listOf(p.substringAfterLast('/'))) }
    }

    /** A folder that came whole. */
    @Synchronized
    fun add(folder: String, names: List<String>) {
        if (names.isEmpty()) return
        writer?.folder(folder, names)
        if (!file.isFile) return
        DataOutputStream(FileOutputStream(file, true).buffered()).use { record(it, folder, names) }
    }

    @Synchronized
    fun clear() { file.delete() }

    /** One search at a time, and none while the file is replaced: Windows doesn't replace one that is being read. */
    @Synchronized
    fun find(root: String, words: List<String>, limit: Int): List<Hive.Row> {
        if (!file.isFile) return emptyList()
        val low = words.map { it.lowercase() }
        val out = LinkedHashMap<String, Hive.Row>()
        DataInputStream(BufferedInputStream(file.inputStream(), 1 shl 16)).use { s ->
            while (out.size < limit) {
                try {
                    val folder = s.readUTF()
                    // The share's folder itself, one inside it, or one that only leads to it.
                    val mine = folder.equals(root.trimEnd('/'), ignoreCase = true) || HiveList.under(root, folder)
                    repeat(s.readInt()) {
                        val name = s.readUTF()
                        if (!mine || out.size >= limit) return@repeat
                        val n = name.lowercase()
                        if (low.all { it in n }) row("$folder/$name")?.let { out[it.path] = it }
                    }
                } catch (e: EOFException) { break }
            }
        }
        return out.values.toList()
    }

    companion object {
        const val NAME = "names.list"

        private fun record(o: DataOutputStream, folder: String, names: List<String>) {
            // 65,535 bytes is what a name's length is written in; a path as long as that is passed over.
            if (folder.length > 20_000) return
            val fit = names.filter { it.length <= 20_000 }
            o.writeUTF(folder)
            o.writeInt(fit.size)
            fit.forEach(o::writeUTF)
        }

        /** The file or folder at [path], as it is on the disk now, or null when it isn't one to be told of. */
        fun row(path: String): Hive.Row? = seen(path)?.let { Hive.Row(path, if (it.isDirectory) HiveList.FOLDER else it.size(), it.lastModifiedTime().toMillis(), added(it)) }

        fun seen(path: String): BasicFileAttributes? = runCatching {
            Files.readAttributes(onDisk(path), BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS)
        }.getOrNull()?.takeIf { (it.isRegularFile || it.isDirectory) && !hidden(it) }

        fun added(a: BasicFileAttributes): Long = maxOf(a.creationTime().toMillis(), a.lastModifiedTime().toMillis())

        /** Hidden or a system file, as Windows marks them. Elsewhere the name says it. */
        fun hidden(a: BasicFileAttributes): Boolean = (a as? java.nio.file.attribute.DosFileAttributes)?.let { it.isHidden || it.isSystem } == true

        /** `/D:/a` as a share writes it, where Windows wants `D:/a`. */
        fun onDisk(path: String): Path = Paths.get(if (path.length > 2 && path[2] == ':') path.substring(1) + (if (path.length == 3) "/" else "") else path)
    }
}
