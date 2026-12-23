package dev.niccc2007.filet.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.LabelFit

/**
 * A short label the app writes (under an icon, in a tile, in a dock cell), fitted to the width it
 * is given: whole at [sp], then smaller down to [floor], then on two lines, never cut with an
 * ellipsis and never broken inside a word (FILET-STANDARD §6, "Labels under icons"; the rule is
 * [LabelFit]).
 *
 * The width is whatever [modifier] leaves it, so a caller sizes the slot and this fills it. A file
 * or folder NAME is not a label: names have their own fade (`FittedName`), because a name can be
 * any length and a label is one of a few the app knows.
 *
 * Bug identified here: a tile's label was drawn with `maxLines = 1` and an ellipsis, and in a
 * tablet's narrower panel "Sideways, other way" read "Sideways, oth…". The standard already said
 * labels are never cut; nothing drew them that way except the dock and the pill.
 */
@Composable
internal fun FitLabel(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    sp: Float = LabelFit.BASE,
    floor: Float = LabelFit.FLOOR,
    weight: androidx.compose.ui.text.font.FontWeight? = null,
) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val room = constraints.maxWidth.toFloat()
        val fit = remember(label, room, sp, floor, weight, measurer) {
            LabelFit.of(label, room, sp, floor) { s, size ->
                measurer.measure(s, TextStyle(fontSize = size.sp, fontWeight = weight), softWrap = false, maxLines = 1).size.width.toFloat()
            }
        }
        Text(
            fit.lines.joinToString("\n"),
            fontSize = fit.sp.sp,
            lineHeight = (fit.sp + 1.5f).sp,
            color = color,
            fontWeight = weight,
            maxLines = fit.lines.size,
            softWrap = false,
            textAlign = TextAlign.Center,
        )
    }
}
