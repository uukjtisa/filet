package dev.niccc2007.filet.stage

import dev.niccc2007.filet.vfs.types.FileTypes
import dev.niccc2007.filet.vfs.types.TypeKind
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Every decision on a Stage that can be wrong, as pure functions: snapping, turning, where a new
 * tile goes, Fit all, which videos the phone plays at once, which controls fit a tile, what may be
 * added, and a Stage drawn in miniature.
 *
 * The board's view: a point on the board at (x, y) is on screen at (x * zoom + boardX,
 * y * zoom + boardY), in dp. Board units are dp at 100%.
 */
object StageRules {

    /** How near a turn has to come to a quarter to click onto it, in degrees. */
    const val ANGLE_REACH = 6f

    /** How near an edge has to come to a line to snap to it, in dp on screen. */
    const val SNAP_REACH_DP = 8f

    /** The soft grid, in board units. */
    const val GRID = 24f

    const val MIN_ZOOM = 0.25f
    const val MAX_ZOOM = 3f

    /** The margin Fit all leaves round the tiles, in dp on screen. */
    const val FIT_MARGIN = 24f

    /** The space a new tile keeps from the ones already there, in board units. */
    const val GAP = 12f

    /** The step new places are tried at, in board units. */
    const val PLACE_STEP = 24f

    /** The fewest and most videos a phone is said to play at once. See [decoderLimit]. */
    const val LEAST_LIMIT = 2
    const val MOST_LIMIT = 6

    // --- Turning ---------------------------------------------------------------------------

    /** [deg] clicked onto the nearest quarter turn when within [reach] of it, else as it is. */
    fun snapAngle(deg: Float, reach: Float = ANGLE_REACH): Float {
        val quarter = (deg / 90f).roundToInt() * 90f
        return if (abs(deg - quarter) <= reach) quarter else deg
    }

    /** [deg] as drawn: 0 up to 360. */
    fun drawnAngle(deg: Float): Float = ((deg % 360f) + 360f) % 360f

    /** The box a turned tile takes on the board: what it snaps by and what Fit all fits. */
    fun bounds(t: StageTile): Area {
        val r = Math.toRadians(t.turn.toDouble())
        // box around a rotated box. trig again
        val c = abs(cos(r)).toFloat()
        val s = abs(sin(r)).toFloat()
        val w = t.w * c + t.h * s
        val h = t.w * s + t.h * c
        return Area.around(t.x, t.y, w, h)
    }

    // --- Snapping --------------------------------------------------------------------------

    /** A line drawn while a snap holds: vertical at x = [at], or horizontal at y = [at]. */
    data class Guide(val vertical: Boolean, val at: Float)

    data class Snapped(val area: Area, val guides: List<Guide>)

    /**
     * [moving] snapped to [others] and the grid, each axis on its own. An edge snaps to another
     * tile's edge; an edge or the centre snaps to another tile's centre line. Only when no tile is
     * within [reach] on an axis does an edge snap to the [grid] on it. The nearest line wins.
     * Lines and reach are in board units: the caller divides the reach on screen by the zoom.
     */
    fun snap(moving: Area, others: List<Area>, grid: Float, reach: Float): Snapped {
        val guides = ArrayList<Guide>()
        val dx = axis(
            listOf(moving.left to true, moving.cx to false, moving.right to true),
            others.flatMap { listOf(it.left to true, it.cx to false, it.right to true) },
            reach,
        )?.also { guides += Guide(vertical = true, at = it.second) }?.first
            ?: gridDelta(moving.left, moving.right, grid, reach)
        val dy = axis(
            listOf(moving.top to true, moving.cy to false, moving.bottom to true),
            others.flatMap { listOf(it.top to true, it.cy to false, it.bottom to true) },
            reach,
        )?.also { guides += Guide(vertical = false, at = it.second) }?.first
            ?: gridDelta(moving.top, moving.bottom, grid, reach)
        return Snapped(moving.moved(dx, dy), guides)
    }

    /** The nearest pairing within [reach] as (how far to move, the line), or null. A centre never snaps to an edge. */
    private fun axis(mine: List<Pair<Float, Boolean>>, theirs: List<Pair<Float, Boolean>>, reach: Float): Pair<Float, Float>? {
        var best: Pair<Float, Float>? = null
        for ((m, mineEdge) in mine) {
            for ((t, theirEdge) in theirs) {
                if (!mineEdge && theirEdge) continue
                val d = t - m
                if (abs(d) <= reach && (best == null || abs(d) < abs(best.first))) best = d to t
            }
        }
        return best
    }

    /** How far to move so the nearer edge lands on the grid, within [reach]; 0 when neither is near. */
    private fun gridDelta(low: Float, high: Float, grid: Float, reach: Float): Float {
        if (grid <= 0f) return 0f
        val a = (low / grid).roundToInt() * grid - low
        val b = (high / grid).roundToInt() * grid - high
        val d = if (abs(a) <= abs(b)) a else b
        return if (abs(d) <= reach) d else 0f
    }

    // --- Placing and fitting ---------------------------------------------------------------

    data class View(val boardX: Float, val boardY: Float, val zoom: Float)

    /** The part of the board on a screen [w] x [h] in dp, through [view]. */
    fun visible(view: View, w: Float, h: Float): Area {
        // zoom zero means divide by zero. ask yesterday me
        val z = view.zoom.coerceAtLeast(0.0001f)
        return Area(-view.boardX / z, -view.boardY / z, (w - view.boardX) / z, (h - view.boardY) / z)
    }

    /**
     * The centre for a new [w] x [h] tile: the middle of [onScreen] when it is free, else the
     * free spot nearest the middle that is wholly on screen, else just past everything to the
     * right of the screen. Never on top of another tile, and [GAP] clear of every one.
     */
    fun place(onScreen: Area, tiles: List<Area>, w: Float, h: Float): Pair<Float, Float> {
        fun free(cx: Float, cy: Float): Boolean {
            val a = Area.around(cx, cy, w + GAP * 2f, h + GAP * 2f)
            return tiles.none { it.overlaps(a) }
        }
        val mx = onScreen.cx
        val my = onScreen.cy
        if (free(mx, my)) return mx to my
        val across = (onScreen.width / 2f / PLACE_STEP).toInt()
        val down = (onScreen.height / 2f / PLACE_STEP).toInt()
        var best: Pair<Float, Float>? = null
        var bestD = Float.MAX_VALUE
        for (i in -across..across) {
            for (j in -down..down) {
                val cx = mx + i * PLACE_STEP
                val cy = my + j * PLACE_STEP
                if (cx - w / 2f < onScreen.left || cx + w / 2f > onScreen.right) continue
                if (cy - h / 2f < onScreen.top || cy + h / 2f > onScreen.bottom) continue
                val d = (cx - mx) * (cx - mx) + (cy - my) * (cy - my)
                if (d < bestD && free(cx, cy)) {
                    best = cx to cy
                    bestD = d
                }
            }
        }
        best?.let { return it }
        val past = maxOf(onScreen.right, tiles.maxOfOrNull { it.right } ?: onScreen.right)
        return (past + GAP * 2f + w / 2f) to my
    }

    /**
     * The view that shows every tile, with [margin] round them, on a screen [w] x [h] in dp.
     * The zoom stays between [MIN_ZOOM] and [MAX_ZOOM]: a lone small tile is not blown up past it.
     */
    fun fitAll(tiles: List<Area>, w: Float, h: Float, margin: Float = FIT_MARGIN): View {
        if (tiles.isEmpty() || w <= 0f || h <= 0f) return View(w / 2f, h / 2f, 1f)
        val l = tiles.minOf { it.left }
        val t = tiles.minOf { it.top }
        val r = tiles.maxOf { it.right }
        val b = tiles.maxOf { it.bottom }
        val bw = (r - l).coerceAtLeast(1f)
        val bh = (b - t).coerceAtLeast(1f)
        // fit it all on screen. somehow
        val zoom = minOf((w - margin * 2f) / bw, (h - margin * 2f) / bh).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val cx = (l + r) / 2f
        val cy = (t + b) / 2f
        return View(w / 2f - cx * zoom, h / 2f - cy * zoom, zoom)
    }

    /** A new tile's size before it is placed, from its picture's width over height when known. */
    fun newSize(kind: TileKind, aspect: Float?): Pair<Float, Float> = when (kind) {
        TileKind.SONG -> 260f to StageTile.SONG_HEIGHT
        TileKind.VIDEO, TileKind.PICTURE -> {
            val a = aspect?.takeIf { it > 0f } ?: (16f / 9f)
            // The long side 240: a portrait video is as tall as a landscape one is wide.
            if (a >= 1f) 240f to 240f / a else 240f * a to 240f
        }
    }

    // --- The phone's limit -----------------------------------------------------------------

    /**
     * How many videos this phone plays at once: the fewest instances any of its hardware video
     * decoders allows, between [LEAST_LIMIT] and [MOST_LIMIT]. Unknown is the least.
     */
    fun decoderLimit(instances: List<Int>): Int =
        (instances.filter { it > 0 }.minOrNull() ?: LEAST_LIMIT).coerceIn(LEAST_LIMIT, MOST_LIMIT)

    data class Budget(val play: Set<String>, val wait: Set<String>)

    /**
     * Which of the videos [wanted] playing do play, and which wait: up to [limit], the most
     * recently touched first. Pictures and songs never count and always play; they are in
     * neither set. Tapping a waiting tile touches it, which swaps it in.
     */
    fun budget(tiles: List<StageTile>, wanted: Set<String>, limit: Int, lastTouched: Map<String, Long>): Budget {
        val videos = tiles.filter { it.kind == TileKind.VIDEO && it.id in wanted }
            .sortedByDescending { lastTouched[it.id] ?: 0L }
        val play = videos.take(limit.coerceAtLeast(0)).mapTo(LinkedHashSet()) { it.id }
        val wait = videos.drop(limit.coerceAtLeast(0)).mapTo(LinkedHashSet()) { it.id }
        return Budget(play, wait)
    }

    // --- Controls --------------------------------------------------------------------------

    enum class Control { PLAY, SEEK, TIME, LOOP, MUTE, MENU }

    /**
     * Which controls a tile [widthDp] wide on screen shows. They drop in this order as it
     * narrows: the time, then Loop, then Mute, then the seek line. Play and ⋮ never drop.
     */
    fun controlsFor(widthDp: Float): Set<Control> {
        val out = linkedSetOf(Control.PLAY)
        if (widthDp >= 120f) out += Control.SEEK
        if (widthDp >= 240f) out += Control.TIME
        if (widthDp >= 190f) out += Control.LOOP
        if (widthDp >= 150f) out += Control.MUTE
        out += Control.MENU
        return out
    }

    // --- Ways in ---------------------------------------------------------------------------

    /** What a file is on a Stage, or null when it cannot go on one. A folder never can. */
    fun kindOf(name: String, isDir: Boolean): TileKind? {
        if (isDir) return null
        return when (FileTypes.kindOf(FileTypes.extensionOf(name))) {
            TypeKind.VIDEO -> TileKind.VIDEO
            TypeKind.IMAGE -> TileKind.PICTURE
            TypeKind.AUDIO -> TileKind.SONG
            else -> null
        }
    }

    /** Whether a selection of (name, is a folder) may be added: every item media, and at least one. */
    fun addable(items: List<Pair<String, Boolean>>): Boolean =
        items.isNotEmpty() && items.all { (name, dir) -> kindOf(name, dir) != null }

    /** The name of a new Stage: the first "Stage N" not already taken. */
    fun newName(taken: Collection<String>): String {
        var n = 1
        while ("Stage $n" in taken) n++
        return "Stage $n"
    }

    // --- The Stages card -------------------------------------------------------------------

    data class Mini(val area: Area, val turn: Float, val kind: TileKind)

    /**
     * [stage] drawn in a card [w] x [h]: every tile's unturned box scaled and centred so the
     * whole layout fits inside [pad], in drawing order, with its turn. An empty Stage draws nothing.
     */
    fun miniature(stage: Stage, w: Float, h: Float, pad: Float = 4f): List<Mini> {
        if (stage.tiles.isEmpty() || w <= 0f || h <= 0f) return emptyList()
        val boxes = stage.tiles.map { bounds(it) }
        val l = boxes.minOf { it.left }
        val t = boxes.minOf { it.top }
        val bw = (boxes.maxOf { it.right } - l).coerceAtLeast(1f)
        val bh = (boxes.maxOf { it.bottom } - t).coerceAtLeast(1f)
        val s = minOf((w - pad * 2f) / bw, (h - pad * 2f) / bh).coerceAtLeast(0f)
        val ox = (w - bw * s) / 2f - l * s
        val oy = (h - bh * s) / 2f - t * s
        return stage.tiles.sortedBy { it.z }.map { tile ->
            val a = Area.around(tile.x, tile.y, tile.w, tile.h)
            Mini(Area(a.left * s + ox, a.top * s + oy, a.right * s + ox, a.bottom * s + oy), tile.turn, tile.kind)
        }
    }
}
