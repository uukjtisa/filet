package dev.niccc2007.filet.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The window's line icons, on a 24-unit square. Each is parsed the first time it is drawn. */
enum class Glyph(private val d: String) {
    // a triangle. my masterpiece
    PLAY("M8 5l11 7-11 7z"),
    FOLDER("M3 6h6l2 2h10v11H3z"),
    DRIVE("M3 13h18v6H3zM5 13l2-8h10l2 8M17 16h.01"),
    PHONE("M7 3h10v18H7zM11 18h2"),
    GEAR(
        "M10.16 5.35L10.41 2.74L13.59 2.74L13.84 5.35A6.9 6.9 0 0 1 15.40 6.00L17.43 4.32L19.68 6.57L18.00 8.60A6.9 6.9 0 0 1 18.65 10.16" +
            "L21.26 10.41L21.26 13.59L18.65 13.84A6.9 6.9 0 0 1 18.00 15.40L19.68 17.43L17.43 19.68L15.40 18.00A6.9 6.9 0 0 1 13.84 18.65" +
            "L13.59 21.26L10.41 21.26L10.16 18.65A6.9 6.9 0 0 1 8.60 18.00L6.57 19.68L4.32 17.43L6.00 15.40A6.9 6.9 0 0 1 5.35 13.84" +
            "L2.74 13.59L2.74 10.41L5.35 10.16A6.9 6.9 0 0 1 6.00 8.60L4.32 6.57L6.57 4.32L8.60 6.00A6.9 6.9 0 0 1 10.16 5.35Z" +
            "M12 9.1a2.9 2.9 0 1 0 0 5.8a2.9 2.9 0 1 0 0-5.8Z",
    ),
    INFO("M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 11v5M12 8h.01"),
    POWER("M12 4v8M7 7a7 7 0 1 0 10 0"),
    LINK("M9 15l6-6M10 6l2-2a4 4 0 0 1 6 6l-2 2M14 18l-2 2a4 4 0 0 1-6-6l2-2"),
    COPY("M8 8h12v12H8zM4 16V4h12"),
    DONE("M5 13l4 4L19 7"),
    QR("M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h2v2h-2zM18 18h2v2h-2zM18 14h2M14 18v2"),
    SHARE("M12 4v11M7 9l5-5 5 5M5 15v4h14v-4"),
    PULSE("M3 12h4l3-8 4 16 3-8h4"),
    REFRESH("M20 11a8 8 0 1 0-2.3 6.3M20 5v6h-6"),
    CHIP("M7 7h10v10H7zM10 7V3M14 7V3M10 21v-4M14 21v-4M7 10H3M7 14H3M21 10h-4M21 14h-4"),
    FIND("M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM16 16l5 5"),
    CLOSE("M6 6l12 12M18 6L6 18"),
    PLUS("M12 5v14M5 12h14"),
    USB("M12 3v11M8 7l4-4 4 4M9 21h6v-5a3 3 0 0 0-6 0z"),
    ;

    val path: Path by lazy { PathParser().parsePathString(d).toPath() }
}

private val LINE = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)

@Composable
fun GlyphIcon(glyph: Glyph, color: Color, size: Dp = 15.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        scale(this.size.width / 24f, pivot = Offset.Zero) { drawPath(glyph.path, color, style = LINE) }
    }
}

/** A small icon that is a button, with its name under the pointer. */
@Composable
fun GlyphButton(glyph: Glyph, name: String, on: Boolean = false, ink: Color = Ink.dim, hotFill: Color = Ink.tile, size: Dp = 15.dp, onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hot by hover.collectIsHoveredAsState()
    Tip(name) {
        Box(
            Modifier.size(28.dp, 26.dp).background(if (hot || on) hotFill else Color.Transparent, RoundedCornerShape(7.dp))
                .hoverable(hover).clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { GlyphIcon(glyph, if ((hot || on) && ink == Ink.dim) Color.White else ink, size) }
    }
}
