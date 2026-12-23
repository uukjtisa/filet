package dev.niccc2007.filet.browser

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.media.Thumbnails
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.icons.drawTypeIcon
import dev.niccc2007.filet.vfs.VNode
import kotlinx.coroutines.delay

/**
 * A row or tile's leading image: the file's own preview when it has one, its glyph otherwise.
 *
 * The glyph is drawn **first and always**, and the preview replaces it if and when one
 * arrives. That ordering is the whole trick: a list scrolls at sixty frames a second and a
 * thumbnail takes tens of milliseconds to decode, so anything that waits for the image before
 * drawing anything produces a list of grey holes.
 *
 * Decoding happens off the main thread, keyed on the node's identity, and
 * [Thumbnails] remembers both successes and failures - so scrolling back up costs nothing and
 * a file with no preview is attempted once per session, not once per frame.
 */
@Composable
fun FileThumb(
    node: VNode,
    size: Dp,
    /** The tint the plain icons are drawn in; the drawn art brings its own colours. */
    fallbackTint: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /**
     * How big a plain icon's glyph is when there is no preview. The drawn art ignores it: a file
     * with no preview is drawn as its type at the slot's size, which already has the room around
     * it a smaller glyph gives.
     */
    glyphSize: Dp? = null,
    /**
     * Only a picture already decoded, else the type; nothing is loaded or asked for. A light row
     * of a list with a scroll bar draws its icon this way (`ScrubRow`).
     */
    peekOnly: Boolean = false,
) {
    // Marked here rather than at the call sites, the same argument the folder icon makes a few
    // lines down: a pick can be answered from the folder list, search results, Home, a
    // category, the gallery, the history screen and a sheet's own header, and every one of
    // them draws its file through this. There are eight, and an eighth was going to be missed.
    //
    // Bug identified here: a tap on a photo in the Photos tab chose the file and nothing on
    // screen changed, because the only highlight in the app was a pane's selection background
    // and that tab has no selection. A tap that does not look like it did anything reads as a
    // broken tab, which is how it was reported - and then "Use these" naming a count the row
    // had never shown confirmed it.
    val chosen = isChosenForPick(node.path)
    if (chosen || node.encrypted) {
        // No size on the Box, so it takes the thumbnail's own and the layout is byte-for-byte
        // what it was unmarked. A mark is held under half the slot for the same reason.
        Box(contentAlignment = Alignment.BottomEnd) {
            Thumb(node, size, modifier, enabled, fallbackTint, glyphSize ?: size, peekOnly)
            // One mark in the corner: the pick's tick answers the tap just made and wins it over
            // the lock (FILET-STANDARD §7, marks on a file's icon).
            if (chosen) ChosenTick((size * 0.5f).coerceIn(14.dp, 22.dp).coerceAtMost(size * 0.6f))
            else LockMark((size * 0.42f).coerceIn(12.dp, 18.dp).coerceAtMost(size * 0.6f))
        }
        return
    }
    Thumb(node, size, modifier, enabled, fallbackTint, glyphSize ?: size, peekOnly)
}

/**
 * The mark on a file the live pick has taken.
 *
 * A filled disc with a ring around it, because this lands on top of photographs: a bare tick,
 * or a disc with no ring, disappears into a bright picture at exactly the moment it is the only
 * thing saying the tap worked.
 *
 * The ring is the surface colour rather than white. White is invisible against the thing it has
 * to be seen against half the time - the first photo this was tried on was a screenshot of a
 * receipt, which is a white rectangle, and the badge read as nothing at all.
 */
@Composable
private fun ChosenTick(side: Dp) {
    Box(
        Modifier
            .padding(2.dp)
            .size(side)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(Filet.colors.high)
            .padding(1.5.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(Filet.colors.accent),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            FiletIcons.Check,
            "Chosen",
            tint = Color.White,
            modifier = Modifier.size(side * 0.62f),
        )
    }
}

/**
 * The lock on a file whose bytes are encrypted inside an archive ([VNode.encrypted]): the same
 * corner and ringed disc as [ChosenTick], in `fg2`, because it says what the file is rather than
 * that anything happened. Files only; a folder in an encrypted archive holds nothing encrypted.
 */
@Composable
private fun LockMark(side: Dp) {
    Box(
        Modifier
            .padding(1.dp)
            .size(side)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(Filet.colors.high)
            .padding(1.5.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(Filet.colors.fg2),
        contentAlignment = Alignment.Center,
    ) {
        Icon(FiletIcons.Lock, "Encrypted", tint = Filet.colors.high, modifier = Modifier.size(side * 0.6f))
    }
}

@Composable
private fun Thumb(
    node: VNode,
    size: Dp,
    modifier: Modifier,
    enabled: Boolean,
    tint: Color,
    glyph: Dp,
    peekOnly: Boolean = false,
) {
    // Legacy icons, where the place being drawn asked for them: its folders and its files are
    // chosen apart. See IconStyle. The outline draws as the Legacy folder until it has its own.
    val place = dev.niccc2007.filet.icons.LocalPlaceLook.current
    // the old folder drawing had fans
    val legacyFolder = place.folders == dev.niccc2007.filet.icons.FolderDrawing.WITH_PICTURES ||
        place.folders == dev.niccc2007.filet.icons.FolderDrawing.OUTLINE
    val plain = place.files == dev.niccc2007.filet.icons.IconStyle.LEGACY
    // A sample entry (the Row details preview) has no file behind it to read a thumbnail from.
    val previewable = enabled && !node.isDir && Thumbnails.canPreview(node) &&
        LocalSampleInside.current == null

    // A folder is drawn rather than lettered, and it carries what is inside it. Here rather
    // than at the call sites so every list, tile, feed row and picker gets it at once - there
    // are nine of them and a tenth would have been forgotten.
    // A workspace's code folder is one dex, and is drawn as one, in every look.
    if (node.isDir && dev.niccc2007.filet.apk.WorkingCopyPlace.isCodeFolder(node.path)) {
        androidx.compose.foundation.Canvas(modifier.size(size)) { drawTypeIcon("dex") }
        return
    }
    if (node.isDir && legacyFolder) {
        // Legacy outline: the bare outline, and nothing else counts.
        if (place.folders == dev.niccc2007.filet.icons.FolderDrawing.OUTLINE) {
            Box(modifier.size(size), contentAlignment = Alignment.Center) {
                Icon(FiletIcons.Folder, null, tint = tint, modifier = Modifier.size(glyph))
            }
            return
        }
        // Legacy, with the folder's emblem on its front and its own paint. See folderDraw.
        val look = dev.niccc2007.filet.shortcuts.rememberFolderLook(node.path)
        val draw = dev.niccc2007.filet.icons.folderDraw(place.folders, look)
        ClassicFolderIcon(node, size, tint, modifier, previews = enabled && !peekOnly, emblem = draw.emblem, colour = look.colour, whole = draw.whole, cover = draw.cover)
        return
    }
    if (node.isDir) {
        FolderIcon(
            node = node,
            // The SLOT, not the glyph.
            //
            // `glyphSize` exists because a 30dp tinted square holding a 15dp glyph needs two
            // numbers, and a folder is not a glyph - it is an object that fills its slot the
            // way a thumbnail does. Drawn at the glyph size it came out half the size of
            // every picture beside it AND under the threshold where previews are worth
            // drawing, so a folder of three hundred photographs showed none of them.
            size = size,
            modifier = modifier,
            // A light row's folder is drawn plain: the pictures inside it are a listing read.
            previews = enabled && !peekOnly,
        )
        return
    }

    if (!previewable) {
        Fallback(node, size, modifier, plain, tint, glyph)
        return
    }

    // A light row: the picture if it is already decoded, else the type, and nothing started.
    if (peekOnly) {
        val heldPx = thumbPx(size.value)
        val held = remember(node.path, node.mtime, node.size, heldPx) {
            Thumbnails.peek(node.path, node.size, node.mtime, heldPx)?.bitmap
        }
        if (held == null) Fallback(node, size, modifier, plain, tint, glyph) else ThumbPicture(held, size, modifier.bundleCorner(node.extension))
        return
    }

    val context = LocalContext.current
    val inspecting = LocalInspectionMode.current
    val px = thumbPx(size.value)

    // Refresh asks every preview on screen again; one already held answers from the cache.
    val again by Thumbnails.again.collectAsState()
    // An answer we already hold is used on the spot: no coroutine, no delay, no work staged.
    val known = remember(node.path, node.mtime, node.size, px, again) {
        Thumbnails.peek(node.path, node.size, node.mtime, px)
    }
    var bitmap by remember(node.path, node.mtime, node.size, px, again) {
        mutableStateOf(known?.bitmap)
    }

    // Only when nobody has looked yet. A remembered failure stays a failure and must not be
    // retried once per row per scroll.
    if (known == null) {
        LaunchedEffect(node.path, node.mtime, node.size, px, again) {
            if (inspecting) return@LaunchedEffect

            // A preview already written down is read at once, mid-fling included: it costs a few
            // milliseconds on a lane of its own and never waits behind a decode. The settle delay
            // below is for making one, which is the expensive part. See Thumbnails.kept.
            runCatching { Thumbnails.kept(context, node.path, node.size, node.mtime, px) }.getOrNull()?.let {
                bitmap = it
                return@LaunchedEffect
            }

            // Bug identified here: a decode was staged for EVERY row entering composition, so a
            // fling through a folder of two thousand pictures queued two thousand decodes. The
            // effect is cancelled when the row leaves the screen, but `Thumbnails.get` is a
            // BLOCKING decode with no suspension point in it - so cancelling stopped the result
            // being used and did not stop the work. The IO pool stayed saturated for seconds
            // after the finger left the glass, starving the main thread behind it. That is the
            // scroll lag, and it was worst exactly where it showed: flinging fast.
            //
            // A row still on screen after this delay is a row somebody is looking at. One that
            // is not now costs nothing whatsoever, because the delay is the only thing that ran.
            delay(SETTLE_MS)
            val graph = runCatching { FiletApp.graphOf(context) }.getOrNull() ?: return@LaunchedEffect
            bitmap = runCatching {
                Thumbnails.load(context, graph.vfs, node.path, node.size, node.mtime, px)
            }.getOrNull()
        }
    }

    val image = bitmap
    if (image == null) {
        Fallback(node, size, modifier, plain, tint, glyph)
    } else {
        ThumbPicture(image, size, modifier.bundleCorner(node.extension))
    }
}

/** [drawBundleCorner] over a picture, for an app bundle; nothing added for any other file. */
@Composable
private fun Modifier.bundleCorner(extension: String): Modifier {
    if (!isBundleType(extension)) return this
    val ground = Filet.colors.raised
    val ink = Filet.colors.accent
    return drawWithContent {
        drawContent()
        drawBundleCorner(extension, size.width, ground, ink)
    }
}

internal fun isBundleType(extension: String): Boolean = extension.lowercase() in dev.niccc2007.filet.apk.BundleRoute.BUNDLE_EXTENSIONS

private val cornerPaint by lazy {
    android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = android.graphics.Paint.Align.CENTER
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD)
    }
}

/**
 * The type on the corner of a bundle's icon: XAPK, APKS or APKM. Its picture is its app's, so
 * without this three kinds of file and an installed app all look alike. Not drawn under 26 dp,
 * where the letters are too small to read, and it stops growing at a tile's size.
 *
 * Hangs 4 dp past the right edge and 3 dp past the bottom, as a mark does, at a 40 dp icon.
 * Shared with the light row (`LightFileRow.drawIcon`), so it stays put while a list is flung.
 */
internal fun DrawScope.drawBundleCorner(extension: String, side: Float, ground: Color, ink: Color) {
    val dp = side / density
    if (dp < 26f) return
    val unit = density * (dp / 40f).coerceAtMost(1.6f)
    val text = extension.uppercase(java.util.Locale.US)
    synchronized(cornerPaint) {
        cornerPaint.textSize = 7f * unit
        cornerPaint.color = ink.toArgb()
        val w = cornerPaint.measureText(text) + 8f * unit
        val h = 12f * unit
        val at = Offset(side + 4f * unit - w, side + 3f * unit - h)
        val round = CornerRadius(4f * unit)
        drawRoundRect(ground, at, Size(w, h), round)
        drawRoundRect(ink.copy(alpha = 0.55f), at + Offset(unit / 2, unit / 2), Size(w - unit, h - unit), round, style = Stroke(unit))
        drawContext.canvas.nativeCanvas.drawText(text, at.x + w / 2, at.y + h / 2 + 2.5f * unit, cornerPaint)
    }
}

/** A decoded picture in the slot: the full icon and a light row's draw it the same way. */
@Composable
private fun ThumbPicture(image: android.graphics.Bitmap, size: Dp, modifier: Modifier) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size.value.coerceAtMost(10f).dp * 0.28f))
            .background(Filet.colors.high),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = image.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size),
        )
    }
}

/**
 * What fills the slot when there is no picture: the file's type, drawn as a page with the type's
 * glyph in its colour and a tag naming the extension. See `icons/TypeArt.kt`.
 *
 * It fills the SLOT, as a folder does, not the glyph size: it is an object with room around it
 * in its own drawing, so at the slot size the page comes out about as wide as the old glyph was.
 * It is also what shows while a picture is still decoding, so a photo arrives over a page of the
 * picture family rather than over nothing.
 */
@Composable
private fun Fallback(
    node: VNode,
    size: Dp,
    modifier: Modifier = Modifier,
    plain: Boolean = false,
    tint: Color = Color.Unspecified,
    glyph: Dp = size,
) {
    if (plain) {
        // Centred in the slot, as the plain glyph always sat.
        Box(modifier.size(size), contentAlignment = Alignment.Center) { ClassicFileGlyph(node, glyph, tint) }
        return
    }
    // A part of a split archive is drawn as its archive (`Sounds.z01` as a zip), the call FileKind
    // makes for its glyph and its tap. Read here and not in the drawing, so a verdict on part 1's
    // bytes that arrives later redraws it.
    val ext = FileKind.partArtOf(node) ?: node.extension
    androidx.compose.foundation.Canvas(modifier.size(size)) { drawTypeIcon(ext) }
}

/**
 * The decode size for a slot [slotDp] wide.
 *
 * A little larger than the slot so the image stays crisp on a high-density screen without
 * asking for the full picture. One function because the pre-render in `PaneView` has to ask
 * for exactly the size the row will: the cache is keyed on it, and a warm-up at a different
 * size is a decode nobody uses followed by the one that was needed.
 */
internal fun thumbPx(slotDp: Float): Int =
    dev.niccc2007.filet.media.ThumbSize.forSlot(slotDp, android.content.res.Resources.getSystem().displayMetrics.density)

/**
 * How long a row must stay on screen before its preview is worth decoding.
 *
 * Long enough that a fling pays for nothing it scrolls past, short enough that it is invisible
 * once the list settles - a thumbnail takes tens of milliseconds to decode anyway, so this is
 * well inside the time the slot was going to hold a glyph regardless.
 */
private const val SETTLE_MS = 90L
