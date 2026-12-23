package dev.niccc2007.filet.browser

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.icons.FolderDrawing
import dev.niccc2007.filet.icons.FolderStyles
import dev.niccc2007.filet.icons.IconStyle
import dev.niccc2007.filet.icons.LocalPlaceLook
import dev.niccc2007.filet.icons.PlaceLook
import dev.niccc2007.filet.icons.drawFolder
import dev.niccc2007.filet.icons.drawTypeIcon
import dev.niccc2007.filet.links.LinkFormat
import dev.niccc2007.filet.media.AudioFacts
import dev.niccc2007.filet.media.Thumbnails
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import kotlin.math.roundToInt

/**
 * Which folder-list rows and grid tiles are drawn as [LightFileRow] / [LightFileTile] while the
 * list is flung fast or its bar is held (`ScrubRow`, FILET-STANDARD §7).
 *
 * The common row is painted: a flat list's file or folder in the app's drawn looks. What the
 * painting does not draw keeps the light switch on the full row (`FileRow(light = true)`): a tree
 * row (chevron, guides, slide), a selected or taken-in row (its tick), a row chosen in a pick, a
 * locked file (its lock), a link (drawn as its target, which is a lookup), a split part's or
 * damaged file's word, Disk map's bars, and the Legacy looks. A pick's chosen mark is asked at the
 * call site, inside the light form only ([isChosenForPick] is a composable read).
 */
internal object LightRows {
    fun paints(node: VNode, tree: Boolean, diskMap: Boolean, selected: Boolean, included: Boolean, place: PlaceLook): Boolean =
        !tree && !diskMap && !selected && !included && !node.encrypted &&
            (place.folders == FolderDrawing.DRAWN || place.folders == FolderDrawing.DRAWN_WHOLE) &&
            place.files != IconStyle.LEGACY &&
            !LinkFormat.isLink(node) &&
            PartLooks.of(node)?.incomplete != true && !PartLooks.isDamaged(node)
}

/**
 * The heights a folder list's full rows measured, by row key, at one list width. A painted row
 * takes its full row's measured height when there is one, so turning full never moves a pixel; a
 * row never yet drawn full takes the height [LightFileRow] works out by the full row's own rules.
 */
internal class RowHeights {
    private val px = HashMap<Any, Int>()
    private var width = -1

    fun of(key: Any, widthPx: Int): Int? {
        if (widthPx != width) return null
        return px[key]
    }

    fun keep(key: Any, widthPx: Int, heightPx: Int) {
        if (widthPx != width) {
            px.clear()
            width = widthPx
        }
        px[key] = heightPx
    }
}

/**
 * A flat folder-list row painted as one element, for a fling or a held bar ([ScrubRow]): [FileRow]'s
 * places and sizes with nothing composed inside it. The icon is the full row's own drawing
 * (`drawFolder` from what is already held, `drawTypeIcon`, a picture only when already decoded);
 * the name is the full row's fitted layout ([NameFits], shared, so neither fits it twice); the line
 * under it and the column beside it are the full row's words from what is already known (the
 * count, the total, the bitrate), laid out once.
 *
 * Bug identified here: the first light form was the full row with its loading switched off, a
 * Row of a Box, a Column, two to four texts, a Canvas and their modifiers, and on the phone a fling
 * through a long folder still dropped one frame in five while those were built. All Music's and
 * the gallery's light rows are single painted elements, and so is this one.
 *
 * Its height: the full row's measured height for this key when there is one ([RowHeights]); else
 * the full row's own sum, `max(row height, padding + max(icon, name + line, column))`, from the same
 * fitted name and the same text style, which lands on the same pixel.
 */
@Composable
internal fun LightFileRow(
    node: VNode,
    metrics: PaneMetrics,
    display: EntryDisplay,
    /** Where a row at depth 0 starts: the list's `TreeScale.Steps.at(0)`. */
    startDp: Float,
    dropTarget: Boolean,
    thumbnails: Boolean,
    heights: RowHeights,
    key: Any,
    modifier: Modifier = Modifier,
) {
    val colors = Filet.colors
    val density = LocalDensity.current
    val context = LocalContext.current
    val glass = context.resources.displayMetrics.density
    val fonts = LocalFontFamilyResolver.current
    val direction = LocalLayoutDirection.current
    val onSurface = MaterialTheme.colorScheme.onSurface
    val textStyle = LocalTextStyle.current
    val place = LocalPlaceLook.current
    val bytes = LocalFolderBytes.current
    val graph = remember(context) { runCatching { FiletApp.graphOf(context) }.getOrNull() }
    val styles = remember(graph) { graph?.let { runCatching { FolderStyles.of(context) }.getOrNull() } }
    val step = metrics.step
    val side = SideColumn.slotFor(display, node.isDir)
    val sideFits = SideColumn.fits(side, metrics)
    val cellDp = if (side != null && sideFits) sideWidthDp(side, node.isDir, display, step.metaSize) else 0
    // Read here, not in the plan, so a workspace learnt to be raw redraws its rows.
    val workLine = dev.niccc2007.filet.apk.WorkingCopyPlace.meaning(node)
    val holder = remember(node, metrics, display, startDp, thumbnails, workLine) { LightHolder() }
    Spacer(
        modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val width = constraints.maxWidth
                val plan = holder.plan?.takeIf { holder.width == width } ?: plan(
                    node, metrics, display, startDp, width, cellDp, side.takeIf { sideFits }, bytes != null,
                    onSurface, colors.fg3, textStyle, density, glass, fonts, direction, workLine,
                ).also {
                    holder.plan = it
                    holder.width = width
                }
                val h = heights.of(key, width) ?: plan.height
                val placeable = measurable.measure(Constraints.fixed(width, h))
                layout(width, h) { placeable.place(0, 0) }
            }
            .drawBehind {
                val plan = holder.plan ?: return@drawBehind
                if (dropTarget) drawRect(colors.drop)
                // Centred in the height it was given, which is the full row's when that is known.
                val inner = size.height - plan.padV * 2
                fun top(h: Int) = plan.padV + ((inner - h) / 2f).roundToInt()
                val iconTop = top(plan.iconPx)
                inset(plan.padStart.toFloat(), iconTop.toFloat(), size.width - plan.padStart - plan.iconPx, size.height - iconTop - plan.iconPx) {
                    drawIcon(node, plan.iconPx.toFloat(), metrics.icon.toFloat(), thumbnails, graph?.folderPeek, styles?.byPath?.value ?: emptyMap(), place, colors.high, colors.raised, colors.accent)
                }
                val colTop = top(plan.columnPx)
                translate(plan.nameX.toFloat(), colTop.toFloat()) {
                    drawFitted(plan.name, plan.nameWidth.toFloat(), plan.name.heightPx.toFloat())
                    plan.detail?.let { drawText(it, topLeft = Offset(0f, plan.name.heightPx.toFloat())) }
                }
                plan.side?.let { cell ->
                    drawText(cell, topLeft = Offset((plan.sideRight - cell.size.width).toFloat(), top(cell.size.height).toFloat()))
                }
            },
    )
}

/**
 * A grid tile painted as one element, for a fling or a held bar: [FileTileBody]'s places and sizes
 * ([FileTile]'s 10/6 dp padding, the picture slot, 7 dp, then [TileNameWithFoot]'s name and foot by
 * [TileName.foot]), the picture the full tile's own drawing from what is held, the name the full
 * tile's fitted layout ([TileName.spec], the same [NameFits] entry), the foot its words from what
 * is known. Its height: the full tile's measured one when there is one ([RowHeights]).
 */
@Composable
internal fun LightFileTile(
    node: VNode,
    metrics: PaneMetrics,
    dropTarget: Boolean,
    thumbnails: Boolean,
    heights: RowHeights,
    key: Any,
    modifier: Modifier = Modifier,
) {
    val colors = Filet.colors
    val density = LocalDensity.current
    val context = LocalContext.current
    val glass = context.resources.displayMetrics.density
    val fonts = LocalFontFamilyResolver.current
    val direction = LocalLayoutDirection.current
    val onSurface = MaterialTheme.colorScheme.onSurface
    val textStyle = LocalTextStyle.current
    // A tile wears the Grid look (FileTile provides it the same way).
    val place = dev.niccc2007.filet.icons.LocalIconStyles.current.grid
    val bytes = LocalFolderBytes.current
    val graph = remember(context) { runCatching { FiletApp.graphOf(context) }.getOrNull() }
    val styles = remember(graph) { graph?.let { runCatching { FolderStyles.of(context) }.getOrNull() } }
    val holder = remember(node, metrics, thumbnails) { TileHolder() }
    Spacer(
        modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val width = constraints.maxWidth
                val plan = holder.plan?.takeIf { holder.width == width } ?: tilePlan(
                    node, metrics, width, bytes != null, onSurface, colors.fg3, textStyle, density, glass, fonts, direction,
                ).also {
                    holder.plan = it
                    holder.width = width
                }
                val h = heights.of(key, width) ?: plan.height
                val placeable = measurable.measure(Constraints.fixed(width, h))
                layout(width, h) { placeable.place(0, 0) }
            }
            .drawBehind {
                val plan = holder.plan ?: return@drawBehind
                if (dropTarget) drawRoundRect(colors.drop, cornerRadius = CornerRadius(10.dp.toPx()))
                // The Column centres its content in the height it was given.
                val top = plan.padV + ((size.height - plan.padV * 2 - plan.content) / 2f).roundToInt()
                val slotX = (size.width - plan.slotPx) / 2f
                inset(slotX, top.toFloat(), size.width - slotX - plan.slotPx, size.height - top - plan.slotPx) {
                    drawIcon(node, plan.slotPx.toFloat(), plan.slotDp, thumbnails, graph?.folderPeek, styles?.byPath?.value ?: emptyMap(), place, colors.high, colors.raised, colors.accent)
                }
                val nameTop = top + plan.slotPx + plan.gapPx
                translate(plan.padH.toFloat(), nameTop.toFloat()) {
                    drawFitted(plan.name, plan.innerW.toFloat(), plan.name.heightPx.toFloat())
                    plan.foot?.let { drawText(it, topLeft = Offset(((plan.innerW - it.size.width) / 2).toFloat(), plan.footTop.toFloat())) }
                }
            },
    )
}

private class TilePlan(
    val height: Int,
    val padV: Int,
    val padH: Int,
    val innerW: Int,
    val slotPx: Int,
    val slotDp: Float,
    val gapPx: Int,
    val name: FittedLayout,
    val foot: TextLayoutResult?,
    val footTop: Int,
    /** The column's content: slot, gap, name and foot. */
    val content: Int,
)

private class TileHolder {
    var width = -1
    var plan: TilePlan? = null
}

/** [FileTileBody]'s layout, worked out without composing it. */
private fun tilePlan(
    node: VNode,
    metrics: PaneMetrics,
    width: Int,
    totalsOn: Boolean,
    nameInk: androidx.compose.ui.graphics.Color,
    metaInk: androidx.compose.ui.graphics.Color,
    textStyle: TextStyle,
    density: Density,
    glass: Float,
    fonts: FontFamily.Resolver,
    direction: LayoutDirection,
): TilePlan = with(density) {
    val step = metrics.step
    val padV = 10.dp.roundToPx()
    val padH = 6.dp.roundToPx()
    val innerW = (width - padH * 2).coerceAtLeast(0)
    val picture = TileGrid.picture(metrics.widthDp - 12f, step)
    val slotPx = picture.slot.dp.roundToPx()
    val gapPx = 7.dp.roundToPx()
    val startSp = TileName.startFor(step)
    val wide = step.tile != null && TileGrid.columns(metrics.widthDp - 12f, step.tile.toFloat()) >= 5
    val name = NameFits.layoutFor(
        TileName.spec(node.name, nameInk, wide, node.isDir, startSp, fixedArea = false, glass = glass),
        innerW, density, glass, fonts, direction,
    )
    val scale = density.density / glass
    val ladder = TileName.ladder(innerW / glass, wide, startSp)
    val area = kotlin.math.ceil(TileName.nominal(TileName.areaSp(ladder), scale).sp.toPx()).toInt()
    val meta = textStyle.merge(TextStyle(fontSize = step.metaSize.sp, color = metaInk))
    // The foot FileTileBody draws in the common case: a folder's count (and total on a wide tile)
    // from what is known, a file's size. An unknown count keeps its line (DetailLine).
    val foot = if (node.isDir && metrics.showSize) {
        val parts = RowDetails.tileParts(step.tile ?: 0)
        val count = FolderCounts.peek(node.path, node.mtime)?.value
        val total = if (DetailPart.TOTAL in parts && totalsOn) RowTotals.last(node.path)?.total ?: FolderTotal.Unknown else FolderTotal.Unknown
        val pieces = RowDetails.pieces(
            parts = parts.filter { it != DetailPart.COUNT || count != null },
            isDir = true,
            size = node.size,
            at = node.mtime,
            count = count,
            name = node.name,
            display = EntryDisplay(),
            total = total,
        )
        LightText.line(pieces.joinToString(RowDetails.JOIN) { it.text }, meta, innerW, density, fonts, direction)
    } else if (!node.isDir && node.size >= 0 && metrics.showSize) {
        LightText.line(humanSize(node.size), meta, innerW, density, fonts, direction)
    } else {
        null
    }
    val (footTop, block) = TileName.foot(area, name.heightPx, foot?.size?.height ?: 0, TileName.FOOT_GAP_DP.dp.roundToPx())
    val content = slotPx + gapPx + block
    TilePlan(
        height = padV * 2 + content,
        padV = padV,
        padH = padH,
        innerW = innerW,
        slotPx = slotPx,
        slotDp = picture.slot,
        gapPx = gapPx,
        name = name,
        foot = foot,
        footTop = footTop,
        content = content,
    )
}

/** What a painted row draws and where, worked out once per width. */
private class LightPlan(
    val height: Int,
    val padV: Int,
    val padStart: Int,
    val iconPx: Int,
    val nameX: Int,
    val nameWidth: Int,
    val name: FittedLayout,
    val detail: TextLayoutResult?,
    val side: TextLayoutResult?,
    val sideRight: Int,
    val columnPx: Int,
)

private class LightHolder {
    var width = -1
    var plan: LightPlan? = null
}

/** [FileRowBody]'s layout, worked out without composing it. Its sizes are the full row's. */
private fun plan(
    node: VNode,
    metrics: PaneMetrics,
    display: EntryDisplay,
    startDp: Float,
    width: Int,
    cellDp: Int,
    side: DetailPart?,
    totalsOn: Boolean,
    nameInk: androidx.compose.ui.graphics.Color,
    metaInk: androidx.compose.ui.graphics.Color,
    textStyle: TextStyle,
    density: Density,
    glass: Float,
    fonts: FontFamily.Resolver,
    direction: LayoutDirection,
    workLine: String?,
): LightPlan = with(density) {
    val step = metrics.step
    val padV = (if (step.twoLine) 6.dp else 3.dp).roundToPx()
    val padStart = startDp.dp.roundToPx()
    val padEnd = 10.dp.roundToPx()
    val iconPx = metrics.icon.dp.roundToPx()
    val gap = 10.dp.roundToPx()
    val sideW = if (side != null) 8.dp.roundToPx() + cellDp.dp.roundToPx() else 0
    val nameX = padStart + iconPx + gap
    val nameWidth = (width - nameX - padEnd - sideW).coerceAtLeast(0)
    val name = NameFits.layoutFor(
        ListName.spec(
            AnnotatedString(node.name),
            nameInk,
            step.nameSize.toFloat(),
            nameLineCount(step.twoLine, metrics.oneLineName, metrics.nameLines),
            isDir = node.isDir,
            fontWeight = if (node.isDir) FontWeight.Medium else FontWeight.Normal,
        ),
        nameWidth, density, glass, fonts, direction,
    )
    // What the full row knows at once: a held count, the total this folder showed last, a known
    // bitrate. The same pieces the full row builds from them.
    val count = if (node.isDir && RowDetails.needsCount(display)) FolderCounts.peek(node.path, node.mtime)?.value else null
    val detailLine = RowDetails.lineShown(step.twoLine, node.isDir)
    val wantsTotal = node.isDir && totalsOn &&
        ((detailLine && DetailPart.TOTAL in display.parts) || side == DetailPart.TOTAL)
    val total = if (wantsTotal) RowTotals.last(node.path)?.total ?: FolderTotal.Unknown else FolderTotal.Unknown
    val bitrate = if ((step.twoLine && DetailPart.BITRATE in display.parts) || side == DetailPart.BITRATE) {
        AudioFacts.known(node)?.bitrate
    } else {
        null
    }
    val meta = textStyle.merge(TextStyle(fontSize = step.metaSize.sp, color = metaInk))
    val detail = if (detailLine && workLine != null) {
        // At an APK workspace's top, what each entry holds, in place of its date and size.
        LightText.line(workLine, meta, nameWidth, density, fonts, direction)
    } else if (detailLine && display.parts.isNotEmpty()) {
        val part = PartLooks.of(node)
        val pieces = RowDetails.pieces(display.parts, node.isDir, node.size, node.mtime, count, node.name, display, total, bitrate = bitrate)
            .let { all -> if (part?.archive == true) RowDetails.namingSet(all, part.typeLine()) else all }
        LightText.line(pieces.joinToString(RowDetails.JOIN) { it.text }, meta, nameWidth, density, fonts, direction)
    } else {
        null
    }
    val sideText = if (side != null) {
        RowDetails.one(side, node.isDir, node.size, node.mtime, count, node.name, display, total, bitrate = bitrate)
    } else {
        ""
    }
    val sideLaid = if (sideText.isNotEmpty()) {
        LightText.line(sideText, meta.merge(TextStyle(fontFeatureSettings = "tnum")), cellDp.dp.roundToPx(), density, fonts, direction)
    } else {
        null
    }
    val columnPx = name.heightPx + (detail?.size?.height ?: 0)
    val content = maxOf(iconPx, columnPx, sideLaid?.size?.height ?: 0)
    LightPlan(
        height = maxOf(metrics.rowHeight.dp.roundToPx(), padV * 2 + content),
        padV = padV,
        padStart = padStart,
        iconPx = iconPx,
        nameX = nameX,
        nameWidth = nameWidth,
        name = name,
        detail = detail,
        side = sideLaid,
        sideRight = width - padEnd,
        columnPx = columnPx,
    )
}

/**
 * The row's icon, drawn in a box [px] square: the folder from what is held ([heldFolder]), a
 * picture already decoded, or the file's type ([drawTypeIcon]) - [FileThumb]'s three answers,
 * without its loading.
 */
private fun DrawScope.drawIcon(
    node: VNode,
    px: Float,
    dp: Float,
    thumbnails: Boolean,
    peek: FolderPeek?,
    chosen: Map<String, dev.niccc2007.filet.icons.FolderLook>,
    place: PlaceLook,
    ground: androidx.compose.ui.graphics.Color,
    /** The two colours of a bundle's type corner ([drawBundleCorner]). */
    raised: androidx.compose.ui.graphics.Color,
    accent: androidx.compose.ui.graphics.Color,
) {
    // As FileThumb draws it: a workspace's code folder is one dex.
    if (node.isDir && dev.niccc2007.filet.apk.WorkingCopyPlace.isCodeFolder(node.path)) {
        drawTypeIcon("dex")
        return
    }
    if (node.isDir) {
        val held = heldFolder(node, dp, px, previews = thumbnails, peek = peek, chosen = chosen, folders = place.folders)
        drawFolder(held.inside, held.look, whole = held.whole)
        return
    }
    val picture = if (thumbnails && Thumbnails.canPreview(node)) {
        Thumbnails.peek(node.path, node.size, node.mtime, thumbPx(dp))?.bitmap
    } else {
        null
    }
    if (picture == null) {
        drawTypeIcon(FileKind.partArtOf(node) ?: node.extension)
        return
    }
    // ThumbPicture's corner, ground and crop.
    val corner = (dp.coerceAtMost(10f) * 0.28f).dp.toPx()
    val clip = Path().apply { addRoundRect(RoundRect(0f, 0f, px, px, CornerRadius(corner))) }
    clipPath(clip) {
        drawRect(ground, size = Size(px, px))
        val side = minOf(picture.width, picture.height)
        drawImage(
            picture.asImageBitmap(),
            srcOffset = IntOffset((picture.width - side) / 2, (picture.height - side) / 2),
            srcSize = IntSize(side, side),
            dstSize = IntSize(px.roundToInt(), px.roundToInt()),
        )
    }
    if (isBundleType(node.extension)) drawBundleCorner(node.extension, px, raised, accent)
}

/**
 * One line of a painted row's words, laid out by Compose's own text measuring so it is the full
 * row's line to the pixel, cut with an ellipsis where the full row's is. A shared measurer with a
 * cache, since the same "12 items" and dates repeat down a list. Main thread only.
 */
internal object LightText {
    private var measurer: TextMeasurer? = null
    private var measurerFor: Triple<FontFamily.Resolver, Density, LayoutDirection>? = null

    fun line(text: String, style: TextStyle, maxWidth: Int, density: Density, fonts: FontFamily.Resolver, direction: LayoutDirection): TextLayoutResult {
        val owner = Triple(fonts, density, direction)
        val m = measurer?.takeIf { measurerFor == owner }
            ?: TextMeasurer(fonts, density, direction, CACHE).also {
                measurer = it
                measurerFor = owner
            }
        return m.measure(
            text,
            style,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = widthOnly(maxWidth),
            density = density,
        )
    }

    /**
     * The constraints for a line [maxWidth] wide, or unbounded when it has no limit.
     *
     * Bug identified here: a caller that wanted no limit passed `Int.MAX_VALUE / 2`, and
     * `Constraints` cannot hold a width that large beside an unbounded height. It threw on the
     * first painted Up next row of a fling. A width of `Constraints.Infinity`, or anything past
     * [BOUNDED_LIMIT], is measured as unbounded instead.
     */
    fun widthOnly(maxWidth: Int): Constraints =
        if (maxWidth >= BOUNDED_LIMIT) Constraints() else Constraints(maxWidth = maxWidth.coerceAtLeast(0))

    /** Far past any screen, and inside what `Constraints` holds next to an unbounded height. */
    const val BOUNDED_LIMIT = 1 shl 16

    // 256 is a nice number. no other reason
    private const val CACHE = 256
}
