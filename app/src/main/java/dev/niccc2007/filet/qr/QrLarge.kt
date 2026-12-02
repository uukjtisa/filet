package dev.niccc2007.filet.qr

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * One code's large view, as the place it came from describes it. Every QR outside the QR maker is
 * a [TappableQr], and a tap shows this: the code at [LARGE], what it opens, and Save image.
 *
 * @param kind what the code is, for the header: "Portal link", "Fast share".
 * @param caption the line under the code: what it opens, for whom, and until when.
 * @param saveName the picture's name before its extension, "<kind> - <what>"; [fileName] makes it
 *   safe to write.
 */
data class QrShown(
    val text: String,
    val icon: ImageVector,
    val title: String,
    val kind: String,
    val caption: String,
    val saveName: String,
) {
    companion object {
        /**
         * Decision: about 280 dp. A camera across a table reads a code this size, and a larger one
         * is white space on a phone held up to another phone. Narrower screens get the width.
         */
        val LARGE = 280.dp

        /**
         * A picture name from a send's or a share's own name, which may hold anything typed: the
         * characters no file system takes become spaces, runs of space close up, and it is held
         * to 80 characters, cut between whole characters. Empty is "QR code".
         */
        fun fileName(raw: String): String {
            val cleaned = raw
                .map { c -> if (c < ' ' || c in "\\/:*?\"<>|") ' ' else c }
                .joinToString("")
                .replace(Regex("\\s+"), " ")
                .trim()
                .trimEnd('.')
            return dev.niccc2007.filet.text.Clusters.take(cleaned, 80).trim().ifEmpty { "QR code" }
        }
    }
}

/**
 * A QR that opens its large view. The grow mark on its corner, outside the modules, says it can be
 * tapped, and never touches what a camera reads. The caller holds whether the large view shows:
 * a dialogue turns into [QrLargeStep], a screen opens [QrLargeDialog].
 */
@Composable
fun TappableQr(text: String, modifier: Modifier, onOpen: () -> Unit) {
    val colors = Filet.colors
    Box(modifier) {
        FiletQr(
            text,
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(QrLook.CORNER.dp))
                .clickable(onClickLabel = "Show the code large", role = Role.Button, onClick = onOpen),
        )
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 6.dp, y = 6.dp)
                .size(22.dp)
                // The ring in the dialogue's own colour parts the mark from the code's white.
                .background(colors.raised, CircleShape)
                .padding(2.dp)
                .clip(CircleShape)
                .background(colors.high)
                .clickable(onClickLabel = "Show the code large", role = Role.Button, onClick = onOpen),
            contentAlignment = Alignment.Center,
        ) {
            Icon(FiletIcons.Expand, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(11.dp))
        }
    }
}

/**
 * The large view, as the step a dialogue turns into when its code is tapped. A dialogue never
 * opens another on top of itself (FILET-STANDARD §2), and here that matters twice: the fast
 * share's own close ends the share, so the large view's way back must be its own; and Back from
 * the large view returns to the dialogue, not out of it. The caller routes Back to [onBack].
 *
 * Save image draws the code exactly as shown, white margin and badge included, so the file scans,
 * and hands it to [onSave] with its name; null hides it (a share drawn over another app has no
 * Filet picker to save through).
 */
@Composable
fun ColumnScope.QrLargeStep(q: QrShown, onBack: () -> Unit, onSave: ((png: ByteArray, name: String) -> Unit)?) {
    val colors = Filet.colors
    val layer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    DlgHeader(q.icon, q.title, sub = q.kind + " · scan with Filet or any camera", onClose = onBack)
    DlgBody {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            FiletQr(
                q.text,
                Modifier
                    .padding(top = 4.dp)
                    .widthIn(max = QrShown.LARGE)
                    .fillMaxWidth()
                    .drawWithContent {
                        layer.record { this@drawWithContent.drawContent() }
                        drawLayer(layer)
                    },
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            q.caption,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = colors.fg3,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    DlgFooter {
        if (onSave != null) {
            DlgBtn("Save image") {
                scope.launch {
                    val png = qrPng(layer)
                    if (png == null) {
                        Toast.makeText(context, "Could not draw the picture.", Toast.LENGTH_SHORT).show()
                    } else {
                        onSave(png, QrShown.fileName(q.saveName))
                        onBack()
                    }
                }
            }
        }
        DlgBtn("Done", BtnKind.PRIMARY, onClick = onBack)
    }
}

/** The large view on its own, for a code on a screen rather than in a dialogue (Nearby's card). */
@Composable
fun QrLargeDialog(q: QrShown, onDismiss: () -> Unit, onSave: ((png: ByteArray, name: String) -> Unit)?) {
    Dlg(onDismiss) { QrLargeStep(q, onDismiss, onSave) }
}

/** What a [GraphicsLayer] holding a drawn code looks like as a PNG: the maker's Save and the large view's. */
internal suspend fun qrPng(layer: GraphicsLayer): ByteArray? = runCatching {
    val shot = layer.toImageBitmap().asAndroidBitmap()
    // A hardware bitmap cannot always be encoded as it is.
    val soft = if (shot.config == Bitmap.Config.HARDWARE) shot.copy(Bitmap.Config.ARGB_8888, false) else shot
    withContext(Dispatchers.IO) {
        ByteArrayOutputStream().also { soft.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}.getOrNull()
