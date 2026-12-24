package dev.niccc2007.filet.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Children one under another, where height left over goes to those marked [grow].
 *
 * Not a Column with weights: a weight shares the whole height out, so in a page that scrolls, where
 * there is no height to share, a weighted child is nothing tall, and in one that doesn't, a row with
 * more in it than its neighbour is cut to the same size. Here everything first gets what it needs.
 */
@Composable
fun GrowColumn(modifier: Modifier = Modifier, gap: Dp = 0.dp, content: @Composable () -> Unit) = Layout(content, modifier, GrowPolicy(gap))

/** Takes a [weight]'s part of the height left over in a [GrowColumn], up to [most] in all. */
fun Modifier.grow(weight: Float = 1f, most: Dp = Dp.Infinity): Modifier = this then Grow(weight, most)

private data class Grow(val weight: Float, val most: Dp) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = this@Grow
}

/** [spare] shared out by [weights], none past its own [room]. What one can't take goes to the rest. Pure. */
internal fun shareOut(spare: Int, weights: List<Float>, room: List<Int>): List<Int> {
    val given = IntArray(weights.size)
    var left = spare
    while (left > 0) {
        val open = weights.indices.filter { weights[it] > 0 && given[it] < room[it] }
        if (open.isEmpty()) break
        val all = open.sumOf { weights[it].toDouble() }
        val before = left
        for (i in open) {
            val part = (before * weights[i] / all).toInt().coerceAtMost(room[i] - given[i]).coerceAtMost(left)
            given[i] += part
            left -= part
        }
        // Less than a pixel each: the first that has room takes it.
        if (left == before) { val i = open.first(); val part = left.coerceAtMost(room[i] - given[i]); given[i] += part; left -= part }
    }
    return given.asList()
}

private data class GrowPolicy(private val gap: Dp) : MeasurePolicy {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val width = constraints.maxWidth
        val between = gap.roundToPx() * (measurables.size - 1).coerceAtLeast(0)
        val grows = measurables.map { it.parentData as? Grow }
        val still = measurables.mapIndexed { i, m -> if (grows[i] == null) m.measure(Constraints(minWidth = width, maxWidth = width)) else null }
        val need = measurables.mapIndexed { i, m -> still[i]?.height ?: m.minIntrinsicHeight(width) }
        val spare = (constraints.minHeight - need.sum() - between).coerceAtLeast(0)
        val more = shareOut(
            spare, grows.map { it?.weight ?: 0f },
            need.mapIndexed { i, h -> grows[i]?.most.let { if (it == null || it == Dp.Infinity) Int.MAX_VALUE else (it.roundToPx() - h).coerceAtLeast(0) } },
        )
        val placed = measurables.mapIndexed { i, m -> still[i] ?: m.measure(Constraints.fixed(width, need[i] + more[i])) }
        val height = maxOf(placed.sumOf { it.height } + between, constraints.minHeight)
        return layout(width, height) {
            var y = 0
            for (p in placed) { p.place(0, y); y += p.height + gap.roundToPx() }
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        measurables.sumOf { it.minIntrinsicHeight(width) } + gap.roundToPx() * (measurables.size - 1).coerceAtLeast(0)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int = minIntrinsicHeight(measurables, width)
}
