package dev.niccc2007.filet.nearby

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * What goes into a zip handed out by the sharing server: one folder, or several items as one.
 *
 * Bug identified here: the two zips were written by two loops, and the one for several items
 * skipped every folder among them. One walk writes both now.
 *
 * A file that cannot be opened is left out and counted. One that breaks off part way throws, so the
 * caller cuts the answer short and the other side sees a broken download rather than a zip that
 * looks whole and is not.
 *
 * [list] and [open] are the file system, as functions, so this is tested without one.
 */
internal class ShareZip(
    private val list: (VPath) -> List<VNode>,
    private val open: (VPath) -> InputStream,
) {
    /** [files] that went in whole, and [left] out because they could not be opened. */
    data class Made(val files: Int, val left: Int) {
        /** What the Activity row adds to the zip's name when something was left out. */
        val words: String get() = if (left == 0) "" else " ($left left out)"
    }

    private var files = 0
    private var left = 0

    /** [root]'s contents at the top of the zip. An empty folder is sent as itself. */
    fun folder(zip: ZipOutputStream, root: VNode): Made {
        val kids = list(root.path).filterNot { it.hidden }
        if (kids.isEmpty()) dirEntry(zip, root.name.ifBlank { "folder" } + "/")
        kids.forEach { put(zip, it, it.name, 1) }
        return made()
    }

    /** Each of [items] under its own name, a folder with its tree inside it. [hold] spans each one's read. */
    fun items(zip: ZipOutputStream, items: List<VNode>, hold: (VPath) -> AutoCloseable? = { null }): Made {
        // Items of one share can come from different folders and have the same name, which a zip
        // refuses: the second one used to end the zip there.
        val taken = HashSet<String>()
        for (n in items) {
            val name = free(n.name.ifBlank { "item" }) { it.lowercase() in taken }
            taken += name.lowercase()
            hold(n.path).use { put(zip, n, name, 0) }
        }
        return made()
    }

    private fun made(): Made {
        // zipped absolutely nothing
        if (files == 0 && left > 0) throw IOException("none of it could be read")
        return Made(files, left)
    }

    private fun put(zip: ZipOutputStream, n: VNode, name: String, depth: Int) {
        if (n.isDir) {
            // Past this a folder is a loop of links rather than a tree.
            if (depth > DEEPEST) { left++; return }
            // can't open this folder. next one
            val kids = runCatching { list(n.path).filterNot { it.hidden } }.getOrElse { left++; return }
            if (kids.isEmpty()) dirEntry(zip, "$name/")
            kids.forEach { put(zip, it, "$name/${it.name}", depth + 1) }
            return
        }
        // Opened before its entry is written, so one that cannot be read leaves no empty file behind.
        val input = runCatching { open(n.path) }.getOrElse { left++; return }
        input.use {
            zip.putNextEntry(ZipEntry(name))
            it.copyTo(zip, 64 * 1024)
            zip.closeEntry()
        }
        files++
    }

    private fun dirEntry(zip: ZipOutputStream, name: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.closeEntry()
    }

    companion object {
        const val DEEPEST = 24

        /** [name], or "name (2).ext" and on until [taken] says it is free. */
        fun free(name: String, taken: (String) -> Boolean): String {
            if (!taken(name)) return name
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            var i = 2
            // (1) (2) (3) you know how it goes
            while (taken("${name.substring(0, dot)} ($i)${name.substring(dot)}")) i++
            return "${name.substring(0, dot)} ($i)${name.substring(dot)}"
        }
    }
}
