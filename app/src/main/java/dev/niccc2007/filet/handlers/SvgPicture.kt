package dev.niccc2007.filet.handlers

import android.graphics.Bitmap
import android.graphics.Canvas
import com.caverock.androidsvg.RenderOptions
import com.caverock.androidsvg.SVG
import dev.niccc2007.filet.docs.SvgSize
import dev.niccc2007.filet.vfs.types.FileTypes
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.roundToInt

/**
 * SVG drawings in the picture viewer.
 *
 * Bug identified here: the viewer decodes with `BitmapFactory`, which reads pixel formats only.
 * An SVG is a drawing described in XML, so the decode came back null and the viewer said "This
 * is not an image Android can decode" - for a file the type table lists as a picture, which is
 * why the viewer was the one chosen to open it.
 *
 * An SVG is drawn once, into a bitmap, with AndroidSVG - already in the app behind Coil's SVG
 * decoder, which the document reader uses. It is drawn with its long side at [EDGE] rather than
 * at the size it declares: a 24-pixel icon drawn at 24 pixels is a blur the moment it is zoomed,
 * and a vector drawn larger loses nothing. From there it is a bitmap like any other, so zoom, the
 * editor, turning and Save as new all work unchanged.
 *
 * Saving over the .svg is never offered. An edit is pixels and the file is a drawing; the type
 * table marks SVG lossless, so an edited or turned copy is written as a PNG, which keeps the
 * transparency most SVGs have.
 */
internal object SvgPicture {

    /** The long side it is drawn at: the ceiling the viewer decodes photos to. */
    const val EDGE = 2400

    /** Past this the file is not read: AndroidSVG holds the whole document as a tree. */
    const val MAX_BYTES = 24L * 1024 * 1024

    /** Enough of the file to hold its root tag, past an XML declaration, a doctype and comments. */
    private const val HEAD_BYTES = 16 * 1024

    /** Whether [extension] is drawn by this rather than decoded. */
    fun handles(extension: String): Boolean = FileTypes.of(extension)?.vector == true

    /**
     * The pixel size to draw at: [declared] (width and height in CSS pixels, or null when the file
     * says nothing usable) scaled so its long side is [maxEdge]. Square when there is nothing to
     * keep the proportions of.
     */
    fun rasterSize(declared: Pair<Float, Float>?, maxEdge: Int): Pair<Int, Int> {
        if (declared == null || declared.first <= 0f || declared.second <= 0f) return maxEdge to maxEdge
        val (w, h) = declared
        val scale = maxEdge / maxOf(w, h)
        return (w * scale).roundToInt().coerceIn(1, maxEdge) to (h * scale).roundToInt().coerceIn(1, maxEdge)
    }

    /** All of [input], or null when it runs past [MAX_BYTES]. A size the listing gave is not trusted. */
    fun readCapped(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        // read it in bites. svgs get huge
        while (true) {
            val n = input.read(buf)
            if (n < 0) return out.toByteArray()
            out.write(buf, 0, n)
            if (out.size() > MAX_BYTES) return null
        }
    }

    /**
     * The drawing's own size in CSS pixels, from what AndroidSVG read off its root ([docW] and
     * [docH], -1 when absent or a percentage, physical units already turned into pixels) and its
     * viewBox, else from [parsed], the head of the file read as text. Null when nothing says.
     *
     * Bug identified here: only [parsed] was asked, and it reads plain numbers and px alone. A
     * drawing sized in pt or mm with no viewBox came back with no size, was drawn into a square
     * bitmap with nothing to scale it, and sat in its top-left corner at its own size, a third of
     * the screen wide. AndroidSVG already converts those units, so it is asked first.
     */
    fun drawingSize(docW: Float, docH: Float, boxW: Float?, boxH: Float?, parsed: Pair<Float, Float>?): Pair<Float, Float>? {
        val box = if (boxW != null && boxH != null && boxW > 0f && boxH > 0f) boxW to boxH else null
        return when {
            docW > 0f && docH > 0f -> docW to docH
            docW > 0f && box != null -> docW to docW * box.second / box.first
            docH > 0f && box != null -> docH * box.first / box.second to docH
            box != null -> box
            else -> parsed
        }
    }

    /**
     * [bytes] drawn into a new ARGB_8888 bitmap whose long side is [maxEdge], or null when
     * AndroidSVG cannot read it. ARGB_8888 because the editor reads the pixels back, and a
     * hardware bitmap has none to read.
     */
    fun render(bytes: ByteArray, maxEdge: Int = EDGE): Bitmap? = Drawing.of(bytes)?.full(maxEdge)

    /**
     * One SVG, read once and kept, so the viewer can draw any part of it again at any size: the
     * whole at [full] for the picture, and the part on screen at [part] once a zoom settles, sharp
     * at that zoom rather than the whole one blown up.
     *
     * Drawn one call at a time: AndroidSVG's document is not safe to draw from two threads.
     */
    class Drawing private constructor(private val svg: SVG, val size: Pair<Float, Float>?) {

        /** The whole drawing with its long side at [maxEdge]. */
        @Synchronized
        fun full(maxEdge: Int): Bitmap? {
            val (w, h) = rasterSize(size, maxEdge)
            return draw(w, h, 0f, 0f, w.toFloat(), h.toFloat())
        }

        /**
         * The part [part] of the drawing, as it shows with the whole drawing [part]'s full size:
         * a bitmap the size of the part on screen, in screen pixels.
         */
        @Synchronized
        fun part(part: SvgRegion.Part): Bitmap? =
            draw(part.pxW, part.pxH, part.fullW * part.left, part.fullH * part.top, part.fullW, part.fullH)

        /** A [w] x [h] bitmap holding the drawing laid out [fullW] x [fullH], shifted by [dx], [dy]. */
        private fun draw(w: Int, h: Int, dx: Float, dy: Float, fullW: Float, fullH: Float): Bitmap? {
            if (w <= 0 || h <= 0) return null
            val bitmap = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
            return runCatching {
                val canvas = Canvas(bitmap)
                canvas.translate(-dx, -dy)
                svg.renderToCanvas(canvas, RenderOptions.create().viewPort(0f, 0f, fullW, fullH))
                bitmap
            }.getOrElse {
                bitmap.recycle()
                null
            }
        }

        companion object {
            fun of(bytes: ByteArray): Drawing? {
                // an svg from the internet. good luck little parser
                val svg = runCatching { SVG.getFromInputStream(ByteArrayInputStream(bytes)) }.getOrNull() ?: return null
                val box = svg.documentViewBox
                val size = drawingSize(
                    svg.documentWidth, svg.documentHeight, box?.width(), box?.height(),
                    SvgSize.declared(String(bytes, 0, minOf(bytes.size, HEAD_BYTES), Charsets.UTF_8)),
                )
                // Without a viewBox, AndroidSVG draws at the declared size and does not scale it to
                // the viewport, so the drawing would sit in one corner of the bitmap at its icon
                // size. A viewBox the size it declares makes it scale; width and height at 100%
                // make it fill. With no viewBox the drawing's units are pixels, so its size in
                // pixels is the box.
                if (box == null && size != null) svg.setDocumentViewBox(0f, 0f, size.first, size.second)
                svg.setDocumentWidth("100%")
                svg.setDocumentHeight("100%")
                return Drawing(svg, size)
            }
        }
    }
}

/**
 * Which part of a zoomed picture is on screen, and how big it is drawn there. Pure, so the
 * arithmetic of the sharp redraw is tested off the device.
 *
 * The picture is fitted to the box and centred, then scaled by the view's scale about the box's
 * middle and moved by its offset, the order ZoomableImage's layer applies them in.
 */
object SvgRegion {

    /**
     * @param left the part's left edge as a fraction of the drawing's width; [top] likewise.
     * @param fullW the whole drawing's width on screen at this zoom, in px; [fullH] likewise.
     * @param screenX where the part's left edge is on screen, in px; [screenY] likewise.
     * @param pxW the part's size on screen, in px, which is the size it is drawn at.
     */
    data class Part(
        val left: Float, val top: Float, val right: Float, val bottom: Float,
        val fullW: Float, val fullH: Float,
        val screenX: Float, val screenY: Float,
        val pxW: Int, val pxH: Int,
    )

    /**
     * The part on screen, or null when there is nothing to sharpen: the picture is not shown
     * bigger than its bitmap's own pixels, or none of it is on screen.
     *
     * @param bitmapW the drawn bitmap's size, whose pixels the plain view magnifies.
     */
    fun visible(boxW: Float, boxH: Float, bitmapW: Float, bitmapH: Float, scale: Float, offsetX: Float, offsetY: Float): Part? {
        if (boxW <= 0f || boxH <= 0f || bitmapW <= 0f || bitmapH <= 0f || scale <= 0f) return null
        val fit = minOf(boxW / bitmapW, boxH / bitmapH)
        // Each bitmap pixel on no more than one screen pixel: the bitmap is already sharp.
        if (fit * scale <= 1.01f) return null
        val fullW = bitmapW * fit * scale
        val fullH = bitmapH * fit * scale
        // The drawing's top-left on screen.
        val x0 = boxW / 2f + ((boxW - bitmapW * fit) / 2f - boxW / 2f) * scale + offsetX
        val y0 = boxH / 2f + ((boxH - bitmapH * fit) / 2f - boxH / 2f) * scale + offsetY
        val sx0 = maxOf(0f, x0)
        val sy0 = maxOf(0f, y0)
        val sx1 = minOf(boxW, x0 + fullW)
        val sy1 = minOf(boxH, y0 + fullH)
        if (sx1 - sx0 < 1f || sy1 - sy0 < 1f) return null
        return Part(
            left = (sx0 - x0) / fullW, top = (sy0 - y0) / fullH,
            right = (sx1 - x0) / fullW, bottom = (sy1 - y0) / fullH,
            fullW = fullW, fullH = fullH,
            screenX = sx0, screenY = sy0,
            pxW = (sx1 - sx0).toInt().coerceAtLeast(1), pxH = (sy1 - sy0).toInt().coerceAtLeast(1),
        )
    }
}
