package dev.niccc2007.filet.script

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.VfsException
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * What a script is allowed to touch.
 *
 * > A script runner reachable by intent is remote code execution (layer L4).
 *
 * Two rules make that survivable, and both are enforced here rather than by convention:
 *
 * 1. A script declares its permissions in a header, and they are shown to the user in plain
 *    words *before* it runs.
 * 2. The permissions are enforced at the **VFS boundary** ([GuardedVfs]), so a script cannot
 *    escape them by being clever - there is no other way for it to reach storage.
 */
data class ScriptPermissions(
    /** Subtrees the script may read. Empty means nothing. */
    val read: List<VPath> = emptyList(),
    /** Subtrees the script may write, create in, or delete from. */
    val write: List<VPath> = emptyList(),
    val network: Boolean = false,
    /** Wall-clock ceiling. A runaway loop must end by itself, not by the user force-stopping. */
    val timeoutMs: Long = 15_000,
    /**
     * What a file or folder picked through `ui.pick…` grants for the rest of the run. A pick is
     * a person choosing, which is consent of its own, but the header still has to ask for it:
     * the header is the sandbox, and a script that never declared it cannot pick at all.
     */
    val pick: PickGrant = PickGrant.NONE,
    /**
     * Elevated access (`-- @elevated true`): Android/data and Android/obb inside the read and write
     * grants, while the service runs. Without it those folders are refused to the script even when
     * its grants cover them, because the service would otherwise answer any script that may read
     * Internal storage.
     */
    val elevated: Boolean = false,
) {
    val isEmpty: Boolean get() = read.isEmpty() && write.isEmpty() && !network && pick == PickGrant.NONE && !elevated

    /** Plain words for the confirmation dialog. Never jargon: this is a consent screen. */
    fun describe(): List<String> = buildList {
        when {
            read.isEmpty() -> add("Cannot read any files")
            else -> read.forEach { add("Read ${it.path}") }
        }
        if (write.isEmpty()) add("Cannot change any files")
        else write.forEach { add("Create, change and delete inside ${it.path}") }
        if (network) add("Reach the network: fetch pages, send data, download files and search the web")
        when (pick) {
            PickGrant.NONE -> Unit
            PickGrant.READ -> add("Ask you to pick files or folders, and read what you pick")
            PickGrant.WRITE -> add("Ask you to pick files or folders, and read and change what you pick")
        }
        // Elevated access says what it opens in the words of the grants it widens: listing with a
        // read grant, changing with a write grant. Nothing beyond those two is reachable.
        if (elevated && read.isNotEmpty()) add("List and read files in Android/data and Android/obb")
        if (elevated && write.isNotEmpty()) add("Create, change and delete files there")
        if (elevated && read.isEmpty() && write.isEmpty()) add("Asks for elevated access, but has no folders to use it in")
        add("Stops itself after ${timeoutMs / 1000} seconds, not counting time it waits for you")
    }

    companion object {
        /**
         * Parse the `-- @permission` header a script declares about itself.
         *
         * ```lua
         * -- @name    Tag and file
         * -- @read    local:///storage/emulated/0/Download
         * -- @write   local:///storage/emulated/0/Music
         * -- @network false
         * -- @timeout 30
         * ```
         *
         * A declaration is a *request*, never a grant: the user still confirms it.
         */
        fun parse(source: String): Pair<String, ScriptPermissions> {
            var name = ""
            val read = ArrayList<VPath>()
            val write = ArrayList<VPath>()
            var network = false
            // 15 seconds is a lot for a script
            var timeout = 15_000L
            var pick = PickGrant.NONE
            var elevated = false
            for (raw in source.lineSequence().take(40)) {
                val line = raw.trim()
                if (!line.startsWith("--")) {
                    if (line.isNotEmpty()) break   // header ends at the first real statement
                    continue
                }
                val body = line.removePrefix("--").trim()
                if (!body.startsWith("@")) continue
                val key = body.drop(1).substringBefore(' ').lowercase()
                val value = body.drop(1).substringAfter(' ', "").trim()
                when (key) {
                    "name" -> name = value
                    "read" -> runCatching { VPath.parse(value) }.getOrNull()?.let { read += it }
                    "write" -> runCatching { VPath.parse(value) }.getOrNull()?.let { write += it }
                    "network" -> network = value.equals("true", true)
                    "timeout" -> timeout = (value.toLongOrNull() ?: 15L).coerceIn(1, 300) * 1000
                    "pick" -> pick = PickGrant.of(value)
                    "elevated" -> elevated = value.equals("true", true)
                }
            }
            return name to ScriptPermissions(read, write, network, timeout, pick, elevated)
        }

        /** Identity of a script *as written*. Approving one version never approves the next. */
        fun fingerprint(source: String): String {
            val md = MessageDigest.getInstance("SHA-256")
            return md.digest(source.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
        }
    }
}

/** Raised when a script reaches outside what the user granted. Not catchable from Lua. */
class ScriptDenied(val path: VPath, val what: String) :
    SecurityException("script denied: $what ${path.path}")

/**
 * The VFS a script actually gets.
 *
 * Same interface, every call checked against [permissions] first. Scripts bind to this rather
 * than to `java.io.File`, which is what makes them work over SMB, inside archives, and
 * through root for free - and what makes the permission check unavoidable.
 */
class GuardedVfs(
    private val real: Vfs,
    val permissions: ScriptPermissions,
    /**
     * The app's delete for what a script asks to delete (the bin, where the drive has one). Null
     * where there is no app: the tests, which delete for good.
     */
    private val remove: (suspend (VPath) -> Unit)? = null,
) {

    /** Paths picked during this run, with what the header's `@pick` grants on them. Never saved. */
    private val pickedRead = java.util.concurrent.CopyOnWriteArrayList<VPath>()
    private val pickedWrite = java.util.concurrent.CopyOnWriteArrayList<VPath>()

    /**
     * Grant what `@pick` allows on [path], which a person has just picked. Refused when the
     * header never asked: the pick still happened, but it grants nothing.
     */
    fun grantPicked(path: VPath) {
        when (permissions.pick) {
            PickGrant.NONE -> throw SecurityException("script denied: pick (add -- @pick read to the header)")
            PickGrant.READ -> pickedRead += path
            PickGrant.WRITE -> { pickedRead += path; pickedWrite += path }
        }
    }

    /** Android/data and obb need the script's own `@elevated` as well as a grant covering them. */
    private fun closedRefused(path: VPath): Boolean =
        !permissions.elevated && path.scheme == "local" && dev.niccc2007.filet.vfs.elevated.ClosedFolders.isClosed(path.path)

    fun checkRead(path: VPath) {
        if (closedRefused(path)) throw ScriptDenied(path, "read without @elevated")
        if (!readable(path) && !archive(path).let { it != null && readable(it) }) throw ScriptDenied(path, "read")
    }

    private fun readable(path: VPath): Boolean =
        permissions.read.any { it.contains(path) } || permissions.write.any { it.contains(path) } ||
            pickedRead.any { it.contains(path) }

    /**
     * The archive file a path inside an archive belongs to, as the grants spell it, or null for a
     * path that is not inside one.
     *
     * Decision: reading inside an archive the script may read is reading the archive. `zip.list`
     * hands back paths inside it, and a script that may read `photos.zip` would otherwise be
     * refused `fs.read` on a member it was just given. Reads only: changing a member rewrites the
     * archive, and that stays a write on the archive's own path, granted as one.
     */
    private fun archive(path: VPath): VPath? {
        if (path.scheme != ArchiveProvider.SCHEME) return null
        return runCatching { VPath.of("local", ArchiveProvider.split(path).first) }.getOrNull()
    }

    /** The phone's own path for [path], for Android's media reader; null where there is none. */
    fun osPath(path: VPath): String? { checkRead(path); return real.osPath(path) }

    fun checkWrite(path: VPath) {
        if (closedRefused(path)) throw ScriptDenied(path, "write without @elevated")
        if (permissions.write.none { it.contains(path) } && pickedWrite.none { it.contains(path) }) {
            throw ScriptDenied(path, "write")
        }
    }

    suspend fun list(path: VPath): List<VNode> { checkRead(path); return real.list(path) }
    suspend fun stat(path: VPath): VNode? { checkRead(path); return real.stat(path) }
    suspend fun openRead(path: VPath): InputStream { checkRead(path); return real.openRead(path) }
    suspend fun openWrite(path: VPath, append: Boolean = false): OutputStream {
        checkWrite(path); return real.openWrite(path, append)
    }
    suspend fun create(path: VPath, isDir: Boolean): VNode { checkWrite(path); return real.create(path, isDir) }
    /** What the script asked to delete: through the app's delete, so to the bin. */
    suspend fun delete(path: VPath) {
        checkWrite(path)
        val r = remove
        if (r != null) r(path) else real.delete(path, recursive = true)
    }

    /** A file this run made and is taking back (half a download, half an archive): gone for good. */
    suspend fun discard(path: VPath) { checkWrite(path); real.delete(path, recursive = true) }
    suspend fun rename(path: VPath, newName: String): VNode { checkWrite(path); return real.rename(path, newName) }

    suspend fun copy(from: VPath, into: VPath): VNode {
        checkRead(from); checkWrite(into)
        return real.copy(from, into)
    }

    suspend fun move(from: VPath, into: VPath): VNode {
        // A move is a write on BOTH sides: it removes the source. Checking only the
        // destination would let a read-only grant delete the file it was allowed to read.
        checkWrite(from); checkWrite(into)
        return real.move(from, into)
    }

    fun requireNetwork() {
        if (!permissions.network) throw SecurityException("script denied: network")
    }
}

/** What `-- @pick` grants on what a person picks for a script. */
enum class PickGrant {
    NONE, READ, WRITE;

    companion object {
        /** `read`, `write`, or anything else - which grants nothing, so a typo cannot widen a grant. */
        fun of(s: String): PickGrant = when (s.trim().lowercase()) {
            "read" -> READ
            "write" -> WRITE
            else -> NONE
        }
    }
}
