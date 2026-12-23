package dev.niccc2007.filet.desktop

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The installed app's class archive (AppCDS): the classes a start loads, mapped in one go instead of
 * read from ~50 jars and checked one by one. Measured 2.2 s -> 1.3 s to the first frame.
 *
 * The launcher maps `$APPDIR/fdnt-<version>-<commit>.jsa` (build.gradle.kts, `-Dfdnt.cds` names the
 * same file). It is made here, on the PC that maps it, because the archive records the jars' paths and
 * an install's paths are only known once installed. Once per build: after the window is up, the
 * runtime's own `java -Xshare:dump` writes it from the class list in the app's resources, at idle
 * priority, to a `.tmp` that is renamed when whole. The next start maps it.
 *
 * A build's name is its own, so an archive is never rewritten while a JVM has it mapped, and an
 * update never maps the last build's. The old ones are deleted here.
 */
object CdsArchive {
    /** The archive this build maps; null outside the installed app. */
    fun target(): File? = System.getProperty("fdnt.cds")?.let(::File)

    /** Whether this start mapped an archive of its own build (made by an earlier start). */
    val inUse: Boolean = target()?.isFile == true

    /** Archives, and half-made ones, of other builds among [names]: every `fdnt*.jsa` and `fdnt*.jsa.tmp` but [keep]. */
    fun leftovers(names: List<String>, keep: String): List<String> =
        names.filter { it.startsWith("fdnt") && (it.endsWith(".jsa") || it.endsWith(".jsa.tmp")) && it != keep }

    /** The command that makes the archive [out] from the class [list] for [classPath], with [java]. */
    fun dumpCommand(java: String, list: String, out: String, classPath: String): List<String> =
        listOf(java, "-Xshare:dump", "-XX:SharedClassListFile=$list", "-XX:SharedArchiveFile=$out", "-cp", classPath)

    /**
     * Make this build's archive when it isn't there, and delete the others. Blocks for as long as the
     * dump takes (seconds to a minute at idle priority): call it off the window's thread. Null when the
     * archive is there or was made, else why not.
     */
    fun ensure(): String? {
        val target = target() ?: return null
        val dir = target.parentFile ?: return null
        // old archives lying around. sweep them
        leftovers(dir.list()?.toList().orEmpty(), target.name).forEach { remove(File(dir, it)) }
        if (target.isFile) return null
        val java = File(System.getProperty("java.home"), "bin/java.exe").takeIf { it.isFile } ?: return "no java.exe in the runtime"
        val list = System.getProperty("compose.application.resources.dir")?.let { File(it, "cds/fdnt.classlist") }
            ?.takeIf { it.isFile } ?: return "no class list"
        val classPath = System.getProperty("java.class.path").orEmpty().ifEmpty { return "no class path" }
        val tmp = File(dir, target.name + ".tmp")
        val log = File(System.getProperty("java.io.tmpdir"), "fdnt-cds.log")
        val p = runCatching {
            ProcessBuilder(dumpCommand(java.path, list.path, tmp.path, classPath))
                .redirectErrorStream(true).redirectOutput(log).start()
        }.getOrElse { return it.message ?: "could not start" }
        idle(p.pid())
        if (!p.waitFor(10, TimeUnit.MINUTES)) {
            p.destroyForcibly()
            remove(tmp)
            return "took over 10 minutes"
        }
        if (p.exitValue() != 0 || !tmp.isFile) {
            remove(tmp)
            return "dump ended with ${p.exitValue()} (see ${log.path})"
        }
        return if (tmp.renameTo(target)) null else { remove(tmp); "could not rename ${tmp.name}" }
    }

    /** The JVM writes an archive read-only, and Windows refuses to delete a read-only file. */
    internal fun remove(f: File): Boolean = runCatching { f.setWritable(true); f.delete() }.getOrDefault(false)

    /** The dump at idle priority, so it never slows what is being done on the PC meanwhile. */
    private fun idle(pid: Long) {
        runCatching {
            val k = Kernel32.INSTANCE
            val h = k.OpenProcess(WinNT.PROCESS_SET_INFORMATION, false, pid.toInt()) ?: return
            try { k.SetPriorityClass(h, Kernel32.IDLE_PRIORITY_CLASS) } finally { k.CloseHandle(h) }
        }
    }
}
