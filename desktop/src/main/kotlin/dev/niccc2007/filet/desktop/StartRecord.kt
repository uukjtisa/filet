package dev.niccc2007.filet.desktop

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinReg
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * One line per start, kept for the last [KEEP] starts in `starts.txt` beside the config: how long
 * the window took to draw its first frame, the way it draws (Direct3D, OpenGL or the processor),
 * the graphics cards, and whether this is a remote desktop.
 *
 * This exists because a slow window is a fact about one PC that can't be seen from another. A
 * window that is slow everywhere on one machine and smooth on the next is almost always its way
 * of drawing: Compose's Skia refuses Direct3D on some older graphics chips and falls back to
 * OpenGL or to the processor, and over a remote desktop Direct3D runs in software. The line
 * says which, so a fix can be chosen on evidence instead of guessed.
 */
internal object StartRecord {
    const val FILE = "starts.txt"
    const val KEEP = 20

    /** When `main` began, so a line can tell the JVM's own start from the app's. Set first thing in `main`. */
    @Volatile var mainAt: Instant? = null

    /**
     * The line for one start. Pure. [mainMs] is when `main` began (the JVM's start before it), and
     * [archive] whether the class archive was mapped (null: not the installed app, so none).
     */
    fun line(
        at: LocalDateTime, firstFrameMs: Long?, renderer: String, cards: List<String>, remote: Boolean, cpus: Int, maxHeapMb: Long,
        mainMs: Long? = null, archive: Boolean? = null,
    ): String =
        listOfNotNull(
            at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),
            "first frame " + (firstFrameMs?.let { "$it ms" } ?: "unknown"),
            mainMs?.let { "main at $it ms" },
            archive?.let { if (it) "class archive on" else "class archive not made yet" },
            "drawing $renderer",
            "cards " + cards.ifEmpty { listOf("unknown") }.joinToString(" + "),
            if (remote) "remote desktop" else "local",
            "$cpus cpus",
            "heap max $maxHeapMb MB",
        ).joinToString(" | ")

    /** [old] lines with [line] added, at most [KEEP], newest last. Pure. */
    fun appended(old: List<String>, line: String): List<String> = (old.filter { it.isNotBlank() } + line).takeLast(KEEP)

    fun write(renderer: String) {
        runCatching {
            val started = ProcessHandle.current().info().startInstant().orElse(null)
            val ms = started?.let { Duration.between(it, Instant.now()).toMillis() }
            val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")
            val main = started?.let { s -> mainAt?.let { Duration.between(s, it).toMillis() } }
            val l = line(
                LocalDateTime.now(), ms, renderer,
                mainMs = main,
                archive = CdsArchive.target()?.let { CdsArchive.inUse },
                cards = if (windows) cards() else emptyList(),
                remote = windows && runCatching { User32.INSTANCE.GetSystemMetrics(SM_REMOTESESSION) != 0 }.getOrDefault(false),
                cpus = Runtime.getRuntime().availableProcessors(),
                maxHeapMb = Runtime.getRuntime().maxMemory() / (1024 * 1024),
            )
            val f = ConfigStore.defaultFile().resolveSibling(FILE)
            Files.createDirectories(f.parent)
            val old = if (Files.exists(f)) Files.readAllLines(f) else emptyList()
            Files.write(f, appended(old, l))
        }
    }

    /** The display adapters' names, as Device Manager shows them. */
    private fun cards(): List<String> = (0..5).mapNotNull { i ->
        runCatching {
            Advapi32Util.registryGetStringValue(WinReg.HKEY_LOCAL_MACHINE, "$DISPLAY_CLASS\\%04d".format(i), "DriverDesc")
        }.getOrNull()
    }

    // windows registry. abandon hope
    private const val DISPLAY_CLASS = "SYSTEM\\CurrentControlSet\\Control\\Class\\{4d36e968-e325-11ce-bfc1-08002be10318}"
    private const val SM_REMOTESESSION = 0x1000
}
