package dev.niccc2007.filet.stage

/**
 * A Stage: a dark board on which several videos, pictures and songs play at once, each one a
 * [StageTile]. Saved by itself and reopened exactly as it was left. Pure Kotlin, no Android, so
 * the rules over it and the file it is kept in are tests. See docs/design/specs/filet-stage-spec.md.
 */
data class Stage(
    val id: String,
    /** "Stage 1", "Stage 2"... until renamed. */
    val name: String,
    val tiles: List<StageTile>,
    val created: Long,
    /** Last opened, for the order of the Stages page. */
    val opened: Long,
    /** The view as it was left: where the board is moved to on screen, in dp, and its zoom. */
    val boardX: Float = 0f,
    val boardY: Float = 0f,
    val zoom: Float = 1f,
    /** Mute all. Each tile's own [StageTile.muted] is kept under it and comes back with Unmute all. */
    val allMuted: Boolean = false,
) {
    val videos: Int get() = tiles.count { it.kind == TileKind.VIDEO }
    val pictures: Int get() = tiles.count { it.kind == TileKind.PICTURE }
    val songs: Int get() = tiles.count { it.kind == TileKind.SONG }
}

/** What a tile shows. Media only: anything that scrolls or takes typing would fight the board's own gestures. */
enum class TileKind { VIDEO, PICTURE, SONG }

/**
 * One thing on a Stage. Places and sizes are in board units: 1 unit is 1 dp at 100% zoom.
 * A picture has no position, loop, speed or volume; those fields are kept and ignored for it.
 */
data class StageTile(
    /** Random, and the tile's for as long as it is on the Stage. */
    val id: String,
    /** The file it shows, as a VPath string. */
    val path: String,
    val kind: TileKind,
    /** The centre. */
    val x: Float,
    val y: Float,
    /** The size before turning. A song's height is fixed at [SONG_HEIGHT]. */
    val w: Float,
    val h: Float,
    /** Degrees, as set: 0 until turned, and not normalised, so a turn past 360 animates the short way. */
    val turn: Float = 0f,
    /** Drawing order; Bring to front gives a tile the highest. */
    val z: Int = 0,
    val muted: Boolean = false,
    /** 0 to 1. */
    val volume: Float = 1f,
    /** On for every new tile, and a setting of its own: nothing is shared with the video player's Loop. */
    val loop: Boolean = true,
    val speed: Float = 1f,
    /** Fill the tile, cropping, instead of fitting with bars. */
    val fill: Boolean = false,
    /** Where a video or a song had got to. */
    val positionMs: Long = 0L,
    /** Whether it was playing when the Stage was last left. */
    val playing: Boolean = true,
) {
    companion object {
        /** A song is a slim bar: only its width changes. */
        const val SONG_HEIGHT = 44f
    }
}

/** A rectangle on the board, by its edges. */
data class Area(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val cx: Float get() = (left + right) / 2f
    val cy: Float get() = (top + bottom) / 2f

    fun overlaps(o: Area): Boolean = left < o.right && o.left < right && top < o.bottom && o.top < bottom

    fun moved(dx: Float, dy: Float) = Area(left + dx, top + dy, right + dx, bottom + dy)

    companion object {
        fun around(cx: Float, cy: Float, w: Float, h: Float) = Area(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }
}
