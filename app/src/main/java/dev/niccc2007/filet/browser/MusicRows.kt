package dev.niccc2007.filet.browser

/**
 * The rows of the hold menu's **Music ›**: Add to playlist, Add to queue, and Make beat maps.
 *
 * Asked 2026-11-16: "Make beat maps and some other stuff, and Add to gallery, are always there."
 * They were three rows at the top level of every menu with a track in it, and Make beat maps
 * stayed after every track already had a map. Now they are one Music › row, shown only when
 * audio is selected, and Make beat maps only while some selected track has no map. Approved as
 * the gate table in `docs/design/mockups/filet-viewer-menu-mock.html`.
 *
 * Pure, so the gates are tested without a screen or a disk.
 *
 * @param playlist the label, counting what can play ("Add to playlist · 3 of 4").
 * @param queue the same, for the queue.
 * @param beatMaps the label, counting the tracks without a map, or null when every one has one.
 */
data class MusicRows(val playlist: String, val queue: String, val beatMaps: String?) {

    companion object {
        /**
         * Music › for a selection, or null when nothing in it is audio.
         *
         * A selection of videos alone no longer offers the playlist and the queue: the rows
         * live under Music ›, and Music › is for audio. With some audio in it they still count
         * the videos too, as they always did, because a video in a playlist plays.
         *
         * @param mapped how many of the selected tracks already have a beat map, or null while
         *   that is not known yet. Unknown offers Make beat maps for every track, as before, and
         *   pressing it checks again.
         */
        fun of(shape: SelectionShape, mapped: Int?): MusicRows? {
            if (shape.audio <= 0) return null
            // count what the gallery missed
            val unmapped = if (mapped == null) shape.audio else (shape.audio - mapped).coerceAtLeast(0)
            return MusicRows(
                playlist = partOf("Add to playlist", shape.playable, shape.count),
                queue = partOf("Add to queue", shape.playable, shape.count),
                beatMaps = if (unmapped == 0) null else partOf("Make beat maps", unmapped, shape.audio),
            )
        }

        private fun partOf(label: String, n: Int, of: Int): String = if (n < of) "$label · $n of $of" else label
    }
}
