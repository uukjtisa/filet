package dev.niccc2007.filet.desktop.core

import java.io.File

/**
 * When the window's process starts, waits and ends. Pure: [WindowHost] does what it says.
 *
 * The window costs most of the tool's memory, and a process is the only thing that gives it all
 * back. But starting one takes about a second, more on an old laptop. So a closed window is kept
 * ready for [WARM_MS], where opening it again is only showing it, and ended after that.
 */
internal object WindowLife {
    /** Long enough for "close it, copy something, look again"; short enough that a day in the tray is a day without it. */
    const val WARM_MS = 5 * 60_000L

    enum class State { NONE, STARTING, SHOWN, WARM }

    sealed interface Do {
        data object Start : Do
        data object Show : Do
        data object End : Do
        data object Nothing : Do
    }

    /** Open was pressed: in the tray, by a second start, or by a link in the menu. */
    fun open(state: State): Do = when (state) {
        State.NONE -> Do.Start
        State.WARM, State.SHOWN -> Do.Show
        State.STARTING -> Do.Nothing
    }

    /** Looked at while [state], with [closedFor] since it was closed. [ready] keeps it for good (a fast PC that wants it). */
    fun rest(state: State, closedFor: Long, warmMs: Long = WARM_MS): Do =
        if (state == State.WARM && closedFor >= warmMs) Do.End else Do.Nothing

    /**
     * How the window is started: [exe] beside the launcher, or this run's own Java from a build. The
     * port and the token go in its environment ([PORT], [TOKEN]), never here, where every program on
     * the PC can read them.
     */
    fun command(launcher: String?, java: String, classPath: String, exists: (String) -> Boolean, page: String?): List<String> {
        val exe = launcher?.let { File(it).resolveSibling(EXE).path }?.takeIf(exists)
        val start = if (exe != null) listOf(exe) else listOf(java) + WINDOW_FLAGS + listOf("-cp", classPath, MAIN)
        return start + WINDOW + listOfNotNull(page?.let { "$PAGE$it" })
    }

    const val EXE = "Filet Desktop.exe"
    const val MAIN = "dev.niccc2007.filet.desktop.MainKt"
    const val WINDOW = "--window"
    const val PAGE = "--page="
    const val PORT = "FDNT_LINK_PORT"
    const val TOKEN = "FDNT_LINK_TOKEN"

    /** The window's heap: small, given back quickly, and one collector thread rather than one a core. */
    val WINDOW_FLAGS = listOf("-XX:+UseSerialGC", "-Xms24m", "-Xmx256m", "-XX:MinHeapFreeRatio=15", "-XX:MaxHeapFreeRatio=30", "-Xss512k")
}
