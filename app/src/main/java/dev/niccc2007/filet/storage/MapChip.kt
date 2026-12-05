package dev.niccc2007.filet.storage

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.ui.theme.Filet

/** What a [MapChip] says by its colour: nothing, "look here" (the hints), or "what changed". */
enum class MapChipTone { PLAIN, WARN, GOOD }

/**
 * The map chip (FILET-STANDARD §7, Disk map): the strip's chip line (Filter or one chip per
 * applied part, the hints, Duplicates, Changes) and Duplicates' kinds of match. One chip for both,
 * so the map's two chip lines can't drift apart.
 *
 * 11 dp corners, a 1 dp `outline` edge, 10.5 sp `fg2`. Lit, `fg` on `accentDim`; [MapChipTone.WARN]
 * draws in `warn` (the hints), [MapChipTone.GOOD] in `good` (Changes, lit at 14% `good`).
 *
 * @param onRemove draws a trailing × that drops what the chip stands for. Only ever a filter part:
 *   going back is a worded button, never a × (§7).
 */
@Composable
fun MapChip(
    label: String,
    lit: Boolean = false,
    tone: MapChipTone = MapChipTone.PLAIN,
    onRemove: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(11.dp)
    val ink = when (tone) {
        MapChipTone.PLAIN -> if (lit) scheme.onSurface else colors.fg2
        MapChipTone.WARN -> colors.warn
        MapChipTone.GOOD -> colors.good
    }
    val fill = when {
        !lit -> Color.Transparent
        tone == MapChipTone.GOOD -> colors.good.copy(alpha = 0.14f)
        tone == MapChipTone.WARN -> colors.warn.copy(alpha = 0.14f)
        else -> scheme.primaryContainer
    }
    val edge = when {
        tone == MapChipTone.PLAIN -> if (lit) scheme.primaryContainer else scheme.outline
        lit -> ink
        // The tone's own colour, quietened: the mock's #4a3f2c and #33452f on the dark ground.
        else -> ink.copy(alpha = 0.35f)
    }
    Row(
        Modifier
            .clip(shape)
            .background(fill)
            .border(1.dp, edge, shape)
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = if (onRemove != null) 2.dp else 8.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 10.5.sp, color = ink, maxLines = 1, softWrap = false)
        if (onRemove != null) {
            Text(
                "×",
                fontSize = 10.5.sp,
                color = ink,
                maxLines = 1,
                modifier = Modifier
                    .padding(start = 1.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onRemove)
                    .semantics { contentDescription = "Drop $label" }
                    .padding(horizontal = 5.dp),
            )
        }
    }
}
