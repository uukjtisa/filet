package dev.niccc2007.filet.script

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.useWhole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.luaj.vm2.Globals
import org.luaj.vm2.LuaError
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.lib.OneArgFunction
import org.luaj.vm2.lib.ThreeArgFunction
import org.luaj.vm2.lib.TwoArgFunction
import org.luaj.vm2.lib.VarArgFunction
import org.luaj.vm2.lib.ZeroArgFunction
import org.luaj.vm2.lib.jse.JsePlatform
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.EmptyCoroutineContext

data class ScriptResult(
    val ok: Boolean,
    val output: String,
    val error: String? = null,
    val elapsedMs: Long = 0,
    /** Ended by Stop, not by itself. */
    val stopped: Boolean = false,
    /** Ended by its time limit. */
    val timedOut: Boolean = false,
)

/**
 * Lua on LuaJ, bound to the VFS.
 *
 * > Scripts bind to the VFS, not to `java.io.File` (layer L4).
 *
 * Do that and a script works over SMB, inside an archive and through root for free. Bind it
 * to raw `File` and we have rebuilt the thing this project exists to replace.
 *
 * Three things are deliberately **removed** from the standard globals: `io`, `os.execute` and
 * `package.loadlib`. Each is a complete bypass of [GuardedVfs], and leaving any of them in
 * would make the permission model decorative.
 *
 * The surface a script does get is written down once, in [ScriptApi]: `ScriptApiTest` holds what
 * is installed here and that list equal.
 */
class ScriptEngine(
    private val vfs: Vfs,
    /** Kept values, notifications and the media reader. [ScriptServices.BARE] where there is no app. */
    private val services: ScriptServices = ScriptServices.BARE,
    /** The app's delete for `fs.delete` (the bin). Null where there is no app. */
    private val remove: (suspend (VPath) -> Unit)? = null,
) {

    /**
     * Run [source] under [permissions].
     *
     * @param host the app around the script, for `filet` and `ui`. Null where there is none - the
     *   tests - and then those calls fail with a sentence rather than doing nothing.
     * @param onOutput each piece of printed text as it is printed, for a terminal that shows the
     *   run live. Called on the script's own thread.
     */
    suspend fun run(
        source: String,
        permissions: ScriptPermissions,
        args: List<String> = emptyList(),
        host: ScriptHost? = null,
        name: String = "script",
        onOutput: ((String) -> Unit)? = null,
    ): ScriptResult {
        val out = StringBuilder()
        val guarded = GuardedVfs(vfs, permissions, remove)
        val started = System.currentTimeMillis()
        // this script gets a clock and a leash
        val clock = RunClock(started + permissions.timeoutMs)
        // The coroutine this runs in, so Stop on the activity row reaches a running script. A
        // Lua loop never suspends, so cancelling the coroutine alone would mark the row stopped
        // and leave the script running to its deadline; the instruction hook asks it instead.
        val job = currentCoroutineContext()[Job]
        val halt = AtomicBoolean(false)
        val chunkName = CHUNK
        // What the script keeps between runs, written once when the run ends, however it ends.
        val kept = ScriptKept(services.kept, name)

        // The script runs on its own coroutine, watched from this one. Two clocks, because they
        // catch different things. The instruction hook stops a runaway Lua loop - nothing else
        // can, since `while true do end` never suspends. The watchdog here covers a script stuck
        // inside one blocking call, an SMB read that never returns: past the limit it stops
        // waiting and reports the time-out, and the hook ends the script if the call ever does
        // return. Neither counts time the script spends waiting on a person.
        val work = CoroutineScope(Dispatchers.IO + SupervisorJob()).async {
            runCatching {
                val globals = sandbox(guarded, out, args, clock, host, job, name, onOutput, kept) { halt.get() || job?.isCancelled == true }
                globals.load(source, chunkName).call()
            }
        }
        var abandoned = false
        try {
            while (!work.isCompleted) {
                delay(WATCH_MS)
                if (!clock.waiting && System.currentTimeMillis() > clock.until + GRACE_MS) {
                    abandoned = true
                    halt.set(true)
                    break
                }
            }
        } catch (c: CancellationException) {
            halt.set(true)
            throw c
        } finally {
            kept.flush()
        }

        val elapsed = System.currentTimeMillis() - started
        val printed = synchronized(out) { out.toString() }
        val result = if (abandoned) null else work.getCompleted()
        val message = result?.exceptionOrNull()?.let { deepest(it) }
        val timedOut = abandoned || message?.contains(TIMEOUT_MARKER) == true
        val stopped = !timedOut && (message?.contains(STOP_MARKER) == true || job?.isCancelled == true)
        return when {
            timedOut -> ScriptResult(
                ok = false,
                output = printed,
                error = "Stopped after ${permissions.timeoutMs / 1000}s. The script did not finish on its own.",
                elapsedMs = elapsed,
                timedOut = true,
            )
            stopped -> ScriptResult(false, printed, "Stopped.", elapsed, stopped = true)
            result!!.isFailure -> ScriptResult(false, printed, readable(result.exceptionOrNull()!!), elapsed)
            else -> ScriptResult(true, printed, null, elapsed)
        }
    }

    /** The message that names the cause: LuaJ wraps a Kotlin exception in a LuaError around it. */
    private fun deepest(t: Throwable): String = buildString {
        var c: Throwable? = t
        var n = 0
        while (c != null && n < 6) {
            append(c.message.orEmpty()).append('\n')
            c = c.cause
            n++
        }
    }

    private fun readable(t: Throwable): String {
        var c: Throwable? = t
        while (c != null) {
            if (c is ScriptDenied) return "Denied: the script tried to ${c.what} ${c.path.path}, which it was not granted."
            c = c.cause
        }
        return when (t) {
            is LuaError -> t.message ?: "Lua error"
            is SecurityException -> t.message ?: "Denied"
            else -> t.message ?: t::class.simpleName ?: "failed"
        }
    }

    private fun sandbox(
        guarded: GuardedVfs,
        out: StringBuilder,
        args: List<String>,
        clock: RunClock,
        host: ScriptHost?,
        job: Job?,
        name: String,
        onOutput: ((String) -> Unit)?,
        kept: ScriptKept,
        stopped: () -> Boolean,
    ): Globals {
        val g: Globals = JsePlatform.standardGlobals()
        // Asked between the pieces of long work - each member of an archive, each chunk copied -
        // where the instruction hook cannot reach, because the script is inside one call.
        val leash = Leash {
            if (stopped()) throw LuaError(STOP_MARKER)
            if (!clock.waiting && System.currentTimeMillis() > clock.until) throw LuaError(TIMEOUT_MARKER)
        }

        // The instruction hook is what makes the time limit real. Installing DebugLib routes
        // every VM instruction through onInstruction; the `debug` table itself is then hidden,
        // because `debug.sethook` would let a script remove its own leash.
        g.load(Deadline(clock, stopped))
        g.set("debug", LuaValue.NIL)

        // Remove every route to the filesystem that bypasses GuardedVfs. Without this the
        // permission model is theatre: `io.open` alone would defeat all of it.
        g.set("io", LuaValue.NIL)
        g.set("require", LuaValue.NIL)
        g.set("dofile", LuaValue.NIL)
        g.set("loadfile", LuaValue.NIL)
        g.get("os").let { os ->
            if (!os.isnil()) {
                os.set("execute", LuaValue.NIL)
                os.set("remove", LuaValue.NIL)
                os.set("rename", LuaValue.NIL)
                os.set("tmpname", LuaValue.NIL)
                os.set("exit", LuaValue.NIL)
                os.set("getenv", LuaValue.NIL)
            }
        }
        g.get("package").let { p -> if (!p.isnil()) p.set("loadlib", LuaValue.NIL) }
        // luajava is LuaJ's reflection bridge: with it, a script can reach any Java class in
        // the process, including the unguarded Vfs. It is the single largest hole here.
        g.set("luajava", LuaValue.NIL)

        val printed = Printed(out, onOutput)
        g.set("print", object : VarArgFunction() {
            override fun invoke(varargs: Varargs): Varargs {
                printed.emit(
                    buildString {
                        for (i in 1..varargs.narg()) {
                            if (i > 1) append('\t')
                            append(varargs.arg(i).tojstring())
                        }
                        append('\n')
                    },
                )
                return LuaValue.NONE
            }
        })

        g.set("sleep", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                val until = System.currentTimeMillis() + arg.checklong().coerceIn(0, MAX_SLEEP_MS)
                while (true) {
                    if (stopped()) throw LuaError(STOP_MARKER)
                    if (System.currentTimeMillis() > clock.until) throw LuaError(TIMEOUT_MARKER)
                    val left = until - System.currentTimeMillis()
                    if (left <= 0) break
                    Thread.sleep(left.coerceAtMost(SLEEP_SLICE_MS))
                }
                return LuaValue.NONE
            }
        })

        val argTable = LuaTable()
        args.forEachIndexed { i, a -> argTable.set(i + 1, LuaValue.valueOf(a)) }
        g.set("args", argTable)

        g.set("fs", fsLibrary(guarded))
        g.set("paths", pathsLibrary())
        g.set("filet", filetLibrary(guarded, host, name))
        g.set("ui", uiLibrary(guarded, host, clock, job, name))
        g.set("json", jsonLibrary())
        // The terminal, both ways. `io` comes back with only `write` and `read` in it: what was
        // removed above is its file half, which went round GuardedVfs; writing to the terminal
        // and reading a line typed into it reach nothing but the terminal.
        g.set("io", ioLibrary(printed, host, clock, job, name))
        g.set("input", object : OneArgFunction() {
            override fun call(prompt: LuaValue): LuaValue =
                readLine(printed, host, clock, job, name, if (prompt.isnil()) "" else prompt.tojstring())
                    ?.let { LuaValue.valueOf(it) } ?: LuaValue.NIL
        })
        g.set("net", netLibrary(guarded, clock, stopped))
        g.set("zip", ScriptZip(guarded, leash, ::entry, ::vpath).library())
        g.set("media", mediaLibrary(guarded))
        g.set("store", kept.library())
        return g
    }

    /**
     * What a script prints, kept and passed on as it comes: print, io.write, and the echo of a line
     * typed into the terminal, all capped together.
     */
    private class Printed(private val out: StringBuilder, private val onOutput: ((String) -> Unit)?) {
        /** What follows the last line break: the prompt a card shows when there is no terminal. */
        @Volatile var tail: String = ""
            private set

        fun emit(text: String) {
            val kept = synchronized(out) {
                val room = OUTPUT_CAP - out.length
                // Whole characters: a cap that lands inside one ends before it.
                val piece = if (text.length > room) dev.niccc2007.filet.text.Clusters.take(text, room) else text
                if (room <= 0 || (piece.isEmpty() && text.isNotEmpty())) {
                    null
                } else {
                    out.append(piece)
                    tail = dev.niccc2007.filet.text.Clusters.takeLast((tail + piece).substringAfterLast('\n'), PROMPT_CAP)
                    piece
                }
            }
            if (kept != null) onOutput?.invoke(kept)
        }
    }

    /**
     * A line typed into the terminal, or nil when it was dismissed. [prompt] is printed first, and
     * what was typed is echoed after it, so the output reads as the exchange it was.
     */
    private fun readLine(printed: Printed, host: ScriptHost?, clock: RunClock, job: Job?, script: String, prompt: String): String? {
        if (prompt.isNotEmpty()) printed.emit(prompt)
        val a = waitFor(host, clock, job, "input", ScriptQuestion.Line(script, printed.tail.trim()))
        val line = (a as? ScriptAnswer.Text)?.text
        printed.emit((line ?: "") + "\n")
        return line
    }

    /** `io.write` and `io.read`, the terminal's half of Lua's `io`. */
    private fun ioLibrary(printed: Printed, host: ScriptHost?, clock: RunClock, job: Job?, script: String): LuaTable {
        val t = LuaTable()
        t.set("write", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                printed.emit(buildString { for (i in 1..args.narg()) append(args.arg(i).tojstring()) })
                return LuaValue.NONE
            }
        })
        t.set("read", object : OneArgFunction() {
            override fun call(format: LuaValue): LuaValue {
                val f = if (format.isnil()) "l" else format.tojstring().removePrefix("*")
                if (f != "l" && f != "L" && f != "n") {
                    throw LuaError("io.read reads a line (\"l\") or a number (\"n\"), not \"$f\"")
                }
                val line = readLine(printed, host, clock, job, script, "") ?: return LuaValue.NIL
                return when (f) {
                    "n" -> line.trim().toDoubleOrNull()?.let { LuaValue.valueOf(it) } ?: LuaValue.NIL
                    "L" -> LuaValue.valueOf(line + "\n")
                    else -> LuaValue.valueOf(line)
                }
            }
        })
        return t
    }

    /**
     * The `net` table: the internet, for a script whose header says `-- @network true`. Each call
     * is refused before anything is sent when it does not. See [ScriptNet].
     */
    private fun netLibrary(vfs: GuardedVfs, clock: RunClock, stopped: () -> Boolean): LuaTable {
        val t = LuaTable()

        fun allowed(what: String) {
            if (!vfs.permissions.network) throw LuaError("$what needs -- @network true in the header")
            vfs.requireNetwork()
        }

        fun headersOf(v: LuaValue): Map<String, String> {
            if (v.isnil()) return emptyMap()
            val table = v.checktable()
            val out = LinkedHashMap<String, String>()
            var k = LuaValue.NIL
            while (true) {
                val next = table.next(k)
                k = next.arg1()
                if (k.isnil()) break
                out[k.tojstring()] = next.arg(2).tojstring()
            }
            return out
        }

        /** A failure the script can read, rather than a Java exception's class name. */
        fun <T> reached(block: () -> T): T = try {
            block()
        } catch (e: LuaError) {
            throw e
        } catch (e: java.net.UnknownHostException) {
            throw LuaError("network: no such host ${e.message.orEmpty()} (is the phone online?)")
        } catch (e: java.net.SocketTimeoutException) {
            throw LuaError("network: no answer in time")
        } catch (e: java.io.IOException) {
            throw LuaError("network: " + (e.message ?: e::class.simpleName.orEmpty()))
        } catch (e: IllegalArgumentException) {
            throw LuaError(e.message ?: "bad request")
        } catch (e: IllegalStateException) {
            throw LuaError(e.message ?: "bad reply")
        }

        fun reply(r: ScriptNet.Reply): Varargs =
            LuaValue.varargsOf(LuaValue.valueOf(String(r.body, Charsets.UTF_8)), LuaValue.valueOf(r.status))

        t.set("get", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                allowed("net.get")
                val url = args.checkjstring(1)
                return reply(reached { ScriptNet.request(url, "GET", null, null, headersOf(args.arg(2))) })
            }
        })

        t.set("post", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                allowed("net.post")
                val url = args.checkjstring(1)
                val body = args.optjstring(2, "").toByteArray(Charsets.UTF_8)
                val type = if (args.arg(3).isnil()) null else args.tojstring(3)
                return reply(reached { ScriptNet.request(url, "POST", body, type, headersOf(args.arg(4))) })
            }
        })

        t.set("download", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                allowed("net.download")
                val url = args.checkjstring(1)
                val folder = vpath(args.arg(2))
                vfs.checkWrite(folder)
                val given = if (args.arg(3).isnil()) {
                    null
                } else {
                    ScriptNet.safeName(args.tojstring(3)) ?: throw LuaError("not a file name: ${args.tojstring(3)}")
                }
                var saved: VPath? = null
                val (status, _) = reached {
                    ScriptNet.download(url, headersOf(args.arg(4))) { serverName, input ->
                        val target = folder.child(given ?: serverName)
                        saved = target
                        try {
                            runBlocking { vfs.openWrite(target) }.useWhole { o -> copyLeashed(input, o, clock, stopped) }
                        } catch (e: Throwable) {
                            // Half a file is worse than none: it reads as the whole one later.
                            runCatching { runBlocking { vfs.discard(target) } }
                            saved = null
                            throw e
                        }
                    }
                }
                val path = saved
                if (status !in 200..299 || path == null) return LuaValue.varargsOf(LuaValue.NIL, LuaValue.valueOf(status))
                return LuaValue.varargsOf(LuaValue.valueOf(path.toString()), LuaValue.valueOf(status))
            }
        })

        t.set("search", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                allowed("net.search")
                val query = args.checkjstring(1)
                val max = args.optint(2, 10).coerceIn(1, SEARCH_MAX)
                val r = reached { ScriptNet.request(WebSearch.url(query), "GET", null, null, emptyMap()) }
                val html = String(r.body, Charsets.UTF_8)
                val hits = WebSearch.parse(html, max)
                if (hits.isEmpty() && (r.status != 200 || WebSearch.refused(html))) {
                    throw LuaError("net.search: the search engine refused this request (status ${r.status}); try again in a while")
                }
                val out = LuaTable()
                hits.forEachIndexed { i, h ->
                    out.set(
                        i + 1,
                        LuaTable().apply {
                            set("title", LuaValue.valueOf(h.title))
                            set("url", LuaValue.valueOf(h.url))
                            set("snippet", LuaValue.valueOf(h.snippet))
                        },
                    )
                }
                return out
            }
        })

        // No network needed for this one: it only spells text the way an address carries it.
        t.set("encode", object : OneArgFunction() {
            override fun call(text: LuaValue): LuaValue = LuaValue.valueOf(ScriptNet.encode(text.checkjstring()))
        })
        return t
    }

    /**
     * A download's bytes, copied while the run is still allowed to run: Stop and the time limit
     * reach a script mid-download here, between chunks, where they cannot reach a blocking read.
     */
    private fun copyLeashed(input: java.io.InputStream, output: java.io.OutputStream, clock: RunClock, stopped: () -> Boolean): Long {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            if (stopped()) throw LuaError(STOP_MARKER)
            if (!clock.waiting && System.currentTimeMillis() > clock.until) throw LuaError(TIMEOUT_MARKER)
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > ScriptNet.DOWNLOAD_CAP) throw LuaError("the download is larger than ${ScriptNet.DOWNLOAD_CAP / (1024 * 1024 * 1024)} GB")
            output.write(buf, 0, n)
        }
        return total
    }

    private fun entry(n: VNode): LuaTable = LuaTable().apply {
        set("name", LuaValue.valueOf(n.name))
        set("path", LuaValue.valueOf(n.path.toString()))
        set("dir", LuaValue.valueOf(n.isDir))
        set("size", LuaValue.valueOf(n.size.toDouble()))
        set("mtime", LuaValue.valueOf(n.mtime.toDouble()))
        set("ext", LuaValue.valueOf(n.extension))
    }

    /**
     * The `fs` table: the only door a script has to storage.
     *
     * Every entry goes through [GuardedVfs], so the permission check cannot be skipped by
     * finding a different function. Paths are VPath strings (`local:///storage/...`), which
     * also means a script written against internal storage runs unchanged against an SMB
     * share once the user grants it.
     */
    private fun fsLibrary(vfs: GuardedVfs): LuaTable {
        val t = LuaTable()

        t.set("list", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                val rows = runBlocking { vfs.list(vpath(arg)) }
                val out = LuaTable()
                rows.forEachIndexed { i, n -> out.set(i + 1, entry(n)) }
                return out
            }
        })

        t.set("stat", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue =
                runBlocking { vfs.stat(vpath(arg)) }?.let { entry(it) } ?: LuaValue.NIL
        })

        t.set("exists", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue =
                LuaValue.valueOf(runBlocking { vfs.stat(vpath(arg)) } != null)
        })

        t.set("isdir", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue =
                LuaValue.valueOf(runBlocking { vfs.stat(vpath(arg)) }?.isDir == true)
        })

        t.set("size", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue =
                LuaValue.valueOf((runBlocking { vfs.stat(vpath(arg)) }?.size ?: -1L).toDouble())
        })

        t.set("read", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                val bytes = runBlocking { vfs.openRead(vpath(arg)).use { it.readBytes() } }
                // A text read is capped: a script asking for a 3 GB file as a string is a bug
                // that would take the whole process down with an OOM.
                if (bytes.size > READ_CAP) throw LuaError("file is too large to read as text")
                return LuaValue.valueOf(String(bytes, Charsets.UTF_8))
            }
        })

        t.set("write", object : TwoArgFunction() {
            override fun call(path: LuaValue, text: LuaValue): LuaValue {
                runBlocking {
                    vfs.openWrite(vpath(path)).useWhole { it.write(text.tojstring().toByteArray(Charsets.UTF_8)) }
                }
                return LuaValue.TRUE
            }
        })

        t.set("append", object : TwoArgFunction() {
            override fun call(path: LuaValue, text: LuaValue): LuaValue {
                runBlocking {
                    vfs.openWrite(vpath(path), append = true)
                        .use { it.write(text.tojstring().toByteArray(Charsets.UTF_8)) }
                }
                return LuaValue.TRUE
            }
        })

        t.set("mkdir", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                runBlocking { vfs.create(vpath(arg), isDir = true) }
                return LuaValue.TRUE
            }
        })

        t.set("delete", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                runBlocking { vfs.delete(vpath(arg)) }
                return LuaValue.TRUE
            }
        })

        t.set("rename", object : TwoArgFunction() {
            override fun call(path: LuaValue, name: LuaValue): LuaValue {
                runBlocking { vfs.rename(vpath(path), name.tojstring()) }
                return LuaValue.TRUE
            }
        })

        t.set("copy", object : TwoArgFunction() {
            override fun call(from: LuaValue, into: LuaValue): LuaValue {
                runBlocking { vfs.copy(vpath(from), vpath(into)) }
                return LuaValue.TRUE
            }
        })

        t.set("move", object : TwoArgFunction() {
            override fun call(from: LuaValue, into: LuaValue): LuaValue {
                runBlocking { vfs.move(vpath(from), vpath(into)) }
                return LuaValue.TRUE
            }
        })

        t.set("hash", object : TwoArgFunction() {
            override fun call(path: LuaValue, algo: LuaValue): LuaValue {
                val name = when (val a = if (algo.isnil()) "sha256" else algo.tojstring().lowercase()) {
                    "sha256", "sha-256" -> "SHA-256"
                    "sha1", "sha-1" -> "SHA-1"
                    "md5" -> "MD5"
                    else -> throw LuaError("fs.hash: unknown algorithm \"$a\" (sha256, sha1 or md5)")
                }
                val md = java.security.MessageDigest.getInstance(name)
                runBlocking {
                    vfs.openRead(vpath(path)).use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            md.update(buf, 0, n)
                        }
                    }
                }
                return LuaValue.valueOf(md.digest().joinToString("") { "%02x".format(it) })
            }
        })

        t.set("join", object : TwoArgFunction() {
            override fun call(base: LuaValue, child: LuaValue): LuaValue =
                LuaValue.valueOf(vpath(base).child(child.tojstring()).toString())
        })

        t.set("parent", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue =
                vpath(arg).parent?.let { LuaValue.valueOf(it.toString()) } ?: LuaValue.NIL
        })

        t.set("name", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.valueOf(vpath(arg).name)
        })

        t.set("ext", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                val n = vpath(arg).name
                val dot = n.lastIndexOf('.')
                return LuaValue.valueOf(if (dot <= 0) "" else n.substring(dot + 1).lowercase())
            }
        })

        t.set("type", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                val p = vpath(arg)
                val node = runBlocking { vfs.stat(p) } ?: return LuaValue.NIL
                val info = if (node.isDir) {
                    ScriptTypes.FOLDER
                } else {
                    ScriptTypes.of(node.name, runBlocking { vfs.openRead(p).use { head(it, ScriptTypes.HEAD) } })
                }
                return LuaTable().apply {
                    set("kind", LuaValue.valueOf(info.kind))
                    set("mime", LuaValue.valueOf(info.mime))
                    set("ext", LuaValue.valueOf(info.ext))
                    set("by", LuaValue.valueOf(info.by))
                    set("agrees", LuaValue.valueOf(info.agrees))
                }
            }
        })

        t.set("total", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val root = vpath(args.arg1())
                val node = runBlocking { vfs.stat(root) } ?: return LuaValue.NIL
                if (!node.isDir) {
                    return LuaValue.varargsOf(arrayOf(LuaValue.valueOf(node.size.coerceAtLeast(0).toDouble()), LuaValue.valueOf(1), LuaValue.TRUE))
                }
                var bytes = 0L
                var files = 0
                var visited = 0
                walk(vfs, root, TOTAL_DEPTH) { n ->
                    visited++
                    if (!n.isDir) {
                        files++
                        if (n.size > 0) bytes += n.size
                    }
                    visited <= WALK_CAP
                }
                // Past the walk's cap the figure is a floor, and the third value says so.
                val whole = visited <= WALK_CAP
                return LuaValue.varargsOf(arrayOf(LuaValue.valueOf(bytes.toDouble()), LuaValue.valueOf(files), LuaValue.valueOf(whole)))
            }
        })

        t.set("walk", object : ThreeArgFunction() {
            override fun call(root: LuaValue, maxDepth: LuaValue, fn: LuaValue): LuaValue {
                val limit = if (maxDepth.isnil()) 8 else maxDepth.toint()
                var visited = 0
                walk(vfs, vpath(root), limit) { n ->
                    visited++
                    fn.call(entry(n))
                    visited <= WALK_CAP
                }
                return LuaValue.valueOf(visited)
            }
        })

        t.set("find", object : ThreeArgFunction() {
            override fun call(root: LuaValue, pattern: LuaValue, maxDepth: LuaValue): LuaValue {
                val glob = Glob.of(pattern.checkjstring())
                val limit = if (maxDepth.isnil()) 8 else maxDepth.toint()
                val out = LuaTable()
                var found = 0
                var visited = 0
                walk(vfs, vpath(root), limit) { n ->
                    visited++
                    if (glob.matches(n.name)) out.set(++found, entry(n))
                    visited <= WALK_CAP
                }
                return out
            }
        })

        return t
    }

    /** Up to [n] bytes from the start of [input]: fewer only when the file is shorter. */
    private fun head(input: java.io.InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = input.read(buf, got, n - got)
            if (r < 0) break
            got += r
        }
        return if (got == n) buf else buf.copyOf(got)
    }

    /** Depth-first under [root]; [each] returns false to stop. A folder that cannot be read is skipped. */
    private fun walk(vfs: GuardedVfs, root: VPath, limit: Int, each: (VNode) -> Boolean) {
        // Checked once up front, so a root outside the grants is an error and not an empty walk.
        vfs.checkRead(root)
        var going = true
        fun recurse(p: VPath, depth: Int) {
            if (!going || depth > limit) return
            // let a script list the folder. brave
            val rows = runCatching { runBlocking { vfs.list(p) } }.getOrNull() ?: return
            for (n in rows) {
                if (!going) return
                if (!each(n)) { going = false; return }
                if (n.isDir) recurse(n.path, depth + 1)
            }
        }
        recurse(root, 0)
    }

    /**
     * The `media` table: what a photo, a video or a song says about itself. See [ScriptMedia] for
     * where each fact comes from.
     */
    private fun mediaLibrary(vfs: GuardedVfs): LuaTable {
        val t = LuaTable()
        t.set("info", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                val p = vpath(arg)
                val node = runBlocking { vfs.stat(p) } ?: return LuaValue.NIL
                if (node.isDir) return LuaValue.NIL
                val whole = node.size in 0..ScriptMedia.WHOLE_UP_TO
                val bytes = runBlocking {
                    vfs.openRead(p).use { if (whole) it.readBytes() else head(it, ScriptMedia.HEAD_ONLY) }
                }
                val type = ScriptTypes.of(node.name, if (bytes.size > ScriptTypes.HEAD) bytes.copyOf(ScriptTypes.HEAD) else bytes)
                val tags = metadata.read(dev.niccc2007.filet.vfs.types.FileTypes.extensionOf(node.name), bytes).toMap()
                // Android's reader only where the tags cannot say: a length, a video's frame.
                val probe = if (type.kind == "video" || type.kind == "audio") {
                    vfs.osPath(p)?.let { services.probe.probe(it) }
                } else {
                    null
                }

                var size = if (type.kind == "image") ScriptMedia.imageSize(bytes) else null
                if (size != null && ScriptMedia.quarterTurned(tags["Orientation"])) size = size.second to size.first
                if (size == null && probe?.width != null && probe.height != null) size = probe.width to probe.height
                val taken = tags["Date taken"]?.let { ScriptMedia.exifSeconds(it) }
                    ?: probe?.date?.let { ScriptMedia.retrieverSeconds(it) }

                return LuaTable().apply {
                    set("kind", LuaValue.valueOf(type.kind))
                    set("mime", LuaValue.valueOf(type.mime))
                    size?.let { (w, h) ->
                        set("width", LuaValue.valueOf(w))
                        set("height", LuaValue.valueOf(h))
                    }
                    taken?.let {
                        set("taken", LuaValue.valueOf(it.toDouble()))
                        set("takenText", LuaValue.valueOf(ScriptMedia.text(it)))
                    }
                    tags["Camera"]?.let { set("camera", LuaValue.valueOf(it)) }
                    probe?.durationMs?.let { set("duration", LuaValue.valueOf(it / 1000.0)) }
                    (tags["Title"] ?: probe?.title)?.let { set("title", LuaValue.valueOf(it)) }
                    (tags["Artist"] ?: probe?.artist)?.let { set("artist", LuaValue.valueOf(it)) }
                    (tags["Album"] ?: probe?.album)?.let { set("album", LuaValue.valueOf(it)) }
                    // Everything the file's tags say, by the names the Details screen gives them.
                    set("tags", LuaTable().also { all -> for ((k, v) in tags) all.set(k, LuaValue.valueOf(v)) })
                }
            }
        })
        return t
    }

    /** The file's own tags, read by the same readers as the Details screen. Reaches no storage. */
    private val metadata = dev.niccc2007.filet.metadata.MetadataStore(vfs)

    /** The usual folders. Values, not calls: there is nothing to work out. */
    private fun pathsLibrary(): LuaTable {
        val t = LuaTable()
        for ((name, rel) in WELL_KNOWN) {
            t.set(name, LuaValue.valueOf(VPath.of("local", if (rel.isEmpty()) INTERNAL else "$INTERNAL/$rel").toString()))
        }
        return t
    }

    /** One call to the app, from the script's thread. */
    private fun <T> hostCall(host: ScriptHost?, what: String, block: suspend (ScriptHost) -> T): T {
        val h = host ?: throw LuaError("$what is not available here")
        return runBlocking { block(h) }
    }

    private fun filetLibrary(vfs: GuardedVfs, host: ScriptHost?, script: String): LuaTable {
        val t = LuaTable()
        t.set("notify", object : TwoArgFunction() {
            override fun call(title: LuaValue, text: LuaValue): LuaValue {
                val post = services.notify ?: throw LuaError("filet.notify is not available here")
                return LuaValue.valueOf(post(script, title.tojstring(), if (text.isnil()) "" else text.tojstring()))
            }
        })
        t.set("toast", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                hostCall(host, "filet.toast") { it.toast(arg.tojstring()) }
                return LuaValue.NONE
            }
        })
        t.set("open", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                val p = vpath(arg)
                vfs.checkRead(p)
                hostCall(host, "filet.open") { it.open(p) }
                return LuaValue.NONE
            }
        })
        t.set("go", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                val p = vpath(arg)
                vfs.checkRead(p)
                hostCall(host, "filet.go") { it.go(p) }
                return LuaValue.NONE
            }
        })
        t.set("share", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                val list = if (arg.istable()) {
                    (1..arg.length()).map { vpath(arg.get(it)) }
                } else {
                    listOf(vpath(arg))
                }
                list.forEach { vfs.checkRead(it) }
                if (list.isNotEmpty()) hostCall(host, "filet.share") { it.share(list) }
                return LuaValue.NONE
            }
        })
        t.set("copy", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                hostCall(host, "filet.copy") { it.copy(arg.tojstring()) }
                return LuaValue.NONE
            }
        })
        t.set("refresh", object : ZeroArgFunction() {
            override fun call(): LuaValue {
                hostCall(host, "filet.refresh") { it.refresh() }
                return LuaValue.NONE
            }
        })
        return t
    }

    /**
     * The `ui` table. Every call waits for a person, so each one stops the clock while it waits -
     * a time limit is for a script that will not finish, not for someone reading a question - and
     * each wait is a child of the run's own coroutine, so Stop still ends it.
     */
    private fun uiLibrary(vfs: GuardedVfs, host: ScriptHost?, clock: RunClock, job: Job?, script: String): LuaTable {
        fun ask(what: String, q: ScriptQuestion): ScriptAnswer = waitFor(host, clock, job, what, q)

        fun picked(what: String, kind: PickKind, title: LuaValue, fallback: String): List<VPath> {
            // Refused before anything is shown: a pick that could grant nothing is not offered.
            if (vfs.permissions.pick == PickGrant.NONE) {
                throw LuaError("$what needs -- @pick read (or write) in the header")
            }
            val a = ask(what, ScriptQuestion.Pick(script, if (title.isnil()) fallback else title.tojstring(), kind))
            val paths = (a as? ScriptAnswer.Paths)?.paths.orEmpty()
            paths.forEach { vfs.grantPicked(it) }
            return paths
        }

        val t = LuaTable()
        t.set("confirm", object : TwoArgFunction() {
            override fun call(text: LuaValue, title: LuaValue): LuaValue {
                val a = ask("ui.confirm", ScriptQuestion.Confirm(script, if (title.isnil()) "" else title.tojstring(), text.tojstring()))
                return LuaValue.valueOf((a as? ScriptAnswer.Yes)?.yes == true)
            }
        })
        t.set("ask", object : TwoArgFunction() {
            override fun call(question: LuaValue, initial: LuaValue): LuaValue {
                val a = ask("ui.ask", ScriptQuestion.Ask(script, question.tojstring(), if (initial.isnil()) "" else initial.tojstring()))
                return (a as? ScriptAnswer.Text)?.let { LuaValue.valueOf(it.text) } ?: LuaValue.NIL
            }
        })
        t.set("choose", object : TwoArgFunction() {
            override fun call(title: LuaValue, options: LuaValue): LuaValue {
                val list = (1..options.checktable().length()).map { options.get(it).tojstring() }
                if (list.isEmpty()) return LuaValue.NIL
                val a = ask("ui.choose", ScriptQuestion.Choose(script, title.tojstring(), list))
                return (a as? ScriptAnswer.Index)?.let { LuaValue.valueOf(it.index + 1) } ?: LuaValue.NIL
            }
        })
        t.set("pickfile", object : OneArgFunction() {
            override fun call(title: LuaValue): LuaValue =
                picked("ui.pickfile", PickKind.FILE, title, "Choose a file").firstOrNull()?.let { LuaValue.valueOf(it.toString()) } ?: LuaValue.NIL
        })
        t.set("pickfiles", object : OneArgFunction() {
            override fun call(title: LuaValue): LuaValue {
                val out = LuaTable()
                picked("ui.pickfiles", PickKind.FILES, title, "Choose files").forEachIndexed { i, p -> out.set(i + 1, LuaValue.valueOf(p.toString())) }
                return out
            }
        })
        t.set("pickfolder", object : OneArgFunction() {
            override fun call(title: LuaValue): LuaValue =
                picked("ui.pickfolder", PickKind.FOLDER, title, "Choose a folder").firstOrNull()?.let { LuaValue.valueOf(it.toString()) } ?: LuaValue.NIL
        })
        return t
    }

    private fun jsonLibrary(): LuaTable {
        val t = LuaTable()
        t.set("encode", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.valueOf(LuaJson.encode(arg))
        })
        t.set("decode", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaJson.decode(arg.checkjstring())
        })
        return t
    }

    /**
     * Waits for a person to answer [q]: the clock stopped while it waits, and the wait a child of
     * the run's own coroutine, so Stop still ends it.
     */
    private fun waitFor(host: ScriptHost?, clock: RunClock, job: Job?, what: String, q: ScriptQuestion): ScriptAnswer {
        val h = host ?: throw LuaError("$what is not available here")
        clock.waiting = true
        val t0 = System.currentTimeMillis()
        try {
            return runBlocking(job ?: EmptyCoroutineContext) { h.ask(q) }
        } catch (c: CancellationException) {
            throw LuaError(STOP_MARKER)
        } finally {
            clock.until += System.currentTimeMillis() - t0
            clock.waiting = false
        }
    }

    private fun vpath(v: LuaValue): VPath {
        val raw = v.tojstring()
        return runCatching { VPath.parse(raw) }.getOrElse {
            throw LuaError("not a Filet path: $raw (expected something like local:///storage/emulated/0/Download)")
        }
    }

    /**
     * Stops a script that will not stop itself.
     *
     * The clock is only read every 1024 instructions: checking on every one would dominate
     * the runtime of an ordinary script for no benefit, and 1024 instructions is far below
     * human-perceptible time.
     */
    private class Deadline(private val clock: RunClock, private val stopped: () -> Boolean) : org.luaj.vm2.lib.DebugLib() {
        private var counter = 0
        override fun onInstruction(pc: Int, v: Varargs, top: Int) {
            super.onInstruction(pc, v, top)
            if ((++counter and 0x3FF) == 0) {
                if (stopped()) throw LuaError(STOP_MARKER)
                if (!clock.waiting && System.currentTimeMillis() > clock.until) throw LuaError(TIMEOUT_MARKER)
            }
        }
    }

    /** The run's deadline, moved on by time spent waiting for a person. */
    private class RunClock(@Volatile var until: Long) {
        @Volatile var waiting = false
    }

    companion object {
        /** The chunk name Lua puts in front of an error's line number: `script:12: ...`. */
        const val CHUNK = "script"
        private const val TIMEOUT_MARKER = "filet:script-timeout"
        private const val STOP_MARKER = "filet:script-stopped"
        const val OUTPUT_CAP = 256 * 1024
        private const val READ_CAP = 8 * 1024 * 1024

        /** The most entries a walk visits, here and in `zip`: a phone's worth, and no runaway. */
        const val WALK_CAP = 50_000

        /** How deep `fs.total` goes: every folder a phone really has, and no cycle forever. */
        private const val TOTAL_DEPTH = 64

        /** The most results `net.search` returns, one page of them. */
        private const val SEARCH_MAX = 30

        /** How much of an unfinished line a prompt card shows. */
        private const val PROMPT_CAP = 200
        private const val WATCH_MS = 50L
        // two seconds to say your goodbyes
        private const val GRACE_MS = 2_000L
        private const val MAX_SLEEP_MS = 300_000L
        private const val SLEEP_SLICE_MS = 50L
        private const val INTERNAL = "/storage/emulated/0"

        /** `paths.*`: name to the folder under internal storage. */
        val WELL_KNOWN: List<Pair<String, String>> = listOf(
            "internal" to "",
            "download" to "Download",
            "documents" to "Documents",
            "pictures" to "Pictures",
            "dcim" to "DCIM",
            "camera" to "DCIM/Camera",
            "screenshots" to "Pictures/Screenshots",
            "music" to "Music",
            "movies" to "Movies",
            "recordings" to "Recordings",
        )
    }
}

/** `*` and `?` over a whole name, case-insensitively. Pure. */
class Glob private constructor(private val re: Regex) {
    fun matches(name: String): Boolean = re.matches(name)

    companion object {
        fun of(pattern: String): Glob {
            val sb = StringBuilder()
            for (c in pattern) {
                when (c) {
                    '*' -> sb.append(".*")
                    '?' -> sb.append('.')
                    else -> sb.append(Regex.escape(c.toString()))
                }
            }
            return Glob(Regex(sb.toString(), RegexOption.IGNORE_CASE))
        }
    }
}

/** Lua values to JSON text and back, for the `json` table. */
object LuaJson {
    fun encode(v: LuaValue): String = when {
        v.isnil() -> "null"
        v.isboolean() -> v.toboolean().toString()
        v.isnumber() -> {
            val d = v.todouble()
            if (d == Math.floor(d) && !d.isInfinite() && kotlin.math.abs(d) < 1e15) d.toLong().toString() else d.toString()
        }
        v.isstring() -> org.json.JSONObject.quote(v.tojstring())
        v.istable() -> {
            val t = v.checktable()
            val n = t.length()
            var keys = 0
            var k = LuaValue.NIL
            while (true) {
                val next = t.next(k)
                k = next.arg1()
                if (k.isnil()) break
                keys++
            }
            if (n > 0 && keys == n) {
                (1..n).joinToString(",", "[", "]") { encode(t.get(it)) }
            } else if (keys == 0) {
                "{}"
            } else {
                val parts = ArrayList<String>()
                var key = LuaValue.NIL
                while (true) {
                    val next = t.next(key)
                    key = next.arg1()
                    if (key.isnil()) break
                    parts += org.json.JSONObject.quote(key.tojstring()) + ":" + encode(next.arg(2))
                }
                parts.sorted().joinToString(",", "{", "}")
            }
        }
        else -> throw LuaError("json.encode: cannot encode a ${v.typename()}")
    }

    fun decode(text: String): LuaValue {
        val value = runCatching { org.json.JSONTokener(text).nextValue() }.getOrElse {
            throw LuaError("json.decode: " + (it.message ?: "not JSON"))
        }
        return toLua(value)
    }

    private fun toLua(v: Any?): LuaValue = when (v) {
        null, org.json.JSONObject.NULL -> LuaValue.NIL
        is Boolean -> LuaValue.valueOf(v)
        is Int -> LuaValue.valueOf(v)
        is Long -> LuaValue.valueOf(v.toDouble())
        is Number -> LuaValue.valueOf(v.toDouble())
        is String -> LuaValue.valueOf(v)
        is org.json.JSONArray -> LuaTable().also { t -> for (i in 0 until v.length()) t.set(i + 1, toLua(v.opt(i))) }
        is org.json.JSONObject -> LuaTable().also { t -> v.keys().forEach { k -> t.set(k, toLua(v.opt(k))) } }
        else -> LuaValue.valueOf(v.toString())
    }
}

/**
 * Stop and the time limit, asked between the pieces of long work. The instruction hook cannot
 * reach a script that is inside one call - extracting an archive, copying a member - so the call
 * asks for itself, here.
 */
internal fun interface Leash {
    /** Throws when the run has been stopped or is out of time. */
    fun check()

    /**
     * [input] into [output], asking between chunks. [already] bytes were counted before this one,
     * and the total may not pass [cap]; [what] names it when it does. Returns the new total.
     */
    fun copy(input: java.io.InputStream, output: java.io.OutputStream, already: Long, cap: Long, what: String): Long {
        val buf = ByteArray(64 * 1024)
        var total = already
        while (true) {
            check()
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > cap) throw LuaError("$what came to more than ${cap / (1024 * 1024 * 1024)} GB")
            output.write(buf, 0, n)
        }
        return total
    }
}
