package dev.niccc2007.filet.nearby

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.ui.theme.FiletTheme
import dev.niccc2007.filet.vfs.VNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Fast share, in another app's share sheet: the fast share dialogue drawn over that app, and
 * nothing else of Filet.
 *
 * Bug identified here: the target was an alias of Filet's main screen, so choosing it opened
 * Filet - its tabs, its last folder - with the dialogue on top, and closing the dialogue left
 * Filet in front instead of the app the share came from. A see-through activity of its own shows
 * the same dialogue ([FastShareSheet]) and ends with it, so the app underneath is where it was.
 */
class FastShareTarget : ComponentActivity() {

    private var nodes by mutableStateOf<List<VNode>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = ShareIntake.urisOf(intent)
        if (uris.isEmpty()) { finish(); return }
        val graph = FiletApp.graphOf(this)
        val app = applicationContext
        lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) { uris.mapNotNull { ShareIntake.node(app, it) } }
            if (found.isEmpty()) {
                Toast.makeText(app, "Nothing usable was shared.", Toast.LENGTH_SHORT).show()
                finish()
            } else {
                nodes = found
            }
        }
        setContent {
            FiletTheme(theme = graph.prefs.theme.value, accent = graph.prefs.accent.value) {
                val shown = nodes
                if (shown != null) {
                    FastShareSheet(
                        graph.nearby,
                        copyText = { text, message ->
                            getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("filet", text))
                            Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
                        },
                        nodes = shown,
                        onClose = { finish() },
                        closeOnLeave = true,
                    )
                }
            }
        }
    }
}
