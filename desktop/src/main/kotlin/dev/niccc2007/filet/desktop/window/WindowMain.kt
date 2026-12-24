package dev.niccc2007.filet.desktop.window

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.niccc2007.filet.desktop.CdsArchive
import dev.niccc2007.filet.desktop.CloseTo
import dev.niccc2007.filet.desktop.StartRecord
import dev.niccc2007.filet.desktop.core.WindowLife
import dev.niccc2007.filet.desktop.link.WindowLink
import dev.niccc2007.filet.desktop.ui.Ink
import dev.niccc2007.filet.desktop.ui.ResizeFrame
import dev.niccc2007.filet.desktop.ui.TitleBar
import dev.niccc2007.filet.desktop.update.Version
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** The window's process: started by the other one, ended by it or with it. */
internal object WindowMain {

    /** Exit status: 2 without a tool to show, which only happens when it is started by hand. */
    fun run(): Int {
        val port = System.getenv(WindowLife.PORT)?.toIntOrNull() ?: return 2
        val token = System.getenv(WindowLife.TOKEN) ?: return 2
        val link = runCatching { WindowLink(port, token, Version.current) }.getOrElse { return 2 }
        application(exitProcessOnExit = false) {
            val scope = rememberCoroutineScope()
            val tool = remember { Tool(link, scope) }
            val shown by tool.shown.collectAsState()
            val facts by tool.facts.collectAsState()
            // The tool has gone, or has ended this window after its rest.
            LaunchedEffect(Unit) { tool.up.first { !it }; exitApplication() }
            // The class archive, once per build, when the start is long over.
            LaunchedEffect(Unit) {
                // every 30 seconds. still there boss?
                delay(30_000)
                withContext(Dispatchers.IO) { CdsArchive.ensure()?.let { System.err.println("class archive: $it") } }
            }
            val state = rememberWindowState(size = fitted(DpSize(1100.dp, 900.dp)), position = WindowPosition(Alignment.Center))
            var asking by remember { mutableStateOf(false) }
            val close = {
                when {
                    !facts.tray || facts.closeTo == CloseTo.OFF -> tool.quit()
                    facts.closeTo == CloseTo.ASK -> asking = true
                    else -> tool.closed()
                }
            }
            Window(
                onCloseRequest = close,
                visible = shown.up,
                title = TITLE,
                // Its own dark header bar in place of the system's white one.
                undecorated = true,
                icon = painterResource("filet.png"),
                state = state,
            ) {
                LaunchedEffect(Unit) { window.minimumSize = java.awt.Dimension(640, 480) }
                // After the first frame: how long that took and how this PC draws.
                LaunchedEffect(Unit) {
                    withFrameNanos { }
                    val api = window.renderApi.name
                    withContext(Dispatchers.IO) { StartRecord.write(api) }
                }
                // Asked for again: in front, not behind whatever was opened meanwhile.
                LaunchedEffect(shown.n) {
                    if (shown.up) {
                        state.isMinimized = shown.small
                        if (!shown.small) { window.toFront(); window.requestFocus() }
                    }
                }
                Box(Modifier.fillMaxSize().background(Ink.bg)) {
                    Column(Modifier.fillMaxSize()) {
                        TitleBar(state, TITLE, onClose = close, onOff = { asking = true })
                        Home(tool, shown)
                    }
                    if (asking) ShutDownQuestion(onAnswer = { yes -> asking = false; if (yes) tool.quit() })
                    ResizeFrame(state)
                }
            }
        }
        link.close()
        return 0
    }

    private const val TITLE = "Filet Desktop Network Tool"

    /** [want], shrunk to the screen's usable area less a margin, so the window never opens with its bottom under the taskbar. */
    private fun fitted(want: DpSize): DpSize {
        val area = runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull() ?: return want
        return DpSize(minOf(want.width, (area.width - 40).dp), minOf(want.height, (area.height - 40).dp))
    }
}
