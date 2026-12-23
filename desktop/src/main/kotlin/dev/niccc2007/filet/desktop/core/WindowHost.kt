package dev.niccc2007.filet.desktop.core

import dev.niccc2007.filet.desktop.link.CoreLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the window is asked to show: [n] counts, so asking for the same page twice is still a change. [small]: on the taskbar only. */
data class Shown(val n: Int, val up: Boolean, val page: String? = null, val small: Boolean = false) : java.io.Serializable

/** The window's process, by [WindowLife]'s rules. Every call is on [scope]'s one thread. */
internal class WindowHost(
    private val scope: CoroutineScope,
    private val start: (page: String?) -> Process,
    private val warmMs: Long = WindowLife.WARM_MS,
) {
    private var state = WindowLife.State.NONE
    private var process: Process? = null
    private var resting: Job? = null
    private val _shown = MutableStateFlow(Shown(0, up = false))

    /** Sent to the window, which shows or hides itself by it. */
    val shown: StateFlow<Shown> = _shown.asStateFlow()

    val isUp: Boolean get() = state == WindowLife.State.SHOWN || state == WindowLife.State.STARTING

    fun open(page: String? = null, small: Boolean = false) {
        resting?.cancel()
        _shown.value = Shown(_shown.value.n + 1, up = true, page = page, small = small)
        when (WindowLife.open(state)) {
            WindowLife.Do.Start -> {
                state = WindowLife.State.STARTING
                val p = runCatching { start(page) }.getOrElse { state = WindowLife.State.NONE; throw it }
                process = p
                // Ended by itself, or by Windows: the next Open starts a new one.
                p.onExit().thenRun { scope.launch { if (process === p) gone() } }
            }
            WindowLife.Do.Show -> state = WindowLife.State.SHOWN
            else -> Unit
        }
    }

    /** Told by the link: the window has connected, or its connection has ended. */
    fun connected(yes: Boolean) {
        if (yes && state == WindowLife.State.STARTING) state = WindowLife.State.SHOWN
    }

    /** The window was closed to the tray: hidden now, ended after its rest. */
    fun closed() {
        if (process == null) return
        state = WindowLife.State.WARM
        _shown.value = Shown(_shown.value.n + 1, up = false)
        resting?.cancel()
        resting = scope.launch {
            // keep it warm in case they come right back
            delay(warmMs)
            if (WindowLife.rest(state, warmMs, warmMs) == WindowLife.Do.End) end()
        }
    }

    fun end() {
        resting?.cancel()
        // The installed launcher runs the window as a child of its own, which its end alone leaves behind.
        process?.let { p -> p.descendants().forEach { it.destroy() }; p.destroy() }
        gone()
    }

    private fun gone() {
        process = null
        state = WindowLife.State.NONE
        if (_shown.value.up) _shown.value = Shown(_shown.value.n + 1, up = false)
    }
}

/** Starts the window from the same install, with the link's port and key in its environment. */
internal fun startWindow(link: CoreLink, page: String?): Process {
    val command = WindowLife.command(
        launcher = System.getProperty("jpackage.app-path"),
        java = ProcessHandle.current().info().command().orElse("java"),
        classPath = System.getProperty("java.class.path").orEmpty(),
        exists = { java.io.File(it).isFile },
        page = page,
    )
    return ProcessBuilder(command).apply {
        environment()[WindowLife.PORT] = link.port.toString()
        environment()[WindowLife.TOKEN] = link.token
        redirectOutput(ProcessBuilder.Redirect.DISCARD)
        redirectError(ProcessBuilder.Redirect.DISCARD)
    }.start()
}
