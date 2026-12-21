package dev.niccc2007.filet.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.ui.theme.Filet

/**
 * One of two or three answers to a question that each need a sentence: a round mark, the answer,
 * and what it leads to under it. The whole row is the target, as [DlgTick]'s is, and it is
 * drawn the same way: `sunken` with an `outline` edge, lit `accent` at 9% with an `accent` edge
 * when chosen. FILET-STANDARD §2.
 *
 * A choice of short words is a segmented control instead; this is for answers whose
 * consequences have to be read before choosing ("Merge into one archive, then change it" or
 * "Rebuild the 4 parts").
 *
 * @param badge a word after the answer, "Recommended", drawn as the kit's tag.
 * @param content what this answer needs settled with it (where a build is saved), drawn inside its
 *   card under [sub] while it is chosen, so the choice and its consequence read as one.
 */
@Composable
fun DlgOption(
    on: Boolean,
    label: String,
    sub: String? = null,
    badge: String? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(11.dp)
    val line = MaterialTheme.colorScheme.outline
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(shape)
            .background(if (on) colors.accent.copy(alpha = 0.09f) else colors.sunken)
            .border(1.dp, if (on) colors.accent else line, shape)
            .selectable(selected = on, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 1.dp)
                .size(18.dp)
                .clip(CircleShape)
                .border(1.5.dp, if (on) colors.accent else line, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (on) Box(Modifier.size(9.dp).clip(CircleShape).background(colors.accent))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f, fill = false))
                if (badge != null) {
                    Spacer(Modifier.width(6.dp))
                    dev.niccc2007.filet.ui.tabs.FiletTag(badge, dev.niccc2007.filet.ui.tabs.TagTone.ACCENT, filled = true)
                }
            }
            if (sub != null) Text(sub, fontSize = 11.sp, lineHeight = 15.sp, color = colors.fg3)
            if (on && content != null) {
                Spacer(Modifier.height(6.dp))
                content()
            }
        }
    }
}

/**
 * What a [DlgStatus] line reports, which decides its dot. ACCENT is a live count that is neither
 * good nor bad news, as Filter's "N files match".
 */
enum class StatusTone { GOOD, WARN, BAD, QUIET, ACCENT }

/**
 * One finding of a check, as a line: a dot in the finding's colour and what was found
 * (archive tools mock §7, `.rep`). `sunken`, 11 dp corners, the dot 8 dp. A report is a few of
 * these, one per kind of finding, so the colour carries the verdict and the words the detail.
 *
 * @param bar a share from 0 to 1, drawn as a 4 dp bar under the words: the live answer at the top
 *   of a form, Disk map's Filter "N files match · X of the Y here". Null draws none.
 * @param busy with no [bar]: the same bar, moving, for work whose length isn't known (an app being
 *   set up by Android in the app work dialogue).
 */
@Composable
fun DlgStatus(tone: StatusTone, text: String, bar: Float? = null, busy: Boolean = false) {
    val colors = Filet.colors
    val dot = when (tone) {
        StatusTone.GOOD -> colors.good
        StatusTone.WARN -> colors.warn
        StatusTone.BAD -> colors.bad
        StatusTone.QUIET -> colors.fg3
        StatusTone.ACCENT -> colors.accent
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(colors.sunken)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = if (bar == null && !busy) Alignment.CenterVertically else Alignment.Top,
    ) {
        Box(Modifier.padding(top = if (bar == null && !busy) 0.dp else 4.dp).size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(text, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurface)
            if (bar != null) {
                Box(
                    Modifier
                        .padding(top = 6.dp)
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(colors.high),
                ) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(bar.coerceIn(0f, 1f)).background(colors.accent))
                }
            }
            // Work whose length isn't known (Android setting an app up): the same bar, moving.
            if (bar == null && busy) {
                androidx.compose.material3.LinearProgressIndicator(
                    Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = colors.accent,
                    trackColor = colors.high,
                )
            }
        }
    }
}
