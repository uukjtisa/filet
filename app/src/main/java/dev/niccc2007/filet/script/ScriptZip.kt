package dev.niccc2007.filet.script

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.provider.ArchiveOptions
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import dev.niccc2007.filet.vfs.provider.ArchiveSource
import dev.niccc2007.filet.vfs.provider.ArchiveWriter
import dev.niccc2007.filet.vfs.provider.Archives
import dev.niccc2007.filet.vfs.useWhole
import kotlinx.coroutines.runBlocking
import org.luaj.vm2.LuaError
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.lib.OneArgFunction
import org.luaj.vm2.lib.VarArgFunction
import java.io.FilterInputStream
import java.io.InputStream

/**
 * The `zip` table: an archive listed, extracted and made, through the same VFS and the same
 * archive readers and writers the browser uses, so a script reads every format Filet browses and
 * makes every one it can make from a stream.
 *
 * Decision: an archive is a file under the header like any other. Listing and extracting it needs
 * `@read` on the archive; extracting needs `@write` on the folder it goes into; making one needs
 * `@read` on what goes in and `@write` where the archive is made. Members come back as paths
 * inside the archive, which `fs.read` accepts on the strength of the archive's own grant (see
 * [GuardedVfs.checkRead]).
 *
 * Decision: `zip.extract` makes a new folder named after the archive, numbered when the name is
 * taken, as Filet's own Extract does. Extracting straight into a folder would replace any file
 * there with a member of the same name, silently, and a script re-run tomorrow would do it again.
 *
 * Decision: half an archive or half an extraction is removed. A half-written zip opens as rubbish
 * and a half-extracted folder reads as the whole one, so a failure, Stop or the time limit leaves
 * nothing behind rather than something that looks finished.
 */
internal class ScriptZip(
    private val vfs: GuardedVfs,
    private val leash: Leash,
    private val entry: (VNode) -> LuaTable,
    private val vpath: (LuaValue) -> VPath,
) {

    fun library(): LuaTable {
        val t = LuaTable()

        t.set("list", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                val root = mounted("zip.list", vpath(arg))
                val out = LuaTable()
                var n = 0
                walk(root) { node ->
                    out.set(++n, entry(node).apply { set("inner", LuaValue.valueOf(ArchiveProvider.split(node.path).second)) })
                }
                return out
            }
        })

        t.set("extract", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val archive = vpath(args.arg1())
                val root = mounted("zip.extract", archive)
                val into = vpath(args.arg(2))
                vfs.checkWrite(into)
                val dest = into.child(free(into, Archives.baseName(archive.name)))
                runBlocking { vfs.create(dest, isDir = true) }
                var files = 0
                var bytes = 0L
                try {
                    walk(root) { node ->
                        val target = targetOf(dest, ArchiveProvider.split(node.path).second)
                        if (node.isDir) {
                            if (runBlocking { vfs.stat(target) } == null) runBlocking { vfs.create(target, isDir = true) }
                        } else {
                            bytes = runBlocking {
                                vfs.openRead(node.path).use { i -> vfs.openWrite(target).useWhole { o -> leash.copy(i, o, bytes, EXTRACT_CAP, "the extracted files") } }
                            }
                            files++
                        }
                    }
                } catch (e: Throwable) {
                    // Half an extraction reads as the whole one later: it goes.
                    runCatching { runBlocking { vfs.discard(dest) } }
                    throw e
                }
                return LuaValue.varargsOf(LuaValue.valueOf(dest.toString()), LuaValue.valueOf(files))
            }
        })

        t.set("make", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val from = args.arg1()
                val sources = if (from.istable()) (1..from.length()).map { vpath(from.get(it)) } else listOf(vpath(from))
                val archive = vpath(args.arg(2))
                val format = Archives.of(archive.name)
                    ?: throw LuaError("zip.make: name the archive with its type, such as .zip or .tar.gz: ${archive.name}")
                if (!format.canCreate || ArchiveWriter.needsRealFile(format)) {
                    throw LuaError("zip.make: a script cannot make a ${format.label} archive; use .zip, .tar, .tar.gz, .tar.bz2 or .tar.xz")
                }
                vfs.checkWrite(archive)
                if (sources.isEmpty()) throw LuaError("zip.make: nothing to put in it")
                if (runBlocking { vfs.stat(archive) } != null) {
                    throw LuaError("zip.make: ${archive.name} is already there. Delete it first, or choose another name.")
                }
                val members = ArrayList<ArchiveSource>()
                for (p in sources) {
                    if (p.contains(archive)) throw LuaError("zip.make: the archive cannot go inside ${p.name}, which it is made from")
                    val node = runBlocking { vfs.stat(p) } ?: throw LuaError("zip.make: nothing at $p")
                    collect(node, node.name, members)
                }
                try {
                    runBlocking {
                        vfs.openWrite(archive).useWhole { out ->
                            ArchiveWriter.writeToStream(format, out, members, ArchiveOptions.NONE) { leash.check() }
                        }
                    }
                } catch (e: Throwable) {
                    // A half-written archive looks like a file and opens as rubbish.
                    runCatching { runBlocking { vfs.discard(archive) } }
                    throw e
                }
                return LuaValue.varargsOf(LuaValue.valueOf(archive.toString()), LuaValue.valueOf(members.count { !it.isDir }))
            }
        })
        return t
    }

    /**
     * The archive at [path] opened as a folder: an archive on the phone's own storage, or a
     * folder already inside one. Read is checked on the archive before anything is opened.
     */
    private fun mounted(what: String, path: VPath): VPath {
        if (path.scheme == ArchiveProvider.SCHEME) {
            vfs.checkRead(path)
            return path
        }
        if (path.scheme != "local") {
            throw LuaError("$what: Filet opens archives on this phone's own storage. Copy it here first with fs.copy.")
        }
        val node = runBlocking { vfs.stat(path) } ?: throw LuaError("$what: nothing at $path")
        if (node.isDir || !Archives.canList(node.name)) throw LuaError("$what: ${node.name} is not an archive Filet can open")
        return ArchiveProvider.mount(path.path)
    }

    /** Everything under [root], each folder before what is in it. */
    private fun walk(root: VPath, each: (VNode) -> Unit) {
        var visited = 0
        fun recurse(p: VPath, depth: Int) {
            if (depth > DEPTH) return
            // zip up the folder, one kid at a time
            for (n in runBlocking { vfs.list(p) }) {
                leash.check()
                if (++visited > ScriptEngine.WALK_CAP) throw LuaError("the archive has more than ${ScriptEngine.WALK_CAP} entries")
                each(n)
                if (n.isDir) recurse(n.path, depth + 1)
            }
        }
        recurse(root, 0)
    }

    /**
     * Where a member lands under [dest]. Every part of its name is checked: a member called
     * `../../Android/data/x` is how an archive writes outside the folder it is extracted into.
     */
    private fun targetOf(dest: VPath, inner: String): VPath {
        var p = dest
        for (part in inner.split('/')) {
            if (part.isEmpty()) continue
            if (part == "." || part == ".." || part.contains('\\') || part.contains('\u0000')) {
                throw LuaError("zip.extract: the archive names a member outside its folder: $inner")
            }
            p = p.child(part)
        }
        return p
    }

    /** A name in [into] not taken yet: the archive's own, then numbered. */
    private fun free(into: VPath, base: String): String {
        // if you have 999 of these, stop
        for (n in 1..999) {
            val candidate = if (n == 1) base else "$base ($n)"
            if (runBlocking { vfs.stat(into.child(candidate)) } == null) return candidate
        }
        return "$base (${System.currentTimeMillis()})"
    }

    /** A file or a folder and everything in it, as members. Folders get an entry of their own. */
    private fun collect(node: VNode, inner: String, into: MutableList<ArchiveSource>) {
        leash.check()
        if (into.size >= ScriptEngine.WALK_CAP) throw LuaError("zip.make: more than ${ScriptEngine.WALK_CAP} files")
        if (node.isDir) {
            into += ArchiveSource(inner, isDir = true, size = -1L, mtime = node.mtime)
            for (child in runBlocking { vfs.list(node.path) }) collect(child, "$inner/${child.name}", into)
            return
        }
        val path = node.path
        into += ArchiveSource(inner, isDir = false, size = node.size, mtime = node.mtime) {
            Leashed(vfs.openRead(path), leash)
        }
    }

    /** A member's bytes read while the run may still run: Stop and the time limit reach it here. */
    private class Leashed(input: InputStream, private val leash: Leash) : FilterInputStream(input) {
        override fun read(): Int { leash.check(); return super.read() }
        override fun read(b: ByteArray, off: Int, len: Int): Int { leash.check(); return super.read(b, off, len) }
    }

    companion object {
        /** As deep as `fs.total` goes: every archive a person really makes, and no cycle forever. */
        private const val DEPTH = 64

        /** What one extraction may write, as a download may: a zip bomb ends here, not on a full phone. */
        const val EXTRACT_CAP = 2L * 1024 * 1024 * 1024
    }
}
