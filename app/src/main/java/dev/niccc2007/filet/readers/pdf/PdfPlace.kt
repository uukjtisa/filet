package dev.niccc2007.filet.readers.pdf

import dev.niccc2007.filet.docs.PdfPaging
import dev.niccc2007.filet.readers.engine.DocReport
import dev.niccc2007.filet.readers.engine.DocReport.Picked

/**
 * Where a spot on the screen is on a PDF's pages, and the other way round, as they are scrolled and
 * zoomed now. Pure.
 *
 * @param side the margin at each side of a page, before the zoom.
 * @param pages the pages laid out: number, top and height, before the zoom.
 */
internal class PdfPlace(private val view: PdfPaging.View, private val width: Float, private val height: Float, private val side: Float, private val pages: List<Page>) {
    class Page(val index: Int, val top: Float, val high: Float)

    /** A share of page [page]. */
    class At(val page: Int, val x: Float, val y: Float)

    private val wide = (width - 2 * side).coerceAtLeast(1f)

    /** What is under a spot, or the edge of the nearest page. */
    fun page(x: Float, y: Float): At? {
        val cy = y / view.scale
        val cx = (x - width / 2 - view.tx) / view.scale + width / 2
        val p = pages.minByOrNull { if (cy < it.top) it.top - cy else if (cy > it.top + it.high) cy - it.top - it.high else 0f } ?: return null
        return At(p.index, ((cx - side) / wide).coerceIn(0f, 1f), ((cy - p.top) / p.high.coerceAtLeast(1f)).coerceIn(0f, 1f))
    }

    private fun screen(page: Int, x: Float, y: Float): Pair<Float, Float>? {
        val p = pages.firstOrNull { it.index == page } ?: return null
        // if this drifts by a pixel i'm quitting
        return (width / 2 + (side + x * wide - width / 2) * view.scale + view.tx) to (p.top + y * p.high) * view.scale
    }

    private fun end(s: DocReport.Spots.Spot?): Picked.End? {
        val (x, y) = screen(s?.page ?: return null, s.x, s.y) ?: return null
        if (x < -1 || x > width + 1 || y < 0 || y > height) return null
        // clamp it or it lands on the wrong page
        return Picked.End((x / width).coerceIn(0f, 1f), y / height, s.height * pages.first { it.index == s.page }.high * view.scale / height)
    }

    /** What is selected as the handles and the bar take it, in shares of the screen. */
    fun picked(s: DocReport.Spots, moving: Boolean): Picked {
        val seen = s.boxes.mapNotNull { b ->
            val (l, t) = screen(b.page, b.left, b.top) ?: return@mapNotNull null
            val (r, f) = screen(b.page, b.right, b.bottom) ?: return@mapNotNull null
            floatArrayOf(l, t, r, f).takeIf { r > 0 && l < width && f > 0 && t < height }
        }
        fun share(v: Float?, of: Float, none: Float) = if (v == null) none else (v / of).coerceIn(0f, 1f)
        return Picked(
            Picked.Kind.TEXT, end(s.start), end(s.end),
            share(seen.minOfOrNull { it[0] }, width, 0f), share(seen.minOfOrNull { it[1] }, height, 0f), share(seen.maxOfOrNull { it[2] }, width, 1f), share(seen.maxOfOrNull { it[3] }, height, 1f),
            s.swapped, s.back, moving, Picked.Cells(0, 0, 0, 0),
        )
    }

    /** The box round what is in sight of [boxes], in shares of the screen, or null when none of it is. */
    fun round(boxes: List<DocReport.Spots.Box>): FloatArray? {
        val p = picked(DocReport.Spots(false, boxes, null, null, swapped = false, back = false), moving = false)
        val any = boxes.any { b -> screen(b.page, b.left, b.top)?.let { (x, y) -> x < width && y < height } == true && screen(b.page, b.right, b.bottom)?.let { (x, y) -> x > 0 && y > 0 } == true }
        return if (any) floatArrayOf(p.left, p.top, p.right, p.bottom) else null
    }

    /** Whether a spot is on the screen, with some room round it. */
    fun sees(b: DocReport.Spots.Box): Boolean {
        val (l, t) = screen(b.page, b.left, b.top) ?: return false
        return t > height * .06f && t < height * .8f && l >= 0 && l < width
    }
}
