package dev.niccc2007.filet.portal

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.nearby.ShareIntake
import dev.niccc2007.filet.pick.FiletPick
import dev.niccc2007.filet.ui.theme.FiletTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Filet Portal, in another app's share sheet: the send starts at once and its sheet is drawn over
 * that app, as Fast share's dialogue is, and nothing else of Filet opens.
 *
 * The sheet is the one the Portal page opens for a send ([PortalSendSheet]): its progress while
 * it runs, then its QR and link. Minimize closes it and the send carries on in Filet's Activity;
 * the send's QR is on the Portal page afterwards. A file that arrives only as content is copied
 * into Filet's own store first by [ShareIntake], because the permission to read it ends when this
 * closes and the upload outlives that.
 */
class PortalShareTarget : ComponentActivity() {

    private companion object {
        /** A send's picture, GIF or video, in Filet's own picker. */
        val PICTURE = FiletPick(PortalAttach.TYPES, multiple = false, verb = "attach", subject = "to the Portal send")
    }

    private var sendId by mutableStateOf<Long?>(null)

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
                sendId = graph.portal.send(found)
            }
        }
        setContent {
            FiletTheme(theme = graph.prefs.theme.value, accent = graph.prefs.accent.value) {
                val id = sendId
                // Filet's own picker, through the door other apps use: there is no file list here.
                val picker = rememberLauncherForActivityResult(PICTURE) { picked ->
                    val uri = picked.firstOrNull() ?: return@rememberLauncherForActivityResult
                    val send = sendId ?: return@rememberLauncherForActivityResult
                    lifecycleScope.launch {
                        graph.portal.attach(send, uri)?.let { Toast.makeText(app, it, Toast.LENGTH_SHORT).show() }
                    }
                }
                if (id != null) {
                    PortalSendSheet(
                        graph.portal,
                        copyText = { text, message ->
                            getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("filet", text))
                            Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
                        },
                        id = id,
                        onClose = { finish() },
                        pickPicture = { picker.launch(Unit) },
                    )
                }
            }
        }
    }
}
