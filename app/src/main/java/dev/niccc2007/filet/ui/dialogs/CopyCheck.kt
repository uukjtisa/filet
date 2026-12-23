package dev.niccc2007.filet.ui.dialogs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.delay

/**
 * A copy that answers where it was tapped: a green check on the edge of the button or box for
 * [SHOWN_MS] after each [fire], beside the toast the copy already gives (FILET-STANDARD §7, "A copy
 * answers with a check"). A toast is at the bottom of the screen and says the same thing for every
 * copy; the check is on the thing tapped, so it says which one worked.
 *
 * A second tap while it shows starts the time again, so a check never vanishes under a finger
 * that just tapped.
 */
@Stable
class CopiedState internal constructor() {
    var shown by mutableStateOf(false)
        private set
    internal var taps by mutableIntStateOf(0)
        private set

    fun fire() {
        taps++
        shown = true
    }

    internal fun clear() {
        shown = false
    }

    companion object {
        // a second and a half of green tick. enough love
        const val SHOWN_MS = 1500L
    }
}

@Composable
fun rememberCopied(): CopiedState {
    val state = remember { CopiedState() }
    LaunchedEffect(state.taps) {
        if (state.taps == 0) return@LaunchedEffect
        delay(CopiedState.SHOWN_MS)
        state.clear()
    }
    return state
}

/**
 * The check itself, on the top-end corner of the box it is drawn in, half outside it. The box must
 * not clip: [DlgBtn] and [dev.niccc2007.filet.ui.tabs.SmallBtn] draw it on an unclipped outer box.
 */
@Composable
fun BoxScope.CopiedCheck(visible: Boolean) {
    val colors = Filet.colors
    AnimatedVisibility(
        visible = visible,
        enter = scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy), initialScale = 0.3f) + fadeIn(tween(dev.niccc2007.filet.ui.Motion.FAST)),
        exit = fadeOut(tween(dev.niccc2007.filet.ui.Motion.MID)),
        modifier = Modifier.align(Alignment.TopEnd).offset(x = 7.dp, y = (-7).dp),
    ) {
        Box(
            Modifier
                .size(18.dp)
                // The ring in the dialogue's own colour parts the check from the button under it.
                .background(colors.raised, CircleShape)
                .padding(2.dp)
                .background(colors.good, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            // Raised reads on good in every palette: dark on the dark themes' light green, light on
            // the light themes' deep one.
            Icon(FiletIcons.Check, "Copied", tint = colors.raised, modifier = Modifier.size(11.dp))
        }
    }
}

/** A footer button that copies, with its own check: Copy link, Copy. */
@Composable
fun RowScope.DlgCopyBtn(
    label: String,
    kind: BtnKind = BtnKind.PLAIN,
    enabled: Boolean = true,
    fill: Boolean = true,
    onCopy: () -> Unit,
) {
    val copied = rememberCopied()
    DlgBtn(label, kind, enabled, fill, copied = copied.shown) {
        copied.fire()
        onCopy()
    }
}

/**
 * A link, or any one string worth copying, in a sunken box that copies it on a tap: the text in
 * mono, the copy glyph after it, and the check on the box's corner. Portal's ready sheet and
 * Remotes' Show QR are drawn with it.
 */
@Composable
fun DlgCopyBox(text: String, maxLines: Int = 3, onCopy: () -> Unit) {
    val colors = Filet.colors
    val copied = rememberCopied()
    val shape = RoundedCornerShape(11.dp)
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.sunken)
                .border(1.dp, MaterialTheme.colorScheme.outline, shape)
                .clickable(onClickLabel = "Copy") {
                    copied.fire()
                    onCopy()
                }
                .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = colors.fg2,
                lineHeight = 14.sp, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Icon(FiletIcons.Copy, "Copy", tint = colors.fg3, modifier = Modifier.size(15.dp))
        }
        CopiedCheck(copied.shown)
    }
}

/** A row that copies, wearing its check on the copy glyph's tile: the QR scanner's Copy number, Copy text. */
@Composable
fun DlgCopyPick(label: String, detail: String? = null, onCopy: () -> Unit) {
    val copied = rememberCopied()
    DlgPick(FiletIcons.Copy, label, detail = detail, copied = copied.shown) {
        copied.fire()
        onCopy()
    }
}
