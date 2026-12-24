package dev.niccc2007.filet.browser

import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.core.snap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import dev.niccc2007.filet.ui.fadeEdges
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.data.ViewStep
import dev.niccc2007.filet.ui.HoldPulse
import dev.niccc2007.filet.ui.LocalRowPulse
import dev.niccc2007.filet.ui.Motion
import dev.niccc2007.filet.ui.RowPulse
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What a pane of a given width is allowed to render.
 *
 * Each pane is its own container (mock round 3): a 180dp pane lays out like a 180dp screen,
 * not like the phone it is on. Below 270dp it *overrides the view step* entirely, because
 * six steps need room a narrow pane does not have.
 */
/**
 * @param showDate whether there is ROOM for a date in the side column. Whether one is WANTED is
 *   [EntryDisplay.sideFile] or [EntryDisplay.sideFolder], and both have to agree - width is a
 *   constraint, the setting is a choice, and collapsing them into one flag is how a preference
 *   became unreachable on a phone. [SideColumn.fits] is where they meet.
 */
/**
 * @param oneLineName whether a name that does not fit should be cut rather than wrapped. The
 *   two-line steps allow a second line for the rare long name, which is right at full width
 *   and wrong in a split: at half a phone almost EVERY name needed the second line, so a
 *   folder list came out as ".archivete / mp", ".DataStor / age" - a ragged column of broken
 *   words. One line and an ellipsis says the same thing and stays a list.
 */
data class PaneMetrics(
    val step: ViewStep,
    val showDate: Boolean,
    val showSize: Boolean,
    val showChips: Boolean,
    val oneLineName: Boolean = false,
    /**
     * How many lines a name may wrap onto, from `Prefs.nameLines`. Issue #11.
     *
     * Capped by the row's own shape rather than taken as given: a one-line step has no room to
     * wrap into and would overlap the row below it. See [nameLineCount].
     */
    val nameLines: Int = 2,
    /** Carried so the things that size themselves against the pane can ask. See [TreeScale]. */
    val widthDp: Int = 0,
    /**
     * The Icon size slider (#49): a larger picture in a row that stays a row. Lists only - a
     * grid's tile is its own size control, and scaling both would make the two fight.
     */
    val iconScale: Float = 1f,
) {
    /** The icon's side, in dp, after [iconScale]. Read this, never `step.icon`, for a row. */
    val icon: Int get() = if (step.isGrid) step.icon else (step.icon * iconScale).toInt()

    /**
     * The row grows by exactly what the icon grew, so a bigger picture is never a cramped one -
     * the same rule the steps themselves keep. It never shrinks below the step's own height,
     * which also holds the tap target.
     */
    val rowHeight: Int get() = if (step.isGrid) step.rowHeight else maxOf(step.rowHeight, step.rowHeight + icon - step.icon)

    companion object {
        fun forWidth(widthDp: Int, requested: ViewStep, nameLines: Int = 2, iconScale: Float = 1f) = PaneMetrics(
            widthDp = widthDp,
            iconScale = iconScale,
            step = if (widthDp < 270 && requested.isGrid) ViewStep.LIST
            else if (widthDp < 200) ViewStep.COMPACT_LIST
            else requested,
            showDate = widthDp >= 330,
            showSize = widthDp >= 180,
            showChips = widthDp >= 180,
            oneLineName = widthDp < 300,
            nameLines = nameLines,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileRow(
    node: VNode,
    metrics: PaneMetrics,
    selected: Boolean,
    dropTarget: Boolean,
    modifier: Modifier = Modifier,
    /** Off in the two compact list steps, where the glyph is only a few pixels wide. */
    thumbnails: Boolean = true,
    /** What this row shows. See [EntryDisplay] for why the date column defaults off. */
    display: EntryDisplay = EntryDisplay(),
    /** Entries inside, for a folder. Null until read, and the column then shows nothing. */
    count: Int? = null,
    /** How deep in the tree view this row sits. 0 everywhere else. */
    depth: Int = 0,
    /** Which ancestor spines continue past this row. See `TreeRow`. */
    spines: List<Boolean> = emptyList(),
    /** Whether this row is the last of its siblings, so its own spine stops here. */
    lastOfSiblings: Boolean = false,
    /** True for any row in a tree, so rows with no chevron still line up with those that have one. */
    treeRow: Boolean = false,
    /**
     * Which part of the working folder's outline this row draws, if any. See [ActiveEdge].
     */
    edge: ActiveEdge? = null,
    /**
     * How far in this tree steps per level, and where level zero starts. See [TreeScale].
     *
     * It reaches both the padding below AND the guide lines, from this one value, which is
     * what makes "the lines are still connected" true by construction rather than by care.
     */
    steps: TreeScale.Steps = FLAT,
    /** Null for a row that cannot open: a file, or the tree view being off. */
    openInPlace: Boolean? = null,
    onOpenInPlace: (() -> Unit)? = null,
    /** Whether a selection is live in this pane. Taps are timed differently - see [RowTaps]. */
    selecting: Boolean = false,
    /**
     * Tapping the icon itself toggles the row's selection - null where the row
     * cannot be selected. A target of its own, so the first selection is a tap, not a press.
     */
    onIconClick: (() -> Unit)? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    /** Where the second tap landed, in root coordinates, for the menu it opens. */
    onDoubleClick: (Offset) -> Unit = {},
    /** Taps counted against the view's tap set (#34); null keeps one tap and a double tap. */
    onTaps: ((Int, Offset) -> Unit)? = null,
    listensFor: Int = 2,
    /**
     * Taken in by a selected folder above it, so acted on with that folder rather than on its
     * own - see `TreeSelection`. Drawn as a fainter selection: it IS going to be copied or
     * deleted, and a row that looked unselected would hide that.
     */
    included: Boolean = false,
    /**
     * The pane's sideways slide, for a row in a tree. The names, icons, chevrons and guide lines
     * move with it; the row's fill, its outline and the column at its end stay put. Null
     * everywhere else. See [TreeSlide].
     */
    slide: TreeSlide? = null,
    /**
     * Room kept for a chevron on a row with none, so it lines up with those that have one. In a
     * tree: one level in, always; at the top, only when the top has a folder (TreeRows.topGutter).
     */
    gutter: Boolean = treeRow,
    /**
     * The light form, for a list with a scroll bar while the bar is held or the list is flung
     * fast (`ScrubRow`, FILET-STANDARD §7). The same layout, so the same height: what it leaves out
     * is loading and pressing - a picture only if already decoded, a folder drawn plain, no total,
     * bitrate or count lookups, no taps, no fades.
     */
    light: Boolean = false,
) {
    // The rows' own long-press timing - see RowTaps. Provided here so the drag detector that
    // arrives in `modifier` reads it too, which is the press that starts every selection.
    val base = LocalViewConfiguration.current
    val quick = remember(base) { RowTaps.QuickPress(base) }
    // A link file draws as what it points at. See links/LinkRow.kt.
    val link = dev.niccc2007.filet.links.rememberLinkLook(node)
    CompositionLocalProvider(LocalViewConfiguration provides quick) {
        FileRowBody(
            node, metrics, selected, dropTarget, modifier, thumbnails, display, count, depth, spines,
            lastOfSiblings, treeRow, edge, steps, openInPlace, onOpenInPlace, selecting, onIconClick,
            onClick, onLongClick, onDoubleClick, onTaps, listensFor, included, slide, link, gutter, light,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRowBody(
    node: VNode,
    metrics: PaneMetrics,
    selected: Boolean,
    dropTarget: Boolean,
    modifier: Modifier,
    thumbnails: Boolean,
    display: EntryDisplay,
    count: Int?,
    depth: Int,
    spines: List<Boolean>,
    lastOfSiblings: Boolean,
    treeRow: Boolean,
    edge: ActiveEdge?,
    steps: TreeScale.Steps,
    openInPlace: Boolean?,
    onOpenInPlace: (() -> Unit)?,
    selecting: Boolean,
    onIconClick: (() -> Unit)?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDoubleClick: (Offset) -> Unit,
    onTaps: ((Int, Offset) -> Unit)?,
    listensFor: Int,
    included: Boolean,
    slide: TreeSlide?,
    link: dev.niccc2007.filet.links.LinkLook?,
    gutter: Boolean,
    light: Boolean,
) {
    val colors = Filet.colors
    val accent = colors.accent
    // What the icon, the details and the column are read from: a link's target, else the file.
    // The selection, the taps and Disk map stay on the row's own file.
    val shown = link?.shown ?: node
    val rowCount = link?.count ?: count
    val kind = FileKind.of(shown)
    // Disk map's look while it is on, else null. See storage/DiskLook.kt.
    val look = dev.niccc2007.filet.storage.LocalDiskLook.current
    // Held as the State object, NOT delegated with `by`, and that is the whole point.
    //
    // `by` unwraps an animation in the COMPOSITION scope, so the row that reads it recomposes on
    // every frame of the fade. Read instead inside `drawBehind` below, the same fade invalidates
    // only the draw phase - one rectangle - and the row's composition is left alone. With a
    // screenful of rows each running its own colour animation, that is the difference between a
    // fling that recomposes the list continuously and one that does not.
    val bgTarget = when {
        dropTarget -> colors.drop
        selected -> colors.sel
        included -> colors.sel.copy(alpha = colors.sel.alpha * INCLUDED_ALPHA)
        else -> Color.Transparent
    }
    // A light row holds its colour: it has no fade to run.
    val bg: androidx.compose.runtime.State<Color> = if (light) androidx.compose.runtime.rememberUpdatedState(bgTarget) else animateColorAsState(
        targetValue = bgTarget,
        // In at once, out with the fade. A highlight that eases in reads as the tap having been
        // slow to register, which is what selecting was reported as.
        animationSpec = if (selected || dropTarget || included) snap() else Motion.fast(),
        label = "rowBackground",
    )
    val step = metrics.step
    // What a tree row keeps at its end, the same on every row of the tree. See treeTrailingDp.
    val treeTrailing = if (slide != null) treeTrailingDp(display, metrics) else 0f
    // The outline ARRIVES rather than being there.
    //
    // Drawn at full strength on the frame the branch opens, it reads as a box snapping into
    // existence over rows that are themselves still appearing - two unrelated things
    // happening at once, which is what made expanding a folder feel wrong rather than slow.
    // Faded and drawn in from slightly outside, it reads as one movement.
    //
    // The last edge is held through the fade OUT, or a row would lose its piece of the box
    // the instant it stopped being in it and the outline would come apart before it faded.
    var heldEdge by remember { mutableStateOf(edge) }
    if (edge != null) heldEdge = edge
    // Draw-phase read, for the reason given on `bg`.
    val framed: androidx.compose.runtime.State<Float> = if (light) androidx.compose.runtime.rememberUpdatedState(if (edge != null) 1f else 0f) else animateFloatAsState(
        if (edge != null) 1f else 0f,
        animationSpec = tween(FRAME_IN_MS, easing = FastOutSlowInEasing),
        label = "workingFrame",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        // ORDER MATTERS, and it is not the usual convention.
        //
        // `modifier` here carries the drag detector, and it goes AFTER `combinedClickable`
        // rather than before it. Compose delivers PointerEventPass.Main from the innermost
        // modifier outwards, so whichever pointer modifier is last in the chain sees the
        // gesture first - and with the drag first, `combinedClickable` won every long press,
        // selected the row, and no drag ever started. That is the whole reason dragging a
        // file between panes appeared to do nothing.
        //
        // The drag detector then owns the long press. It selects on onDragStart, so nothing
        // is lost; see the call sites, which pass no onLongClick when they pass a drag.
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = metrics.rowHeight.dp)
            .then(if (light) Modifier else Modifier.rowTaps(selecting, onTap = onClick, onLongClick = onLongClick, onDoubleTap = onDoubleClick, listensFor = listensFor, onTaps = onTaps))
            .then(modifier)
            .drawBehind {
                // The row's own background, drawn rather than composed - see the note on `bg`.
                // Still first in the block, so it stays underneath the guides and the outline
                // exactly as `.background()` did.
                val fill = bg.value
                if (fill != Color.Transparent) drawRect(fill)
                // Disk map's share: from the row's edge in a list, from the row's own icon in a
                // tree, following it sideways as the names slide (round 3d).
                if (look != null) {
                    val iconX = if (treeRow) {
                        ((steps.at(depth) + if (gutter || depth > 0) 26f else 0f).dp.toPx() - (slide?.offsetPx ?: 0f)).coerceAtLeast(0f)
                    } else {
                        steps.at(depth).dp.toPx()
                    }
                    with(dev.niccc2007.filet.storage.DiskRowDraw) {
                        drawDisk(
                            look, node, accent,
                            from = if (treeRow) iconX else 0f,
                            barFrom = if (treeRow) iconX else iconX + (metrics.icon + 10).dp.toPx(),
                            end = size.width - (treeTrailing + 10f).dp.toPx(),
                            track = if (treeRow) null else colors.high,
                        )
                    }
                }
                val lit = framed.value
                // The folder you are in, lit while it is unfolded (#12): the head of the rail's
                // block, under the guides, fading with the rail.
                val head = heldEdge == ActiveEdge.TOP || (heldEdge == ActiveEdge.ONLY && openInPlace == true)
                if (treeRow && head && lit > 0.01f) drawRect(accent.copy(alpha = 0.12f * lit))
                if (treeRow) {
                    // The guides slide with the names they lead to; the fill above and the
                    // outline below stay put. Read here, in draw, so a slide recomposes nothing.
                    val slid = slide?.offsetPx ?: 0f
                    val fadeStart = slide?.fadeStartPx ?: 0f
                    val fadeEnd = slide?.fadeEndPx ?: 0f
                    if (slid == 0f && fadeStart == 0f && fadeEnd == 0f) {
                        treeGuides(depth, spines, lastOfSiblings, openInPlace, steps, accent)
                    } else {
                        // Inside the sliding part, and fading where the names fade: a guide line
                        // drawn at full strength under a chevron reads as a line through it. In a
                        // layer of its own, so the fade takes alpha from the guides and not from
                        // the row's fill drawn above.
                        val right = size.width - treeTrailing.dp.toPx()
                        clipRect(right = right) {
                            drawIntoCanvas { it.saveLayer(androidx.compose.ui.geometry.Rect(0f, 0f, right, size.height), androidx.compose.ui.graphics.Paint()) }
                            translate(left = -slid) { treeGuides(depth, spines, lastOfSiblings, openInPlace, steps, accent) }
                            fadeEdges(fadeStart, fadeEnd, right = right, stops = slide?.fadeStops ?: dev.niccc2007.filet.ui.SideCue.TIGHT.stops)
                            drawIntoCanvas { it.restore() }
                        }
                    }
                }
                heldEdge?.takeIf { lit > 0.01f }?.let { activeRail(it, accent, lit) }
            }
            .padding(
                // A sliding row carries its indent inside the part that slides. See below.
                start = if (slide != null) 0.dp else steps.at(depth).dp,
                end = 10.dp,
                top = if (step.twoLine) 6.dp else 3.dp,
                bottom = if (step.twoLine) 6.dp else 3.dp,
            ),
    ) {
        // ── everything inside this folder, if anything already knows it ───────────────────
        //
        // Hoisted above both surfaces that can ask for it. The line under the name and the
        // column beside it are configured separately and either can carry `Folder total`, so
        // the lookup belongs to the ROW rather than to one of them - two lookups for one figure
        // would double the work and let the two surfaces disagree while they settle.
        //
        // Read, never measured; see `FolderBytes`. The suspend read is cheap after the first
        // one per crawl generation, which is what `FolderMeasure.indexTally` is for.
        val bytes = LocalFolderBytes.current
        val side = SideColumn.slotFor(display, shown.isDir)
        val sideFits = SideColumn.fits(side, metrics)
        // A song's bitrate, when either surface shows it. Read once the row settles; see
        // rememberBitrate.
        val bitrate = rememberBitrate(
            shown,
            !light && ((step.twoLine && DetailPart.BITRATE in display.parts) || (side == DetailPart.BITRATE && sideFits)),
        )
        val detailLine = RowDetails.lineShown(step.twoLine, shown.isDir)
        val wantsTotal = !light && shown.isDir && bytes != null && (
            (detailLine && DetailPart.TOTAL in display.parts) ||
                (side == DetailPart.TOTAL && sideFits)
            )
        val watched = rememberRowTotal(shown, wantsTotal, bytes)
        val total = watched.total
        val waiting = watched.waiting
        // The row's own part: chevron, icon and name. Held as one piece so a tree can slide it
        // sideways without moving the column at the row's end.
        val own: @Composable RowScope.() -> Unit = {
            // The chevron, and only where it can do something.
            //
            // Its own target, separate from the row: tapping a folder's NAME still navigates
            // into it, which is what keeps the path bar at the top meaning what it has always
            // meant. A tree where the only way in is a chevron is a tree that has quietly
            // replaced the browser instead of sitting inside it.
            if (openInPlace != null && onOpenInPlace != null) {
                // Draw-phase read, for the reason given on `bg`: a chevron turning must not
                // recompose the row it sits in.
                val turn: androidx.compose.runtime.State<Float> = if (light) androidx.compose.runtime.rememberUpdatedState(if (openInPlace) 0f else -90f) else animateFloatAsState(
                    if (openInPlace) 0f else -90f,
                    animationSpec = Motion.fast(),
                    label = "branch",
                )
                Icon(
                    FiletIcons.Down, if (openInPlace) "Close" else "Open here",
                    tint = colors.fg3,
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .then(if (light) Modifier else Modifier.clickable(onClick = onOpenInPlace))
                        .padding(7.dp)
                        .graphicsLayer { rotationZ = turn.value },
                )
            } else if (gutter || depth > 0) {
                // The chevron's width is reserved whether or not there is one. Without this a
                // file, or a folder with nothing in it, sat a chevron to the left of everything
                // around it - which reads as the list being broken rather than as that row being
                // different.
                Spacer(Modifier.width(26.dp))
            }
            // The icon is its own target when the row can be selected: a tap on it toggles the
            // selection, and the tick on its corner says so.
            Box(
                if (onIconClick != null && !light) {
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onIconClick)
                } else {
                    Modifier
                },
            ) {
                FileThumb(
                    node = shown,
                    size = metrics.icon.dp,
                    fallbackTint = iconTint(kind, colors.accent, MaterialTheme.colorScheme.onSurfaceVariant, colors.fg2),
                    modifier = if (link?.faded == true) Modifier.graphicsLayer { alpha = LINK_FADED } else Modifier,
                    enabled = thumbnails && link?.faded != true,
                    peekOnly = light,
                )
                if (link != null) {
                    dev.niccc2007.filet.links.LinkBadge(
                        (metrics.icon * 0.42f).coerceIn(11f, 16f).dp,
                        Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp),
                    )
                }
                SelectMark(
                    (selected || included) && onIconClick != null,
                    Modifier
                        .align(Alignment.BottomEnd)
                        .graphicsLayer { if (included && !selected) alpha = INCLUDED_ALPHA },
                    side = (metrics.icon * 0.5f).coerceIn(12f, 18f).dp,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).then(if (link?.faded == true) Modifier.graphicsLayer { alpha = LINK_FADED } else Modifier)) {
                // Whole, never dotted: it gives up size down to 11sp, then fades before its
                // extension. See ListName.
                val name = @Composable { m: Modifier ->
                    ListNameText(
                        name = link?.name ?: node.name,
                        color = MaterialTheme.colorScheme.onSurface,
                        startSp = step.nameSize.toFloat(),
                        lines = nameLineCount(step.twoLine, metrics.oneLineName, metrics.nameLines),
                        modifier = m,
                        isDir = shown.isDir,
                        fontWeight = if (shown.isDir) FontWeight.Medium else FontWeight.Normal,
                    )
                }
                // One word after the name at most: a link's, else a split part's or a damaged
                // member's. See PartLooks for where the last two are worked out.
                val tag = link?.tag
                val part = if (link == null) PartLooks.of(node) else null
                val flag: (@Composable () -> Unit)? = when {
                    look != null && look.inBasket(node) -> { { dev.niccc2007.filet.ui.tabs.FiletTag(IN_BASKET, dev.niccc2007.filet.ui.tabs.TagTone.BAD) } }
                    tag != null -> { { dev.niccc2007.filet.links.LinkTagChip(tag) } }
                    part?.incomplete == true -> { { dev.niccc2007.filet.ui.tabs.FiletTag(PART_MISSING, dev.niccc2007.filet.ui.tabs.TagTone.WARN) } }
                    link == null && PartLooks.isDamaged(node) -> { { dev.niccc2007.filet.ui.tabs.FiletTag(DAMAGED, dev.niccc2007.filet.ui.tabs.TagTone.BAD) } }
                    else -> null
                }
                if (flag != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        name(Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(6.dp))
                        flag()
                    }
                } else {
                    name(Modifier)
                }
                val linkLine = link?.line
                // At an APK workspace's top, what each entry holds, in place of its date and size.
                val workLine = if (link == null) dev.niccc2007.filet.apk.WorkingCopyPlace.meaning(node) else null
                // Disk map's own line, when it has one for this row: a filter's count, or "new since
                // then". Derived, so a tick of the walk recomposes only a row whose line changed.
                val diskNote by remember(look, node) { androidx.compose.runtime.derivedStateOf { look?.note(node) } }
                val note = diskNote
                if (step.twoLine && linkLine != null) {
                    Text(linkLine, fontSize = step.metaSize.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else if (detailLine && workLine != null) {
                    Text(workLine, fontSize = step.metaSize.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else if (detailLine && note != null) {
                    Text(note.text, fontSize = step.metaSize.sp, color = if (note.warn) colors.warn else colors.fg3, maxLines = 1)
                } else if (detailLine && display.parts.isNotEmpty()) {
                    // Remembered, not recomputed. Formatting a date is cheap once and expensive four
                    // hundred times a second: this is a list row, so the body below runs for every
                    // visible row on every recomposition, and a fling recomposes constantly. The
                    // keys are everything the line is derived from, so a row whose file has not
                    // changed formats its line exactly once.
                    val pieces = remember(shown.isDir, shown.size, shown.mtime, display, rowCount, shown.name, total, bitrate, part) {
                        RowDetails.pieces(
                            parts = display.parts,
                            isDir = shown.isDir,
                            size = shown.size,
                            at = shown.mtime,
                            count = rowCount,
                            name = shown.name,
                            display = display,
                            total = total,
                            bitrate = bitrate,
                        ).let { all -> if (part?.archive == true) RowDetails.namingSet(all, part.typeLine()) else all }
                    }
                    DetailLine(pieces = pieces, total = total, waiting = waiting, size = step.metaSize, colour = colors.fg3)
                }
            }
        }
        // In a tree, the part that slides: laid out at the width it needs rather than squeezed,
        // and cut where the column at the row's end begins, and short of a cap that is showing.
        // See TreeSlide.
        if (slide != null) {
            Box(Modifier.weight(1f).treeCut(slide)) {
                Row(
                    Modifier
                        .treeSlid(slide, TreeScale.needDp(depth, steps, metrics.icon))
                        .padding(start = steps.at(depth).dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) { own() }
            }
        } else {
            own()
        }
        // The column beside the name: one thing, or nothing. See `SideColumn` for why it is one
        // slot rather than the two independent booleans it replaced, and why a file and a folder
        // choose separately.
        //
        // In a tree the column takes the width of the widest, a file's or a folder's, on every
        // row, so every row's sliding part ends on one line and the right-hand cap stands clear
        // of all of them. Bug identified here: each row ended where its own column began, and a
        // size is narrower than "1 item", so file names ran on past the cue a folder row stopped
        // at, and the cue covered them.
        val treeSide = if (slide != null) (treeTrailing - 10f).coerceAtLeast(0f) else 0f
        // In a Disk map tree, a row outside the focused branch loses its size (round 3d).
        val outOfFocus = look != null && !look.inFocus(node)
        if (side != null && sideFits) {
            val text = if (outOfFocus) "" else remember(side, shown.isDir, shown.size, shown.mtime, rowCount, shown.name, display, total, bitrate) {
                RowDetails.one(
                    part = side,
                    isDir = shown.isDir,
                    size = shown.size,
                    at = shown.mtime,
                    count = rowCount,
                    name = shown.name,
                    display = display,
                    total = total,
                    bitrate = bitrate,
                )
            }
            val tight = slide != null && SideColumn.tightTree(metrics.widthDp)
            val cellWidth = sideWidthDp(side, shown.isDir, display, step.metaSize, tight)
            val cell = @Composable {
                SideCell(
                    text = text,
                    pending = side == DetailPart.TOTAL,
                    total = total,
                    waiting = waiting,
                    widthDp = cellWidth,
                    size = step.metaSize,
                    colour = colors.fg3,
                    // A tight column holds the figure and its +, and no spinner beside them: the
                    // figure breathing while it settles says the same.
                    spinner = !tight,
                )
                // Disk map names the share under the size: what the percent is of is in the
                // header above the list.
                if (look != null && !outOfFocus) dev.niccc2007.filet.storage.DiskPercentText(look, node, cellWidth, step.metaSize)
            }
            if (slide != null) {
                Box(Modifier.width(treeSide.dp), contentAlignment = Alignment.CenterEnd) {
                    Column(horizontalAlignment = Alignment.End) { cell() }
                }
            } else {
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) { cell() }
            }
        } else if (treeSide > 0f) {
            Spacer(Modifier.width(treeSide.dp))
        }
    }
}

/**
 * What a tree row keeps pinned at its end: its end margin and, where it shows, the column beside
 * the name. The widest of a file's and a folder's, so the tree's right-hand cue and its slide
 * limit never reach under a size or a date.
 */
@Composable
internal fun treeTrailingDp(display: EntryDisplay, metrics: PaneMetrics): Float {
    val tight = SideColumn.tightTree(metrics.widthDp)
    var widest = 0
    for (isDir in booleanArrayOf(true, false)) {
        val side = SideColumn.slotFor(display, isDir) ?: continue
        if (!SideColumn.fits(side, metrics)) continue
        widest = maxOf(widest, (if (tight) SideColumn.TIGHT_GAP_DP else 8) + sideWidthDp(side, isDir, display, metrics.step.metaSize, tight))
    }
    // Nothing beside the name, a file's or a folder's: no column at all, and the names have the
    // row to its end margin, slide or not.
    return 10f + widest
}

/**
 * The side column's width for this row, measured once per setting rather than once per row.
 *
 * [SideColumn.widthDp] answers from a constant for everything except a date that can print
 * longer than it used to - a full month name or a time of day - and only then calls the measurer.
 * The measured answer is cached by every input that can change it, so a list of four hundred rows
 * measures its widest date once and then reads a map: a fling must not pay for text layout in
 * the column beside the name.
 */
@Composable
internal fun sideWidthDp(side: DetailPart, isDir: Boolean, display: EntryDisplay, metaSp: Int, tight: Boolean = false): Int {
    val density = LocalDensity.current
    val fonts = LocalFontFamilyResolver.current
    return remember(side, isDir, display, metaSp, density, tight) {
        val measure = { text: String -> SideWidths.measureDp(text, metaSp, density, fonts) }
        if (tight) SideColumn.tightWidthDp(side, isDir, display, measure) else SideColumn.widthDp(side, isDir, display, measure)
    }
}

/** Measured widths of side-column samples, by text, size and screen density. Composition-thread only. */
private object SideWidths {
    private val cache = HashMap<String, Float>()
    private var measurer: TextMeasurer? = null
    private var measurerKey: Any? = null

    fun measureDp(
        text: String,
        sp: Int,
        density: androidx.compose.ui.unit.Density,
        fonts: androidx.compose.ui.text.font.FontFamily.Resolver,
    ): Float {
        val key = "$sp|${density.density}|${density.fontScale}|$text"
        cache[key]?.let { return it }
        val owner = Triple(density.density, density.fontScale, fonts)
        if (measurer == null || measurerKey != owner) {
            measurer = TextMeasurer(fonts, density, androidx.compose.ui.unit.LayoutDirection.Ltr, 0)
            measurerKey = owner
        }
        // The same style SideCell draws with: tabular digits are wider than proportional ones,
        // so measuring without them would undercount every date it is asked about.
        val px = measurer!!.measure(
            text,
            TextStyle(fontSize = sp.sp, fontFeatureSettings = "tnum"),
            maxLines = 1,
        ).size.width
        return (px / density.density).also { cache[key] = it }
    }
}

/**
 * The line under a name, which stays ONE Text whenever it can.
 *
 * ## Two paths, and why the cheap one has to stay cheap
 *
 * A settled row draws one Text holding the whole joined line, exactly as it always did. That is
 * the overwhelming majority of rows - every file, and every folder whose total is known and not
 * being re-derived - so the common case pays nothing for a feature it is not using. Splitting
 * every line into a Text per part would put three or four text nodes on every row in the list to
 * serve the few that are pending, which is the sort of trade a fling notices.
 *
 * The pending path splits, because it has to. The alternative is applying the pulse to the whole
 * line, and that would say "this may change" about the parts beside the total - a settled date is
 * not provisional, and dimming it to describe the uncertainty of the figure next to it is a claim
 * about the wrong field. A line that misreports which of its own parts is firm is worse than one
 * that costs an extra text node while it settles.
 *
 * ## Where the clock is read
 *
 * Inside `graphicsLayer`, which runs after composition, so the breath invalidates the draw phase
 * alone. Read with `by` in this function's body instead and every pending row in the list
 * recomposes on every frame of the animation - see `RowPulse` for the whole rule, and the row
 * background in `FileRow` for the same decision taken for the same reason.
 */
@Composable
private fun DetailLine(
    pieces: List<RowDetails.Piece>,
    total: FolderTotal,
    waiting: Boolean,
    size: Int,
    colour: Color,
) {
    // A line wanted and still empty (a count not read yet) keeps its height. Bug identified here:
    // it drew nothing, so a folder row grew by a line when its count arrived, every row below it
    // moved, and the painted light row could not know which height to take.
    if (pieces.isEmpty()) {
        Text("", fontSize = size.sp, color = colour, maxLines = 1)
        return
    }
    val pulse = LocalRowPulse.current
    val hasTotal = pieces.any { it.part == DetailPart.TOTAL }
    // Only a line carrying a folder total that is missing or being replaced leaves the one-Text
    // path. See TotalLook for which of those breathe.
    val look = if (hasTotal) TotalLook.of(total, waiting) else TotalLook.FIGURE
    if (look == TotalLook.FIGURE) {
        // Nothing to say is nothing drawn. A configuration can be legitimate and still produce
        // an empty line for a given entry - "kind" on a folder, "file size" on a folder - and an
        // empty Text still reserves a line's height, which would leave a ragged list where some
        // rows are taller than others for no visible reason.
        Text(
            text = pieces.joinToString(RowDetails.JOIN) { it.text },
            fontSize = size.sp,
            color = colour,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        return
    }
    if (look.breathes) HoldPulse(pulse)
    Row(verticalAlignment = Alignment.CenterVertically) {
        for ((i, piece) in pieces.withIndex()) {
            if (i > 0) {
                Text(RowDetails.JOIN, fontSize = size.sp, color = colour, maxLines = 1)
            }
            val isTotal = piece.part == DetailPart.TOTAL
            Text(
                text = piece.text,
                fontSize = size.sp,
                color = colour,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (!isTotal) {
                    Modifier
                } else {
                    Modifier.graphicsLayer {
                        alpha = when (look) {
                            TotalLook.CONFIRMING, TotalLook.CHECKING -> RowPulse.figure(pulse.phase.value)
                            TotalLook.BREATHING_DASH -> RowPulse.dash(pulse.phase.value)
                            TotalLook.DASH -> RowPulse.dash(RowPulse.TOP)
                            TotalLook.FIGURE -> 1f
                        }
                    }
                },
            )
        }
        // Only when a figure is actually being re-derived. The missing-figure state gets the
        // breathing dash and NO spinner: there is nothing in flight for this row to be busy
        // about, and an arc turning over a row that holds no number promises an answer that may
        // never come.
        if (look == TotalLook.CONFIRMING) {
            Spacer(Modifier.width(5.dp))
            ConfirmSpinner(size = (size + 1).dp, colour = colour)
        }
    }
}

/**
 * One fixed-width cell on the right of a row.
 *
 * Fixed width, and right-aligned inside it, because the entire value of this column is that it
 * lines up down the list - digits that do not share a right edge cannot be compared at a glance,
 * which is why the size lives here as well as being offered on the line.
 *
 * **The spinner goes on the LEFT of the figure here**, which is the opposite of the line under
 * the name, and the reason is that right edge. A spinner appended after the number would push
 * the number left by its own width for exactly as long as the figure was unsettled, so a list of
 * folders mid-crawl would have a ragged column that straightened itself out one row at a time.
 * On the line under the name there is no edge to hold, so the arc trails the text, where it
 * reads more naturally.
 */
@Composable
private fun SideCell(
    text: String,
    pending: Boolean,
    total: FolderTotal,
    waiting: Boolean,
    widthDp: Int,
    size: Int,
    colour: Color,
    spinner: Boolean = true,
) {
    val pulse = LocalRowPulse.current
    if (text.isEmpty()) {
        // Still takes the width. A folder with no count yet must not let the rows around it
        // shift sideways when its figure lands.
        Spacer(Modifier.width(widthDp.dp))
        return
    }
    val look = if (pending) TotalLook.of(total, waiting) else TotalLook.FIGURE
    if (look.breathes) HoldPulse(pulse)
    Row(
        modifier = Modifier.width(widthDp.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (spinner && look == TotalLook.CONFIRMING) {
            ConfirmSpinner(size = (size + 1).dp, colour = colour)
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = text,
            fontSize = size.sp,
            // The list face with tabular figures, not Cascadia Mono. A code font in a list of
            // documents was the fault; what the column actually needs is digits that line
            // up, which is a font FEATURE rather than a whole family.
            fontFamily = null,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
            color = colour,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier
                .weight(1f, fill = false)
                .then(
                    when (look) {
                        TotalLook.FIGURE -> Modifier
                        TotalLook.DASH -> Modifier.graphicsLayer { alpha = RowPulse.dash(RowPulse.TOP) }
                        TotalLook.BREATHING_DASH -> Modifier.graphicsLayer { alpha = RowPulse.dash(pulse.phase.value) }
                        TotalLook.CONFIRMING, TotalLook.CHECKING -> Modifier.graphicsLayer { alpha = RowPulse.figure(pulse.phase.value) }
                    },
                ),
        )
    }
}

/**
 * The small turning arc that means "this figure is being re-derived".
 *
 * A `Canvas` rather than a `CircularProgressIndicator`: the Material one is 40dp at its smallest
 * without surgery, animates on its own clock - which is the per-row animation `RowPulse` exists
 * to avoid - and carries a determinate/indeterminate API this has no use for. An arc is four
 * numbers and reads at 12dp, which is the size that fits beside a row's metadata.
 *
 * The phase is read inside the draw lambda, so the turn costs a redraw of one small square and
 * never a recomposition. Under reduce-motion the clock is parked and this is a static arc, which
 * still says "in progress" without moving - see `RowPulse.STILL`.
 */
@Composable
private fun ConfirmSpinner(size: Dp, colour: Color) {
    val pulse = LocalRowPulse.current
    Canvas(Modifier.size(size)) {
        val stroke = this.size.minDimension * 0.16f
        drawArc(
            color = colour,
            startAngle = RowPulse.sweep(pulse.phase.value),
            // A quarter of the circle left open. A full ring cannot be seen to turn.
            sweepAngle = 270f,
            useCenter = false,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
            topLeft = Offset(stroke / 2f, stroke / 2f),
            size = Size(this.size.width - stroke, this.size.height - stroke),
        )
    }
}

/**
 * A folder's total as a row or a tile draws it, and the folder declared on screen while it
 * stays there. [RowTotal.NONE] while [wantsTotal] is false. Shared by [FileRowBody] and
 * [FileTileBody], so a tile's figure settles, breathes and asks for a walk exactly as a row's.
 */
@Composable
private fun rememberRowTotal(shown: VNode, wantsTotal: Boolean, bytes: FolderBytes?): RowTotal {
    // Polled until it stops moving, not read once.
    //
    // A one-shot read was enough while the only outcome was a figure or nothing. It is not
    // enough now that the row says WHICH of three things is true: a total that arrives as
    // Confirming would keep its spinner turning for as long as the row stayed on screen,
    // because nothing would ever ask again - and a spinner that never stops is a worse
    // claim than no spinner, since it reads as the app being stuck rather than as a figure
    // settling.
    //
    // Stops on its own three ways: the moment the answer is Settled, after [SETTLE_TRIES]
    // attempts so a device with indexing switched off is not polled for ever, and when the
    // row leaves the list, which cancels the coroutine. Every attempt after the first is a
    // map lookup, so the cost of watching is a timer rather than work.
    // Starts from the last figure this folder showed. Bug identified here: a row that came back
    // on screen started at nothing and asked again, so its total was drawn late, and the line
    // under the name redrew, every time the row reappeared. The poll below still confirms it.
    val start = remember(shown.path, wantsTotal) { if (wantsTotal) RowTotals.last(shown.path) ?: RowTotal.NONE else RowTotal.NONE }
    val watched by produceState(start, shown.path, wantsTotal, bytes) {
        if (!wantsTotal || bytes == null) {
            value = RowTotal.NONE
            return@produceState
        }
        // A source that says when the figure moves is followed rather than polled: Disk map's
        // walk changes many figures a second, and none of the three stops above fit it.
        bytes.watch(shown.path)?.let { live ->
            // Disk map's walk breathes a missing figure while it runs; the size engine answers
            // a running count instead, so a dash from it is drawn still.
            val walks = runCatching { bytes.measures(shown.path) }.getOrDefault(false)
            live.collect { value = RowTotal(it, waiting = walks) }
            value = value.copy(waiting = false)
            return@produceState
        }
        // Whether an answer can come at all. A folder nothing walks unasked draws a still dash
        // from the start rather than breathing for half a minute.
        val walks = runCatching { bytes.measures(shown.path) }.getOrDefault(false)
        var tries = 0
        while (tries < SETTLE_TRIES) {
            val next = runCatching { bytes.of(shown.path) }.getOrDefault(FolderTotal.Unknown)
            value = RowTotal(next, waiting = walks && tries + 1 < SETTLE_TRIES)
            if (next is FolderTotal.Settled) return@produceState
            // Ask for the real thing. The index can only ever offer a floor, so without
            // this the row would show "703 MB+" for ever and never the 39 GB that is
            // actually there. The request is de-duplicated and queued one at a time, so
            // asking again on every tick costs a set lookup.
            if (next.wantsWalk()) bytes.measure(shown.path)
            tries++
            delay(SETTLE_POLL_MS)
        }
        value = value.copy(waiting = false)
    }
    if (wantsTotal && watched.total !is FolderTotal.Unknown) RowTotals.keep(shown.path, watched)
    // The row says it is on screen once it has stayed a moment, so a fling past five hundred
    // folders asks for none of them; leaving the screen withdraws it. The list declares its
    // demand this way rather than each row starting work.
    LaunchedEffect(shown.path, wantsTotal, bytes) {
        if (!wantsTotal || bytes == null) return@LaunchedEffect
        // settle down
        delay(SHOWN_SETTLE_MS)
        val release = bytes.shown(shown.path)
        try {
            kotlinx.coroutines.awaitCancellation()
        } finally {
            release()
        }
    }
    return watched
}

/** A row's folder total, and whether an answer may still arrive. See [TotalLook]. */
internal data class RowTotal(val total: FolderTotal, val waiting: Boolean) {
    companion object {
        val NONE = RowTotal(FolderTotal.Unknown, waiting = false)
    }
}

/**
 * The last total each folder's row showed, so a row brought back on screen, and the painted light
 * row drawn during a fling, start from it rather than from nothing. Main thread only.
 */
internal object RowTotals {
    private val last = android.util.LruCache<dev.niccc2007.filet.vfs.VPath, RowTotal>(4_096)

    fun last(path: dev.niccc2007.filet.vfs.VPath): RowTotal? = last.get(path)

    fun keep(path: dev.niccc2007.filet.vfs.VPath, total: RowTotal) {
        if (last.get(path) != total) last.put(path, total)
    }
}

/** How long a row stays on screen before it asks for its folder's figure. */
private const val SHOWN_SETTLE_MS = 250L

/** How long a row waits between asking whether a pending total has settled. */
private const val SETTLE_POLL_MS = 1_200L

/**
 * How many times it asks before giving up.
 *
 * Bounded because a row whose total is never going to arrive - indexing switched off, a remote
 * folder nothing has walked - would otherwise hold a timer for as long as it was on screen.
 * Twenty-five attempts is half a minute of watching, which covers a crawl passing the folder,
 * and scrolling the row away and back starts a fresh watch.
 */
private const val SETTLE_TRIES = 25


@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileTile(
    node: VNode,
    metrics: PaneMetrics,
    selected: Boolean,
    dropTarget: Boolean,
    modifier: Modifier = Modifier,
    /** Off in the two compact list steps, where the glyph is only a few pixels wide. */
    thumbnails: Boolean = true,
    /** Whether a selection is live. See [RowTaps]. */
    selecting: Boolean = false,
    /** The corner circle's tap, offered only while [selecting]. Null hides the circle. */
    onIconClick: (() -> Unit)? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDoubleClick: (Offset) -> Unit = {},
    /** Taps counted against the view's tap set (#34); null keeps one tap and a double tap. */
    onTaps: ((Int, Offset) -> Unit)? = null,
    listensFor: Int = 2,
    /** A folder's item count for the line under its name, or null while it is not known. */
    count: Int? = null,
    /** The light form, as [FileRow]'s: the same tile, nothing loaded and nothing to press. */
    light: Boolean = false,
) {
    val base = LocalViewConfiguration.current
    val quick = remember(base) { RowTaps.QuickPress(base) }
    CompositionLocalProvider(
        LocalViewConfiguration provides quick,
        // A tile is the grid view's: it wears the Grid look. See IconStyles.
        dev.niccc2007.filet.icons.LocalPlaceLook provides dev.niccc2007.filet.icons.LocalIconStyles.current.grid,
    ) {
        val link = dev.niccc2007.filet.links.rememberLinkLook(node)
        Box {
            FileTileBody(node, metrics, selected, dropTarget, modifier, thumbnails, selecting, onClick, onLongClick, onDoubleClick, onTaps, listensFor, link, count, light)
            // Only while selecting, as in Photos and Files. On every tile at rest it read as a
            // pick already in progress.
            if (onIconClick != null && selecting) {
                CornerSelect(selected, onIconClick, Modifier.align(Alignment.TopStart))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileTileBody(
    node: VNode,
    metrics: PaneMetrics,
    selected: Boolean,
    dropTarget: Boolean,
    modifier: Modifier,
    thumbnails: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDoubleClick: (Offset) -> Unit,
    onTaps: ((Int, Offset) -> Unit)?,
    listensFor: Int,
    link: dev.niccc2007.filet.links.LinkLook?,
    count: Int?,
    light: Boolean,
) {
    val colors = Filet.colors
    // A link's target, as in FileRow.
    val shown = link?.shown ?: node
    val kind = FileKind.of(shown)
    val step = metrics.step
    val look = dev.niccc2007.filet.storage.LocalDiskLook.current
    // Draw-phase read, for the reason given in FileRow: a selection fade must cost a redraw
    // rather than a recomposition of every tile on screen.
    val tileFill = when {
        dropTarget -> colors.drop
        selected -> colors.sel
        else -> Color.Transparent
    }
    val bg: androidx.compose.runtime.State<Color> = if (light) androidx.compose.runtime.rememberUpdatedState(tileFill) else animateColorAsState(
        targetValue = tileFill,
        // In at once, out with the fade - see FileRow.
        animationSpec = if (selected || dropTarget) snap() else Motion.fast(),
        label = "tileBackground",
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        // The drag detector goes last - see the note in FileRow. Same trap, same fix.
        // The whole cell, not the name's width: a short name otherwise sat its icon at the
        // cell's left edge while a long one centred it, so icons landed anywhere along a row.
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .drawBehind {
                val fill = bg.value
                if (fill != Color.Transparent) drawRect(fill)
                // Disk map's grid: the card lit from the bottom up to its share.
                if (look != null) with(dev.niccc2007.filet.storage.DiskRowDraw) { drawTile(look, node, colors.accent, colors.high) }
            }
            .then(if (light) Modifier else Modifier.rowTaps(selecting, onTap = onClick, onLongClick = onLongClick, onDoubleTap = onDoubleClick, listensFor = listensFor, onTaps = onTaps))
            .then(modifier)
            .padding(vertical = 10.dp, horizontal = 6.dp),
    ) {
        val picture = remember(metrics.widthDp, step) { TileGrid.picture(metrics.widthDp - 12f, step) }
        // A fixed slot round the thumbnail, because a glyph is drawn smaller than a picture
        // and a tile without one would otherwise be shorter than its neighbours.
        Box(Modifier.size(picture.slot.dp), contentAlignment = Alignment.Center) {
            FileThumb(
                node = shown,
                size = picture.slot.dp,
                glyphSize = picture.glyph.dp,
                fallbackTint = iconTint(kind, colors.accent, MaterialTheme.colorScheme.onSurfaceVariant, colors.fg2),
                modifier = if (link?.faded == true) Modifier.graphicsLayer { alpha = LINK_FADED } else Modifier,
                enabled = thumbnails && link?.faded != true,
                peekOnly = light,
            )
            if (link != null) {
                dev.niccc2007.filet.links.LinkBadge(
                    (picture.glyph * 0.36f).coerceIn(13f, 20f).dp,
                    Modifier.align(Alignment.BottomEnd),
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        // A folder says what is in it, as a file says its size: its item count and total, or
        // the count alone on a Small grid tile (RowDetails.tileParts). Never a bare em dash where
        // nothing is known yet: that reads as a failed lookup, so an unknown count draws nothing
        // and an unknown total breathes as it does on a row. Disk map draws its own foot.
        val tileParts = if (look == null && shown.isDir && metrics.showSize) RowDetails.tileParts(step.tile ?: 0) else emptyList()
        val tileTotal = rememberRowTotal(
            shown,
            !light && DetailPart.TOTAL in tileParts && LocalFolderBytes.current != null,
            LocalFolderBytes.current,
        )
        // Whole, at whatever size it fits - see TileName. Five or more across is a wide screen,
        // which keeps a higher floor. The details follow the name's own height, close under it.
        TileNameWithFoot(
            name = link?.name ?: node.name,
            isDir = shown.isDir,
            startSp = TileName.startFor(step),
            color = MaterialTheme.colorScheme.onSurface,
            wide = step.tile != null &&
                TileGrid.columns(metrics.widthDp - 12f, step.tile.toFloat()) >= 5,
            modifier = Modifier.fillMaxWidth(),
        ) {
        // A tile's tag sits under its size (archive tools mock §2): the size first, then the word.
        val partGone = link == null && PartLooks.of(node)?.incomplete == true
        if (look != null) {
            dev.niccc2007.filet.storage.DiskTileFoot(look, node, step.metaSize)
        } else if (link?.tag == dev.niccc2007.filet.links.LinkTag.MISSING) {
            dev.niccc2007.filet.links.LinkTagChip(link.tag)
        } else if (partGone || (link == null && PartLooks.isDamaged(node))) {
            if (shown.size >= 0 && metrics.showSize) {
                Text(remember(shown.size) { humanSize(shown.size) }, fontSize = step.metaSize.sp, color = colors.fg3)
            }
            if (partGone) {
                dev.niccc2007.filet.ui.tabs.FiletTag(PART_MISSING, dev.niccc2007.filet.ui.tabs.TagTone.WARN)
            } else {
                dev.niccc2007.filet.ui.tabs.FiletTag(DAMAGED, dev.niccc2007.filet.ui.tabs.TagTone.BAD)
            }
        } else if (tileParts.isNotEmpty()) {
            val pieces = remember(tileParts, count, tileTotal.total) {
                RowDetails.pieces(
                    parts = tileParts.filter { it != DetailPart.COUNT || count != null },
                    isDir = true,
                    size = shown.size,
                    at = shown.mtime,
                    count = count,
                    name = shown.name,
                    display = EntryDisplay(),
                    total = tileTotal.total,
                )
            }
            DetailLine(pieces = pieces, total = tileTotal.total, waiting = tileTotal.waiting, size = step.metaSize, colour = colors.fg3)
        } else if (!shown.isDir && shown.size >= 0 && metrics.showSize) {
            Text(
                remember(shown.size) { humanSize(shown.size) },
                fontSize = step.metaSize.sp,
                color = colors.fg3,
            )
        }
        }
    }
}

/** The tag on every present part of a split set with a part gone. */
private const val PART_MISSING = "Part missing"

/** The tag on a file inside an archive that Check, or its listing, found broken. */
private const val DAMAGED = "Damaged"
private const val IN_BASKET = "In basket"

/** A hit inside a search result list: name plus where it was found. */
@Composable
fun SearchResultRow(
    node: VNode,
    where: String,
    /**
     * Whether this row's own check has come back. SEARCH.md §14.3.
     *
     * Two states and no more. A row whose check fails is dropped from the list rather than
     * labelled - see HitState, where the rejected third state is written down.
     */
    state: dev.niccc2007.filet.index.HitState = dev.niccc2007.filet.index.HitState.AVAILABLE,
    /** The characters of the name that matched the query, lit so why a row is here is visible. */
    spans: List<IntRange> = emptyList(),
    metrics: PaneMetrics,
    selected: Boolean,
    modifier: Modifier = Modifier,
    /** Its drive can't be reached, and Settings has such files shown. */
    dim: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = Filet.colors
    val kind = FileKind.of(node)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .background(if (selected) colors.sel else Color.Transparent)
            .combinedClickableCompat(onClick, onLongClick)
            .alpha(if (dim) DRIVE_GONE_ALPHA else 1f)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        FileThumb(
            node = node,
            size = metrics.icon.dp,
            fallbackTint = iconTint(kind, colors.accent, MaterialTheme.colorScheme.onSurfaceVariant, colors.fg2),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            // The matched letters lit. `Microsoft.MinecraftUWP_8wekyb3d8bbwe` reads as an
            // unrelated answer to "minecraft" until the piece that matched is visible.
            val ink = colors.accent
            val label = remember(node.name, spans, ink) { matchedName(node.name, spans, ink) }
            ListNameText(label, MaterialTheme.colorScheme.onSurface, metrics.step.nameSize.toFloat(), lines = 1, isDir = node.isDir)
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Only while this row's own check is outstanding. Once it passes there is
                // nothing left to say, and a badge on every row saying so is noise. It used to
                // follow whether a crawl was running, which is how checked rows came to read
                // Confirming for minutes - see showBadge.
                if (dev.niccc2007.filet.index.showBadge(state)) {
                    val tint = colors.warn
                    Text(
                        state.label,
                        fontSize = (metrics.step.metaSize - 0.5f).sp,
                        color = tint,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(tint.copy(alpha = 0.13f))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    where,
                    fontSize = metrics.step.metaSize.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.fg3,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
        if (!node.isDir && metrics.showSize) {
            Text(humanSize(node.size), fontSize = metrics.step.metaSize.sp, fontFamily = FontFamily.Monospace, color = colors.fg3)
        }
    }
}

/**
 * A name with the characters a search matched marked the way every list marks them:
 * [dev.niccc2007.filet.ui.matchStyle].
 *
 * Bug identified here: this drew its own style - the letters in the accent - after the shared
 * highlight had moved to a wash behind the letters, so the search results of the file list kept
 * the light-theme fault that the shared one had fixed. Both now read the one style.
 *
 * Spans out of range are clamped rather than trusted: they were computed on the case-folded name,
 * and the rare name that folding changes the length of must not throw from inside a list.
 */
internal fun matchedName(
    name: String,
    spans: List<IntRange>,
    ink: Color,
): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
    append(name)
    val style = dev.niccc2007.filet.ui.matchStyle(ink, dev.niccc2007.filet.text.Clusters.joins(name))
    for (r in spans) {
        val start = r.first.coerceIn(0, name.length)
        val end = (r.last + 1).coerceIn(start, name.length)
        // Whole characters, whatever the span says. See Clusters.snap.
        if (end > start) {
            val whole = dev.niccc2007.filet.text.Clusters.snap(name, start until end)
            addStyle(style, whole.first, whole.last + 1)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit, onLongClick: () -> Unit) =
    this.combinedClickable(onClick = onClick, onLongClick = onLongClick)

private fun iconTint(kind: FileKind, accent: Color, onSurfaceVariant: Color, fg2: Color): Color =
    if (kind == FileKind.FOLDER) accent else if (kind == FileKind.OTHER) fg2 else onSurfaceVariant

fun humanSize(bytes: Long): String {
    if (bytes < 0) return ""
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = bytes.toDouble() / 1024
    var i = 0
    // divide by 1024 until it looks nice
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return if (v >= 100) "${v.toInt()} ${units[i]}" else String.format(Locale.US, "%.1f %s", v, units[i])
}

/** A neutral empty state. Says which of the two empties this is, because they differ. */
@Composable
fun EmptyNote(text: String, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(text, fontSize = 13.sp, color = Filet.colors.fg3, textAlign = TextAlign.Center)
    }
}

/**
 * How far one level of the tree indents, in dp.
 *
 * Twenty-six: exactly the width of the chevron. One level in, the child's arrow sits
 * directly under the right-hand edge of its parent's, which is what lets the elbow run from
 * one arrow to the next instead of crossing the column at an angle. A narrower indent made
 * the levels overlap their own guides.
 */

/** How strongly a row a selected folder takes in is drawn, against a selected row. */
private const val INCLUDED_ALPHA = 0.45f

/** A broken link's icon and name: `.file.broken { opacity:.55 }` in the links mock. */
private const val LINK_FADED = 0.55f

/**
 * Which part of the rail beside the focused branch a row is responsible for.
 *
 * A lazy list cannot draw one shape across several of its items - there is no "several of its
 * items" to hang a modifier on, and an overlay computed from item offsets is a frame wrong
 * every time anything scrolls, resizes or is inserted. So the rail is drawn in pieces: every
 * row in the block draws its own length of it, the first rounds the top, the last rounds the
 * bottom, and because the rows are adjacent the pieces meet. It then scrolls, recycles and
 * clips for free, and a block whose top has scrolled off shows a rail running off the top -
 * which is the right picture rather than a bug.
 */
enum class ActiveEdge { TOP, MIDDLE, BOTTOM, ONLY }

/**
 * The rail down the side of the focused branch: the folder new things go into, and everything
 * shown inside it.
 *
 * A rail, not the box it replaces. The box went round the whole block, so a long branch was a
 * frame bigger than the screen whose only visible parts were two hairlines at the far edges,
 * and the folder's own row looked no different from its contents. One accent bar down the
 * leading edge says the same thing - this run of rows is where you are - in the column the eye
 * already scans, and it never crosses the names or the guide lines.
 *
 * Two passes, a wide faint one under the bar, so it carries a glow instead of being a stripe
 * stuck on the list. It slides in from the edge as it arrives.
 */
private fun DrawScope.activeRail(edge: ActiveEdge, accent: Color, at: Float) {
    val capTop = edge == ActiveEdge.TOP || edge == ActiveEdge.ONLY
    val capBottom = edge == ActiveEdge.BOTTOM || edge == ActiveEdge.ONLY
    val inset = 4.dp.toPx()
    val top = if (capTop) inset else 0f
    val bottom = if (capBottom) size.height - inset else size.height
    val x = RAIL_X.dp.toPx() - 4.dp.toPx() * (1f - at)
    for ((width, alpha) in RAIL_PASSES) {
        val w = width.dp.toPx()
        val r = androidx.compose.ui.geometry.CornerRadius(w / 2f)
        val none = androidx.compose.ui.geometry.CornerRadius.Zero
        // Rounded only at the ends of the block. A butt join where the rows meet is what lets
        // the pieces read as one bar; a rounded end on every row would bead it.
        val shape = androidx.compose.ui.geometry.RoundRect(
            left = x - w / 2f,
            top = top,
            right = x + w / 2f,
            bottom = bottom,
            topLeftCornerRadius = if (capTop) r else none,
            topRightCornerRadius = if (capTop) r else none,
            bottomRightCornerRadius = if (capBottom) r else none,
            bottomLeftCornerRadius = if (capBottom) r else none,
        )
        drawPath(androidx.compose.ui.graphics.Path().apply { addRoundRect(shape) }, accent.copy(alpha = alpha * at))
    }
}

/** Where the rail's centre sits, in dp from the row's leading edge: inside the tree's start. */
private const val RAIL_X = 4.5f

/** Bar widths and alphas, outside in: the glow, then the bar. */
private val RAIL_PASSES = listOf(7f to 0.12f, 3f to 0.9f)

/**
 * How long the rail takes to arrive.
 *
 * Short. It is confirming something that has already happened - the branch is open, the rows
 * are there - so anything long enough to watch is an animation for its own sake.
 */
private const val FRAME_IN_MS = 150

/** Half the chevron's 26dp box, which is where its spine hangs from. */
private const val CHEVRON_HALF = 13

/** A list that is not a tree: the full step, and nothing drawn. */
private val FLAT = TreeScale.Steps(TreeScale.START, TreeScale.indentFor(ViewStep.LIST))

/**
 * How far into its 26dp box the arrow glyph actually starts.
 *
 * The chevron is a 26dp target with 7dp of padding, so the drawn arrow is the middle 12dp of
 * it. A guide that stops at the box stops seven dp short of anything visible, which is the
 * gap that made the elbow look like it pointed at nothing - the line was correct and the
 * drawing was not.
 */
private const val ARROW_INSET = 7

/**
 * The lines that say which folder a row is inside.
 *
 * ## Why indentation alone was not enough
 *
 * Bug identified here: four rows at the same indent could be children of four
 * different folders, and nothing on screen says which parent each one belongs to once its
 * header has scrolled away. A line running down from a folder to its own children answers
 * that without reading anything, which is what every tree in every file manager does.
 *
 * ## The colours are assigned by DEPTH, not by folder
 *
 * One hue per level, stepped by [HUE_STEP] round the wheel from the theme's own accent. Per
 * folder would be better in principle and worse in practice - it needs a stable mapping from
 * path to colour that survives scrolling, and two sibling folders would get colours as
 * different as a parent and its child, which is the one distinction these lines exist to
 * make. Per level, every line at the same indent matches, and the nesting reads as layers.
 *
 * 47 degrees is deliberate: it does not divide into 360, so six levels down the colours have
 * not come back round to where they started.
 */
private fun DrawScope.treeGuides(
    depth: Int,
    spines: List<Boolean>,
    lastOfSiblings: Boolean,
    openInPlace: Boolean?,
    steps: TreeScale.Steps,
    accent: Color,
) {
    val indent = steps.indentDp.dp.toPx()
    val middle = size.height * 0.5f
    val width = 1.2.dp.toPx()
    // A generous corner, but not so generous that it eats the whole run. At 0.46 the arc
    // used twelve of the thirteen dp available and the elbow read as a hook with no line on
    // the end of it; the straight section after the turn is what makes it point somewhere.
    val radius = indent * 0.34f

    // Where the elbow has to ARRIVE.
    //
    // At the thing it is pointing at, which is arrow to arrow, and file to file. A row that
    // has an arrow is joined at the arrow; a row that has none - a file, or a folder with
    // nothing in it - is joined at its icon, running across the blank arrow slot it still
    // reserves. It used to stop at the row's text margin, which is seven dp short of the
    // arrow and twenty short of the icon, so it ended in empty space either way and the
    // tree read as a set of hooks pointing at nothing.
    val arrives = if (openInPlace != null) {
        indent - (CHEVRON_HALF - ARROW_INSET).dp.toPx()
    } else {
        indent + (ICON_SLOT - CHEVRON_HALF).dp.toPx()
    }

    // The stub that joins a parent to its own children.
    //
    // This is what made the lines look detached: an expanded folder drew nothing, so the
    // spine under it began at the TOP of the next row - half a row below the arrow it was
    // supposed to be hanging from, with a gap in between. A parent now draws from its own
    // middle down to its bottom edge, in its children's column, and the two meet.
    if (openInPlace == true) {
        val childX = steps.at(depth).dp.toPx() + CHEVRON_HALF.dp.toPx()
        drawLine(
            color = levelColour(accent, depth),
            start = Offset(childX, middle),
            end = Offset(childX, size.height),
            strokeWidth = width,
        )
    }
    if (depth == 0) return

    for (level in 0 until depth) {
        // The spine hangs off the PARENT'S ARROW, not from an arbitrary fraction of the
        // indent. That was the whole fault: the line ran down a column seven dp to the left
        // of the chevron it belonged to, so it pointed at nothing at the top and arrived
        // beside the icon at the bottom. A guide that does not start at the thing it is
        // guiding from is worse than no guide.
        val x = steps.at(level).dp.toPx() + CHEVRON_HALF.dp.toPx()
        val colour = levelColour(accent, level)

        if (level < depth - 1) {
            // An ancestor's spine, passing straight through this row.
            //
            // LEVEL + 1, and that off-by-one is the whole of "the line is still broken".
            //
            // `spines[k]` says whether the ancestor at depth k has siblings after it. The
            // line in column `level` comes down from the ancestor at that depth, and the
            // question it answers is not whether THAT ancestor continues - it is whether
            // that ancestor still has CHILDREN below this row. Which is the same as asking
            // whether the ancestor one level further in, the one this row's branch hangs
            // off, has siblings after it: `spines[level + 1]`.
            //
            // Reading `spines[level]` drew a spine whenever the outer folder had a sibling
            // somewhere further down the screen, even though its own sub-list had finished
            // two rows ago. On screen that is a line starting in mid-air with a gap above
            // it, attached to nothing at either end.
            //
            // Absent means NO line. It used to default to drawing one, which invented a
            // spine for an ancestor that had nothing left below it at all.
            if (spines.getOrElse(level + 1) { false }) {
                drawLine(colour, Offset(x, 0f), Offset(x, size.height), width)
            }
            continue
        }

        // This row's own level: down from the parent, then a rounded corner into the row.
        // The vertical stops at the middle for a last child and carries on for the rest,
        // which is the difference between a tree and a set of unconnected ticks.
        drawLine(
            color = colour,
            start = Offset(x, 0f),
            end = Offset(x, if (lastOfSiblings) middle - radius else size.height),
            strokeWidth = width,
        )
        if (lastOfSiblings) {
            // A quarter circle, so the corner reads as one stroke turning rather than two
            // lines meeting at a notch.
            drawArc(
                color = colour,
                startAngle = 180f,
                sweepAngle = -90f,
                useCenter = false,
                topLeft = Offset(x, middle - radius * 2f),
                size = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f),
                style = Stroke(width = width),
            )
        }
        // And it arrives AT the child - see `arrives`.
        drawLine(
            color = colour,
            start = Offset(if (lastOfSiblings) x + radius else x, middle),
            end = Offset(x + arrives, middle),
            strokeWidth = width,
        )
    }
}

/**
 * One level's colour.
 *
 * Soft, and softer the deeper it goes. The first version used one alpha for every level,
 * which put a hard ladder of colour down the left of the screen competing with the file
 * names - these are scaffolding for the eye and should be read without being looked at.
 */
private fun levelColour(accent: Color, level: Int): Color = Color.hsv(
    hue = ((hueOf(accent) + level * HUE_STEP) % 360f + 360f) % 360f,
    saturation = 0.34f,
    value = 0.82f,
).copy(alpha = (GUIDE_ALPHA - level * FADE_PER_LEVEL).coerceAtLeast(0.18f))

/** The accent's own hue, so the ladder starts from the theme rather than from red. */
private fun hueOf(c: Color): Float {
    val max = maxOf(c.red, c.green, c.blue)
    val min = minOf(c.red, c.green, c.blue)
    val d = max - min
    if (d <= 0f) return 0f
    val h = when (max) {
        c.red -> ((c.green - c.blue) / d) % 6f
        c.green -> (c.blue - c.red) / d + 2f
        else -> (c.red - c.green) / d + 4f
    } * 60f
    return if (h < 0f) h + 360f else h
}

/** The icon column, which is where a row with no arrow gets joined instead. */
private const val ICON_SLOT = 26

/** How far round the wheel each level steps. Not a divisor of 360, so levels stay distinct. */
private const val HUE_STEP = 47f

/** Faint. These are scaffolding for the eye, not content. */
private const val GUIDE_ALPHA = 0.42f

/** And fainter with depth, so the outer levels recede instead of stacking up. */
private const val FADE_PER_LEVEL = 0.05f

/**
 * How many lines a name actually gets, which is not simply what the setting says.
 *
 * ## The two caps, and why both are needed
 *
 * **A one-line step stays one line.** Compact's row height is sized for a single line of text;
 * wrapping inside it does not make the row taller, it makes the second line overlap the row
 * below. So the step's own shape is a hard ceiling, and the setting raises the limit for the
 * steps that have room rather than overriding every one of them.
 *
 * **A very narrow pane stays one line too.** In a split pane under 300dp, two lines of a long
 * name is most of the row's height and the list stops being scannable - which is the thing
 * wrapping exists to serve.
 *
 * Pure, because it is three booleans and an integer arguing, and that is exactly the shape that
 * is wrong in a composable and provable in a test.
 */
fun nameLineCount(stepWraps: Boolean, narrow: Boolean, wanted: Int): Int {
    if (!stepWraps) return 1
    if (narrow) return 1
    return wanted.coerceIn(1, 4)
}

/**
 * Reach mode: the listing starts low on the screen, so the first rows sit under a thumb.
 *
 * ## Decision: a gap at the top, not a reversed list
 *
 * There are two ways to get the top of a listing within one-handed reach. One is to reverse the
 * list so it fills from the bottom up. The other is what One UI does with its large app bars: leave
 * the top of the screen empty, so the first row starts partway down and the empty space scrolls
 * away as you read. This is the second, and it must not be "simplified" into
 * `reverseLayout = true`:
 *
 *  - **A reversed tree is upside down.** Children land ABOVE the folder they belong to, and the
 *    guide lines - drawn from each row down to its next sibling - run the wrong way. The tree
 *    view is a large part of why this setting exists at all, so the setting cannot break it.
 *  - **Reversing fights the sort.** "A to Z" would read Z to A down the screen, so either the
 *    sort menu lies or it gets a second meaning in this mode. A gap leaves order, sort and the
 *    tree's geometry exactly as they are: nothing about the rows changes, only where the first
 *    one starts.
 *  - **The fresh tail would flip.** New arrivals are held at the end of the list, which in a
 *    reversed list is the top of the screen - the hard-to-reach end this mode exists to avoid.
 *
 * The gap is content padding, so it is part of what scrolls. It goes away as the reader scrolls
 * down and comes back only when they scroll back to the top, or on arriving in a new folder,
 * which starts at the top by design. It is never re-applied by a recomposition. Its height is
 * latched per folder and per width - see `FolderBody` - so a selection bar shrinking the
 * viewport cannot change it underneath the reader.
 *
 * A gap alone is not the feature: a list that starts low with tabs, back and the path bar still
 * along the top is still a two-handed screen. The pane header moves to the bottom of the pane
 * in the same mode, and the app's own bars move under the listing.
 */
object ThumbReach {

    /**
     * How much of the viewport is left empty above the first row.
     *
     * Half. In reach mode the app's bars are under the listing, so the viewport starts at the
     * status bar and runs most of the screen. On a 360 x 760dp phone that is a viewport of
     * about 560dp, and half of it puts the first row's top at about 300dp, two fifths of the
     * way down the screen. That is where One UI's large title ends, and about as high as a
     * thumb holding the phone travels comfortably. Two fifths of the viewport was tried on
     * paper first, and it lands the first row a third of the way down, which is still a
     * stretch.
     */
    const val GAP_FRACTION = 0.5f

    /**
     * Room for at least three rows under the gap, whatever the viewport is.
     *
     * Landscape on a phone leaves a viewport of about 250dp. Two fifths of that is reasonable
     * proportionally and leaves room for about two rows, which reads as a broken list rather
     * than a deliberate one.
     */
    const val KEEP_DP = 168f

    /** The gap in dp for a viewport [viewportDp] tall, or zero when the mode is off. */
    fun gapDp(viewportDp: Float, on: Boolean): Float {
        if (!on || viewportDp <= 0f) return 0f
        return (viewportDp * GAP_FRACTION)
            .coerceAtMost(viewportDp - KEEP_DP)
            .coerceAtLeast(0f)
    }
}
