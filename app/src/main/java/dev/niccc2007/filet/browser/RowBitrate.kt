package dev.niccc2007.filet.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.media.AudioFacts
import dev.niccc2007.filet.vfs.VNode
import kotlinx.coroutines.delay

/**
 * A bitrate for the settings preview's sample song, whose path is on no drive. Null everywhere
 * else, where the file itself is read. The same arrangement as [LocalSampleInside].
 */
val LocalSampleBitrate = staticCompositionLocalOf<((VNode) -> Int?)?> { null }

/** How long a row has to stay on screen before its file is read: the thumbnail's settle. */
private const val SETTLE_MS = 250L

/**
 * An audio row's bitrate in bits a second, once known, when the row shows one ([wanted]).
 *
 * Decision: read after the row has settled, never as part of the listing. Every other part of the
 * line under a name is something the row is already holding; a bitrate is in the file, and
 * opening four hundred files to draw a folder would stall the list it is drawn in. So the row
 * draws without it and the figure joins the line a moment later, as a thumbnail does, and a row
 * flung past is never read at all.
 */
@Composable
internal fun rememberBitrate(node: VNode, wanted: Boolean): Int? {
    // not a song. go away
    if (!wanted || !AudioFacts.isAudio(node)) return null
    LocalSampleBitrate.current?.let { return it(node) }
    val context = LocalContext.current
    var facts by remember(node.path, node.size, node.mtime) { mutableStateOf(AudioFacts.known(node)) }
    LaunchedEffect(node.path, node.size, node.mtime) {
        if (facts != null) return@LaunchedEffect
        delay(SETTLE_MS)
        val graph = runCatching { FiletApp.graphOf(context) }.getOrNull() ?: return@LaunchedEffect
        facts = runCatching { AudioFacts.read(context, graph.vfs, node, anyDrive = false) }.getOrNull()
    }
    return facts?.bitrate
}
