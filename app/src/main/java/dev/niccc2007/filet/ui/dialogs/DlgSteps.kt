package dev.niccc2007.filet.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.theme.Filet

/**
 * One step of a [DlgSteps] walk.
 *
 * @param found what was found once it is done, under its name ("Connected").
 * @param say what to do while it is the current step; words to look for go between asterisks.
 * @param button the step's one button, which opens the page it is done on.
 * @param waiting a wait line in place of the button, while Filet waits on something elsewhere.
 * @param waitAction a compact action at the wait line's end, the one that ends or repeats it
 *   ("Cancel", "Retry").
 * @param waitFailed the wait line says what failed, in the warning colour, with no spinner.
 * @param aside a quiet worded action at the step's end, for what Filet can't see ("I have it").
 * @param extra drawn under the words, before the button (a copy box).
 */
data class DlgStep(
    val title: String,
    val done: Boolean,
    val found: String? = null,
    val say: List<String> = emptyList(),
    val button: String? = null,
    val onButton: (() -> Unit)? = null,
    val waiting: String? = null,
    val waitAction: String? = null,
    val onWaitAction: (() -> Unit)? = null,
    val waitFailed: Boolean = false,
    val aside: String? = null,
    val onAside: (() -> Unit)? = null,
    val extra: (@Composable () -> Unit)? = null,
    /** Drawn under the wait line: what the step needs typed while it waits (a pairing code). */
    val under: (@Composable () -> Unit)? = null,
)

/**
 * A walk through steps done elsewhere (FILET-STANDARD §2, `DlgSteps`): done steps one line with a
 * tick, the current one open with what to do and its one button, the rest one line each. The
 * current step is the first not done.
 */
@Composable
fun DlgSteps(steps: List<DlgStep>) {
    // which step are we stuck on
    val current = steps.indexOfFirst { !it.done }
    Column(Modifier.fillMaxWidth()) {
        steps.forEachIndexed { i, step ->
            when {
                step.done -> DoneStep(step)
                i == current -> CurrentStep(i + 1, step)
                else -> LaterStep(i + 1, step)
            }
        }
    }
}

@Composable
private fun Disc(on: Boolean, content: @Composable () -> Unit) {
    val colors = Filet.colors
    Box(
        Modifier.size(18.dp).clip(CircleShape).background(if (on) colors.accent else colors.high),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun Number(n: Int, on: Boolean) = Disc(on) {
    Text(
        "$n",
        fontSize = 10.5.sp,
        color = if (on) MaterialTheme.colorScheme.onPrimary else Filet.colors.fg2,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
private fun DoneStep(step: DlgStep) {
    val colors = Filet.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Disc(on = true) {
                Icon(FiletIcons.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(11.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(step.title, fontSize = 12.sp, color = colors.fg2)
        }
        if (step.found != null) {
            Text(step.found, fontSize = 10.5.sp, lineHeight = 14.sp, color = colors.fg3, modifier = Modifier.padding(start = 26.dp))
        }
    }
}

@Composable
private fun LaterStep(n: Int, step: DlgStep) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Number(n, on = false)
        Spacer(Modifier.width(8.dp))
        Text(step.title, fontSize = 12.sp, color = Filet.colors.fg3)
    }
}

@Composable
private fun CurrentStep(n: Int, step: DlgStep) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(shape)
            .background(colors.sunken)
            .border(1.dp, colors.accent.copy(alpha = 0.55f), shape)
            .padding(start = 10.dp, end = 10.dp, top = 9.dp, bottom = 11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Number(n, on = true)
            Spacer(Modifier.width(8.dp))
            Text(step.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        }
        Column(Modifier.padding(start = 26.dp)) {
            for (line in step.say) {
                Spacer(Modifier.height(5.dp))
                Text(marked(line), fontSize = 11.5.sp, lineHeight = 16.sp, color = colors.fg2)
            }
            step.extra?.let {
                Spacer(Modifier.height(8.dp))
                it()
            }
            when {
                step.waiting != null -> {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(colors.raised)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (step.waitFailed) {
                            Icon(
                                FiletIcons.Warn, null, tint = colors.warn, modifier = Modifier.size(14.dp),
                            )
                        } else {
                            androidx.compose.material3.CircularProgressIndicator(
                                Modifier.size(14.dp), color = colors.accent, strokeWidth = 1.5.dp,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            step.waiting,
                            fontSize = 11.5.sp,
                            color = if (step.waitFailed) colors.warn else colors.fg2,
                            modifier = Modifier.weight(1f),
                        )
                        if (step.waitAction != null && step.onWaitAction != null) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                step.waitAction,
                                fontSize = 11.sp,
                                color = colors.fg2,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(colors.high)
                                    .clickable(onClick = step.onWaitAction)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
            step.under?.let {
                Spacer(Modifier.height(8.dp))
                it()
            }
            if (step.button != null || step.aside != null) {
                Spacer(Modifier.height(9.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (step.button != null && step.onButton != null) {
                        Text(
                            step.button,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.accent)
                                .clickable(onClick = step.onButton)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (step.aside != null && step.onAside != null) {
                        Text(
                            step.aside,
                            fontSize = 12.sp,
                            color = colors.accent,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = step.onAside).padding(6.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Words between asterisks in the text's own colour and weight, the rest as it is. */
@Composable
private fun marked(line: String): AnnotatedString {
    val strong = MaterialTheme.colorScheme.onSurface
    return buildAnnotatedString {
        line.split('*').forEachIndexed { i, part ->
            if (i % 2 == 1) withStyle(SpanStyle(color = strong, fontWeight = FontWeight.SemiBold)) { append(part) } else append(part)
        }
    }
}
