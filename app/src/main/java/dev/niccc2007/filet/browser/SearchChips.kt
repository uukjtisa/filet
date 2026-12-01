package dev.niccc2007.filet.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.ui.theme.Filet

/**
 * The search bar's pill: a reach under the bar ("This folder", "Hidden folders") and a filter
 * at the start of the field ("ext: pdf ×"). FILET-STANDARD §7, "Search pill". One look, so a
 * filter in the field reads as the same kind of thing as the choices under it, and lit the
 * same way: `sel` fill and an `accent` edge when it is in force.
 *
 * [onRemove] adds the × of a filter; its own tap target, so a tap on the label can edit the
 * filter instead of losing it.
 */
@Composable
fun SearchPill(
    text: String,
    on: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onRemove: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(20.dp)
    val lit = on && enabled
    Row(
        modifier
            .clip(shape)
            .background(if (lit) colors.sel else Color.Transparent)
            .border(1.dp, if (lit) colors.accent else colors.lineSoft, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(start = 9.dp, end = if (onRemove != null) 2.dp else 9.dp, top = if (onRemove != null) 2.dp else 3.dp, bottom = if (onRemove != null) 2.dp else 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            color = when {
                !enabled -> colors.fg3
                lit -> colors.accent
                else -> colors.fg2
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (onRemove != null) {
            Spacer(Modifier.width(2.dp))
            Icon(
                FiletIcons.Close, "Remove $text", tint = colors.fg2,
                modifier = Modifier.size(16.dp).clip(CircleShape)
                    .clickable(onClick = onRemove).padding(2.5.dp),
            )
        }
    }
}
