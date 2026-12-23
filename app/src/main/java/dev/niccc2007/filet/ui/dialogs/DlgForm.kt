package dev.niccc2007.filet.ui.dialogs

import dev.niccc2007.filet.ui.breathingDot
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.tabs.SmallBtn
import dev.niccc2007.filet.ui.theme.Filet
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.getValue
import androidx.compose.foundation.shape.CircleShape

/**
 * The parts of a dialogue that makes something: where it goes, which kind, how hard, cut how.
 *
 * Compress is the model (FILET-STANDARD §2). Each part here answered a fault in the dialogue it
 * came from: a result whose folder was never said, a list of formats that pushed the options off
 * the screen, a strength that was a bare number on a scale that changes with the format, and a
 * chip and a segmented pair drawn privately, differently, in every dialogue that needed one.
 */

/**
 * Where a result goes: a folder glyph, the place in words, and Change.
 *
 * Bug identified here: an archive made from a gallery or a list of new files went into the
 * folder its files were in, and nothing on screen said which. In a folder the folder is on
 * screen; anywhere else the place has to be said. The whole box takes the tap as well as Change.
 *
 * @param place the folder as words: "Download › Trips".
 * @param sub a second, smaller line under [place]: the folder's whole way when [place] is its name.
 * @param lit drawn in the accent, edge, glyph and Change, for a place that is the one thing to
 *   check before going on (where a build is saved), so Change reads at once as changing the place.
 */
@Composable
fun DlgPlace(label: String, place: String, sub: String? = null, lit: Boolean = false, onChange: () -> Unit) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(if (lit) 10.dp else 9.dp)
    Column(Modifier.fillMaxWidth().padding(bottom = if (lit) 0.dp else 13.dp)) {
        if (label.isNotBlank()) DlgFieldLabel(label)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.sunken)
                .border(1.dp, if (lit) colors.accent.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline, shape)
                .clickable(onClick = onChange)
                .padding(start = 11.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(FiletIcons.Folder, null, tint = if (lit) colors.accent else colors.fg2, modifier = Modifier.size(if (lit) 16.dp else 14.dp))
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f).padding(vertical = 5.dp)) {
                Text(
                    place,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (sub != null) {
                    Text(sub, fontSize = 10.5.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(6.dp))
            if (!lit) {
                SmallBtn("Change", onClick = onChange)
            } else {
                val btn = RoundedCornerShape(8.dp)
                Text(
                    "Change",
                    fontSize = 12.sp,
                    color = colors.accent,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .clip(btn)
                        .border(1.dp, colors.accent, btn)
                        .clickable(onClick = onChange)
                        .padding(horizontal = 11.dp, vertical = 4.dp),
                )
            }
        }
    }
}

/** One option in a [DlgChoiceGrid]: its name, a tag in mono (an extension), and a short note. */
data class DlgChoice(val name: String, val tag: String? = null, val note: String? = null)

/**
 * One of up to six options that differ in kind, three to a row, each a card.
 *
 * As rows, six formats with a sentence each were taller than a phone's sheet, and the options
 * that depend on the choice were scrolled away from it: the choice and its consequences could
 * not be seen together. A grid keeps them on one screen; the note shrinks to a few words, and a
 * row that needs more than that is a sign the options want a dialogue of their own.
 */
@Composable
fun DlgChoiceGrid(
    label: String,
    options: List<DlgChoice>,
    selected: Int,
    columns: Int = 3,
    onPick: (Int) -> Unit,
) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(11.dp)
    Column(Modifier.fillMaxWidth().padding(bottom = 13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label.isNotBlank()) DlgFieldLabel(label)
        // two per row or it looks like a ransom note
        for (row in options.indices.chunked(columns)) {
            // Every card in a row as tall as the tallest, so a note that wraps does not leave
            // its neighbours short.
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in row) {
                    val o = options[i]
                    val on = i == selected
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(shape)
                            .background(if (on) colors.sel else Color.Transparent)
                            .border(1.dp, if (on) colors.accent else MaterialTheme.colorScheme.outline, shape)
                            .selectable(selected = on, role = Role.RadioButton) { onPick(i) }
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                    ) {
                        Text(
                            o.name,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (on) colors.accent else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (o.tag != null) {
                            Text(
                                o.tag,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (on) colors.accent else colors.fg3,
                                maxLines = 1,
                            )
                        }
                        if (o.note != null) {
                            Text(o.note, fontSize = 10.sp, color = colors.fg3, lineHeight = 13.sp)
                        }
                    }
                }
                // A short last row keeps the cards the width of the rows above it.
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * A value on a scale, said in words as well as a number.
 *
 * @param words what the position means: "Balanced compression". The number alone meant nothing:
 *   a deflate level, an LZMA2 preset and a bzip2 block size are three scales that happen to be
 *   small integers.
 * @param value the exact value, in mono after the words.
 * @param low what the low end does; [high] the high end.
 */
@Composable
fun DlgSlider(
    name: String,
    words: String?,
    value: String,
    low: String,
    high: String,
    at: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
) {
    val colors = Filet.colors
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            if (words != null) {
                Text(words, fontSize = 10.5.sp, color = colors.accent)
                Spacer(Modifier.width(8.dp))
            }
            Text(value, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = colors.fg3)
        }
        FiletSlider(at, onChange, range, steps, state = listOfNotNull(words, value).joinToString(", "))
        Row(Modifier.fillMaxWidth()) {
            Text(low, fontSize = 10.5.sp, color = colors.fg3)
            Spacer(Modifier.weight(1f))
            Text(high, fontSize = 10.5.sp, color = colors.fg3, textAlign = TextAlign.End)
        }
    }
}

/**
 * The app's slider: a 4 × 24 dp bar thumb on a 10 dp track, `accent` over `sunken`, at the size
 * of the text beside it. Settings draws its rows with it and a dialogue's [DlgSlider] does too.
 *
 * Material's slider draws a 44 dp thumb and reserves a 48 dp touch square, so a slider row stood
 * twice the height of the words it belonged to. The touch band stays 32 dp to drag in. Steps
 * draw no ticks: the words and the number beside a stepped slider say where it stands.
 *
 * @param state what a screen reader says the position is, when the number alone says too little.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FiletSlider(
    value: Float,
    onChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    state: String? = null,
    /** The finger lifted: for a change too heavy to follow it. */
    onDone: (() -> Unit)? = null,
) {
    val colors = Filet.colors
    val sliderColors = SliderDefaults.colors(
        thumbColor = colors.accent,
        activeTrackColor = colors.accent,
        inactiveTrackColor = colors.sunken,
        activeTickColor = Color.Transparent,
        inactiveTickColor = Color.Transparent,
    )
    val interaction = remember { MutableInteractionSource() }
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Slider(
            value = value,
            onValueChange = onChange,
            onValueChangeFinished = onDone,
            valueRange = range,
            steps = steps,
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .then(if (state != null) Modifier.semantics { stateDescription = state } else Modifier),
            colors = sliderColors,
            interactionSource = interaction,
            thumb = {
                SliderDefaults.Thumb(
                    interactionSource = interaction,
                    colors = sliderColors,
                    thumbSize = DpSize(4.dp, 24.dp),
                )
            },
            track = { s ->
                SliderDefaults.Track(
                    sliderState = s,
                    modifier = Modifier.height(10.dp),
                    colors = sliderColors,
                )
            },
        )
    }
}

/**
 * A choice of two to four inside a dialogue: cells of equal width in one 8 dp group, the lit one
 * `accent`, as Settings' segmented row. Its edge and dividers are the `outline`, because the
 * `lineSoft` a Settings row uses is the same colour as a dialogue's ground in every dark palette.
 */
@Composable
fun DlgSegments(
    options: List<String>,
    selected: Int,
    modifier: Modifier = Modifier.fillMaxWidth(),
    /** A small state mark before an option's label, read from the others while one is shown (Set up's tabs). */
    marks: List<SegMark?> = emptyList(),
    onPick: (Int) -> Unit,
) {
    val colors = Filet.colors
    val line = MaterialTheme.colorScheme.outline
    val shape = RoundedCornerShape(8.dp)
    Row(modifier.height(IntrinsicSize.Min).clip(shape).border(1.dp, line, shape)) {
        options.forEachIndexed { i, opt ->
            val on = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(if (on) colors.accent else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton) { onPick(i) }
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val ink = if (on) MaterialTheme.colorScheme.onPrimary else colors.fg2
                    marks.getOrNull(i)?.let { mark ->
                        SegMarkDot(mark, ink)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(opt, fontSize = 11.5.sp, maxLines = 1, color = ink)
                }
            }
            if (i != options.lastIndex) Box(Modifier.width(1.dp).fillMaxHeight().background(line))
        }
    }
}

/** A segment's state mark: its work running, waiting on something elsewhere, or failed. */
enum class SegMark { RUNNING, WAITING, FAILED }

@Composable
private fun SegMarkDot(mark: SegMark, ink: Color) {
    val colors = Filet.colors
    when (mark) {
        SegMark.RUNNING -> androidx.compose.material3.CircularProgressIndicator(
            Modifier.size(9.dp), color = ink, strokeWidth = 1.5.dp,
        )
        // Still where animations are off: a steady dot says the same thing.
        SegMark.WAITING -> if (dev.niccc2007.filet.ui.reduceMotion()) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(ink.copy(alpha = 0.7f)))
        } else {
            // ENDLESS: only in the open dialogue, while it waits for the other device
            val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "seg-wait")
            val alpha = pulse.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                    androidx.compose.animation.core.tween(800),
                    androidx.compose.animation.core.RepeatMode.Reverse,
                ),
                label = "seg-wait-alpha",
            )
            Box(Modifier.size(7.dp).breathingDot(ink, alpha))
        }
        SegMark.FAILED -> Box(Modifier.size(7.dp).clip(CircleShape).background(colors.warn))
    }
}

/**
 * A choice chip: one of a row of chips that is a choice, a part size. The action chip's measures
 * with an `outline` edge; the chosen one `sel` with an `accent` edge and `accent` text, the way a
 * search pill in force is lit.
 *
 * @param mono for a size or a count, so the figures line up.
 */
@Composable
fun DlgChip(label: String, on: Boolean, mono: Boolean = false, onClick: () -> Unit) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(7.dp)
    Text(
        label,
        fontSize = 11.sp,
        fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
        color = if (on) colors.accent else colors.fg2,
        // A chip is a label, so it never breaks: a squeezed one that wraps reads as a rendering
        // fault rather than as a size.
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clip(shape)
            .background(if (on) colors.sel else Color.Transparent)
            .border(1.dp, if (on) colors.accent else MaterialTheme.colorScheme.outline, shape)
            .selectable(selected = on, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}
