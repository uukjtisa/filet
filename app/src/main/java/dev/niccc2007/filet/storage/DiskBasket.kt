package dev.niccc2007.filet.storage

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.DeleteWords
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.VolumeInfo
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgChip
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.KindInks
import dev.niccc2007.filet.ui.theme.seam

/** The basket bar's resting height, its height while something is dragged, and docked in full view. */
private val REST = 32.dp
private val OPEN = 44.dp
private val DOCKED = 38.dp

/** How much of the pane's foot the floating bar takes, so lists and the dock clear it. */
val BASKET_INSET: Dp = REST + 10.dp + 8.dp

/**
 * Disk map's basket bar (approved mock round 17, E1-E2): always at the map's foot. At rest a slim
 * floating bar ("Basket · drag files or folders here", or what it holds and Review); while a row
 * or a box is dragged it grows a little and turns into the drop zone; in full view it docks under
 * the boxes, flat and full width, and turns red-dashed in place.
 *
 * @param dropZone the host's registration of this bar as the basket's drop target.
 */
@Composable
fun BasketBar(
    items: List<BasketItem>,
    docked: Boolean,
    dragging: Boolean,
    hot: Boolean,
    instant: Boolean,
    onOpen: () -> Unit,
    dropZone: Modifier,
    modifier: Modifier = Modifier,
) {
    val colors = Filet.colors
    val has = items.isNotEmpty()
    val height by animateDpAsState(
        when {
            docked -> DOCKED
            dragging -> OPEN
            else -> REST
        },
        if (instant) tween(0) else tween(140),
        label = "basketHeight",
    )
    val side by animateDpAsState(if (docked) 0.dp else 12.dp, if (instant) tween(0) else tween(200), label = "basketSide")
    val foot by animateDpAsState(if (docked) 0.dp else 10.dp, if (instant) tween(0) else tween(200), label = "basketFoot")
    val corner by animateDpAsState(if (docked) 0.dp else 11.dp, if (instant) tween(0) else tween(200), label = "basketCorner")
    // A short pop when something lands in it.
    val pop = remember { Animatable(1f) }
    var seen by remember { mutableIntStateOf(items.size) }
    LaunchedEffect(items.size) {
        if (items.size > seen && !instant) {
            pop.animateTo(1f, keyframes { durationMillis = 450; 1.04f at 157; 1f at 450 })
        }
        seen = items.size
    }
    val red = colors.bad
    val ground = when {
        hot -> red.copy(alpha = 0.26f).compositeOver(colors.raised)
        dragging -> red.copy(alpha = 0.14f).compositeOver(colors.raised)
        else -> colors.raised
    }
    val shape = RoundedCornerShape(corner)
    Box(
        modifier
            .fillMaxWidth()
            .padding(start = side, end = side, bottom = foot)
            .height(height)
            .scale(pop.value)
            .then(if (docked) Modifier else Modifier.shadow(6.dp, shape, clip = false))
            .clip(shape)
            .background(ground)
            .then(dropZone)
            .drawBehind {
                val r = corner.toPx()
                when {
                    dragging && !hot -> drawRoundRect(
                        red,
                        Offset(0.75.dp.toPx(), 0.75.dp.toPx()),
                        Size(size.width - 1.5.dp.toPx(), size.height - 1.5.dp.toPx()),
                        CornerRadius(r),
                        style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
                    )
                    hot -> drawRoundRect(red, Offset(0.75.dp.toPx(), 0.75.dp.toPx()), Size(size.width - 1.5.dp.toPx(), size.height - 1.5.dp.toPx()), CornerRadius(r), style = Stroke(1.5.dp.toPx()))
                    docked -> drawRect(colors.seam, Offset.Zero, Size(size.width, 1.dp.toPx()))
                    else -> drawRoundRect(colors.seam, Offset(0.5.dp.toPx(), 0.5.dp.toPx()), Size(size.width - 1.dp.toPx(), size.height - 1.dp.toPx()), CornerRadius(r), style = Stroke(1.dp.toPx()))
                }
            }
            .clickable(onClick = onOpen)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(FiletIcons.Basket, null, tint = if (has || dragging) red else colors.fg3, modifier = Modifier.size(16.dp))
            if (dragging) {
                Text("Drop to add to the basket", fontSize = 12.sp, color = red, maxLines = 1, modifier = Modifier.weight(1f))
            } else {
                val words = if (!has) {
                    buildAnnotatedString { append("Basket · drag files or folders here") }
                } else {
                    buildAnnotatedString {
                        append("Basket · ")
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)) { append("${items.size}") }
                        append(" · ${humanSize(MapBasket.total(items))}")
                    }
                }
                Text(words, fontSize = 11.5.sp, color = colors.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (has) Text("Review", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = colors.accent, maxLines = 1)
            }
        }
    }
}

/**
 * The basket, looked over before it goes (approved mock round 17, E3): what deleting it frees on
 * the drive, its items as a list (each one can be kept back) or as boxes, and how: to the bin, or
 * Skip the bin for good. The same delete as everywhere else ([BrowserViewModel.deleteBasket]):
 * an item the bin can't take is said before anything is pressed, in the delete question's words.
 */
@Composable
fun BasketReview(vm: BrowserViewModel, map: DiskMap, volume: VolumeInfo?, onDismiss: () -> Unit) {
    val colors = Filet.colors
    val items by map.basket.items.collectAsState()
    var forGood by remember { mutableStateOf(false) }
    var asMap by remember { mutableStateOf(false) }
    val sorted = remember(items) { items.sortedByDescending { it.bytes } }
    val sum = MapBasket.total(items)
    // What the bin would do with them: an item it can't take goes for good, said as soon as the
    // folders are measured. The button doesn't wait for that, as in the delete question
    // (DeleteDialog): an item sent to the bin before it is known stays where it is if refused.
    val plans by produceState<List<dev.niccc2007.filet.bin.Bins.Plan>?>(null, items) {
        value = runCatching { vm.planPaths(items.map { it.path }) }.getOrNull()
    }
    val refused = remember(plans) { plans.orEmpty().filterNot { it.toBin }.map { it.node.path }.toSet() }
    val answered = remember(plans) { android.os.SystemClock.uptimeMillis() }
    val gone = if (forGood) items.size else items.count { it.path in refused }
    val toBin = items.size - gone
    val red = forGood || (items.isNotEmpty() && toBin == 0)

    val elevated = dev.niccc2007.filet.elevated.throughElevated(vm.vfs, remember(items) { items.map { it.path } })
    Dlg(onDismiss = onDismiss, elevated = elevated) {
        // STANDARD OK: Skip the bin turns the whole dialogue red and the close cross goes with it.
        DlgHeader(
            FiletIcons.Basket,
            "Delete basket",
            sub = "${items.size} ${if (items.size == 1) "item" else "items"} · ${humanSize(sum)}",
            tone = if (red) DlgTone.BAD else DlgTone.NORMAL,
            onClose = if (red) null else onDismiss,
        )
        DlgBody {
            if (volume?.total != null && volume.free != null) {
                FreedStatus(volume, sum, forGood || toBin == 0)
            }
            if (!forGood && gone > 0 && toBin > 0) {
                Spacer(Modifier.height(8.dp))
                DlgWarn(DeleteWords.mixed(gone))
            }
            DlgSection("In the basket", trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    DlgChip("List", on = !asMap) { asMap = false }
                    DlgChip("Map", on = asMap) { asMap = true }
                }
            })
            if (asMap) {
                BasketMap(sorted)
                DlgCaption("The same items as boxes, biggest first. Switch to List to take one out.")
            } else {
                BasketList(sorted) { map.basket.remove(it.path) }
            }
            DlgSection("How")
            DlgTick(forGood, "Skip the bin", "Frees the space now. There is no undo.", bad = true) { forGood = !forGood }
        }
        DlgFooter {
            DlgBtn("Empty basket") {
                map.basket.clear()
                onDismiss()
            }
            DlgBtn(
                when {
                    red -> "Delete ${humanSize(sum)}"
                    gone > 0 -> DeleteWords.confirm(toBin, gone)
                    else -> "Move ${items.size} to the bin"
                },
                kind = if (red || gone > 0) BtnKind.DANGER else BtnKind.PRIMARY,
                enabled = items.isNotEmpty(),
            ) {
                // double clicked delete, did we
                if (gone > 0 && !forGood && android.os.SystemClock.uptimeMillis() - answered < dev.niccc2007.filet.browser.TURNED_MS) return@DlgBtn
                vm.deleteBasket(map.root, forGood, toBin = if (forGood) emptySet() else items.map { it.path }.filterNot { it in refused }.toSet())
                onDismiss()
            }
        }
    }
}

/** "<drive> used X → Y", the bar with the part it frees hatched, and when that space comes back. */
@Composable
private fun FreedStatus(volume: VolumeInfo, sum: Long, now: Boolean) {
    val colors = Filet.colors
    val total = volume.total ?: return
    val used = (total - (volume.free ?: 0L)).coerceAtLeast(0L)
    val after = (used - sum).coerceAtLeast(0L)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(colors.sunken)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${volume.label} used", fontSize = 11.5.sp, color = colors.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)) { append(humanSize(used)) }
                    withStyle(SpanStyle(color = colors.fg3)) { append(" → ") }
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = colors.good)) { append(humanSize(after)) }
                },
                fontSize = 11.5.sp,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(6.dp))
        val good = colors.good
        val accent = colors.accent
        val ground = colors.high
        Canvas(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))) {
            drawRect(ground)
            val a = size.width * (after.toFloat() / total)
            val g = size.width * (sum.coerceAtMost(used).toFloat() / total)
            drawRect(accent, Offset.Zero, Size(a, size.height))
            val p = 6.dp.toPx() / 1.41421f
            drawRect(
                Brush.linearGradient(0f to good, 0.5f to good, 0.5f to good.copy(alpha = 0.35f), 1f to good.copy(alpha = 0.35f), start = Offset.Zero, end = Offset(p, p), tileMode = TileMode.Repeated),
                Offset(a, 0f),
                Size(g, size.height),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (now) "Frees ${humanSize(sum)} now." else "Frees ${humanSize(sum)} when the bin is emptied.",
            fontSize = 11.sp,
            color = colors.fg3,
        )
    }
}

/** The basket's items, largest first: each with its kind's edge, where it is, and Keep. */
@Composable
private fun BasketList(items: List<BasketItem>, onKeep: (BasketItem) -> Unit) {
    val colors = Filet.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .border(1.dp, colors.seam, RoundedCornerShape(11.dp)),
    ) {
        items.forEachIndexed { n, it ->
            if (n > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(colors.seam))
            Row(
                Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min).padding(start = 10.dp, top = 7.dp, bottom = 7.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(4.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(KindInks.current(it.kind).fill))
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (it.isDir) {
                            Icon(FiletIcons.Folder, null, tint = colors.fg3, modifier = Modifier.size(12.dp))
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(it.name, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val where = it.path.parent?.path ?: ""
                    Text(
                        buildAnnotatedString {
                            append(where)
                            if (it.isDir) append(" · ${"%,d".format(it.files)} files")
                            it.note?.let { note ->
                                append(" · ")
                                withStyle(SpanStyle(color = colors.good)) { append(note) }
                            }
                        },
                        fontSize = 10.5.sp,
                        color = colors.fg3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(humanSize(it.bytes), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                Text(
                    "Keep",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.accent,
                    maxLines = 1,
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .clickable { onKeep(it) }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                )
            }
        }
    }
}

/** The basket as boxes: the same treemap the map draws, for the basket's items alone. */
@Composable
private fun BasketMap(items: List<BasketItem>) {
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val ground = MaterialTheme.colorScheme.background
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(11.dp)).background(Filet.colors.sunken)) {
        val w = maxWidth.value
        val boxes = remember(items, w) { MapBoxes.squarify(items.map { it.bytes.coerceAtLeast(0) }, w, 190f) }
        Canvas(Modifier.fillMaxWidth().height(190.dp)) {
            drawRect(ground)
            for (b in boxes) {
                val it = items[b.index]
                val ink = KindInks.of(it.kind, light)
                val l = b.x.dp.toPx() + 0.5.dp.toPx()
                val t = b.y.dp.toPx() + 0.5.dp.toPx()
                val bw = (b.w.dp.toPx() - 1.dp.toPx()).coerceAtLeast(0f)
                val bh = (b.h.dp.toPx() - 1.dp.toPx()).coerceAtLeast(0f)
                drawRoundRect(ink.fill, Offset(l, t), Size(bw, bh), CornerRadius(4.dp.toPx().coerceAtMost(bw / 2f)))
                if (b.h > 30f && b.w > 50f) {
                    val name = measurer.measure(it.name, androidx.compose.ui.text.TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = androidx.compose.ui.unit.Constraints(maxWidth = (bw - 10.dp.toPx()).toInt().coerceAtLeast(1)))
                    val size = measurer.measure(humanSize(it.bytes), androidx.compose.ui.text.TextStyle(fontSize = 10.sp), maxLines = 1)
                    // STANDARD OK: a box's label in the basket's map is cut at the box's edge, as the mock's is.
                    drawText(name, color = ink.word, topLeft = Offset(l + 5.dp.toPx(), t + 3.dp.toPx()))
                    drawText(size, color = ink.word.copy(alpha = 0.8f), topLeft = Offset(l + 5.dp.toPx(), t + 3.dp.toPx() + name.size.height))
                }
            }
        }
    }
}
