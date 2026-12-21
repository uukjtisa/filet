package dev.niccc2007.filet.ui

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * The size of what is pinned at a container's foot, set by the pinned thing as it measures, so the
 * frost under it ([frostedFoot]) and the room a list leaves for it follow its real size.
 */
@Stable
class FrostFoot {
    /** The pinned thing's height with its margins, in px; 0 until it has measured. */
    var height by mutableIntStateOf(0)

    /** Its width in px, from the container's right edge; 0 for the whole width. */
    var width by mutableIntStateOf(0)
}

/**
 * Frost at this container's foot, under whatever is pinned there ([foot]): the content scrolling
 * under it drawn blurred, washed in [tint], fading out over [fade] above the pinned thing.
 *
 * Without it a floating card had the rows passing in the gaps beside and under it, sharp, which
 * read as a glitch. The content is recorded once and drawn twice, as itself and through the blur,
 * so the frost follows a scroll without drawing the list again.
 *
 * Android blurs only from 12 (RenderEffect). Before that the wash is near opaque instead, so the
 * rows under it still don't read through.
 */
@Composable
fun Modifier.frostedFoot(foot: FrostFoot, tint: Color, fade: Dp = 22.dp, radius: Dp = 16.dp): Modifier {
    val content = rememberGraphicsLayer()
    val frost = rememberGraphicsLayer()
    val blurs = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    return drawWithContent {
        val pinned = foot.height
        if (pinned <= 0 || size.width <= 0f || size.height <= 0f) {
            drawContent()
            return@drawWithContent
        }
        content.record { this@drawWithContent.drawContent() }
        drawLayer(content)
        val fadePx = fade.toPx()
        val w = if (foot.width > 0) foot.width.coerceAtMost(size.width.toInt()) else size.width.toInt()
        val h = (pinned + fadePx).toInt().coerceAtMost(size.height.toInt())
        val left = size.width.toInt() - w
        val top = size.height.toInt() - h
        frost.renderEffect = if (blurs) BlurEffect(radius.toPx(), radius.toPx(), TileMode.Clamp) else null
        frost.compositingStrategy = CompositingStrategy.Offscreen
        frost.topLeft = IntOffset(left, top)
        frost.record(IntSize(w, h)) {
            // The ground first: the sharp content is drawn under the frost, and must not show through.
            drawRect(tint.copy(alpha = 1f))
            translate(-left.toFloat(), -top.toFloat()) { drawLayer(content) }
            drawRect(tint.copy(alpha = if (blurs) WASH else WASH_FLAT))
            drawRect(
                Brush.verticalGradient(0f to Color.Transparent, (fadePx / h).coerceIn(0f, 1f) to Color.Black),
                blendMode = BlendMode.DstIn,
            )
        }
        drawLayer(frost)
    }
}

/** How much of the ground washes over the blur, and over the plain content where nothing blurs. */
private const val WASH = 0.55f
private const val WASH_FLAT = 0.9f
