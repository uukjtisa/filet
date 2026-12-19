package dev.niccc2007.filet.elevated

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Whether a dialogue about [paths] wears Elevated access's mark (`Dlg(elevated = …)`): the accent
 * edge and the tag. True only when the thing it offers to do would go through the service, because
 * one of its files is where Filet's own access is refused; Elevated access merely being on marks
 * nothing. [reading] for a dialogue that only looks (Details).
 *
 * Asked of the file system off the main thread, so the mark can come a frame after the dialogue.
 */
@Composable
fun throughElevated(vfs: Vfs, paths: List<VPath>, reading: Boolean = false): Boolean {
    val on by produceState(false, paths, reading) {
        value = withContext(Dispatchers.IO) { paths.any { vfs.throughElevated(it, reading) } }
    }
    return on
}
