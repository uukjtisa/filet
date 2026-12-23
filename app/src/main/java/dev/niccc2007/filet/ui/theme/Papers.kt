package dev.niccc2007.filet.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * The papers a document lies on. They are not roles of Filet's palette: a workbook is white in a
 * dark theme because the file says so, and a book's paper is the reader's own choice.
 */
object Papers {
    /** A book's paper and the ink on it. */
    data class Paper(val ground: Color, val ink: Color)

    val White = Paper(Color(0xFFFFFFFF), Color(0xFF1B1B1B))
    // old book colour. smells like 1970
    val Cream = Paper(Color(0xFFFBF6EA), Color(0xFF2A2620))
    val Sepia = Paper(Color(0xFFEFE0C2), Color(0xFF43331F))
    val Black = Paper(Color(0xFF000000), Color(0xFFB9B6AF))

    /** Round the cells of a white sheet: the headings, their lines and letters, and the column and row a tapped cell is in. */
    object Sheet {
        val ground = Color(0xFFFFFFFF)
        val head = Color(0xFFF1F3F4)
        val line = Color(0xFFD5D7D9)
        val letters = Color(0xFF5F6368)
        val chosen = Color(0xFFCFE0E7)
        val accent = Color(0xFF4D8296)
    }

    /** What a page being turned casts: the light and dark along its fold. */
    val shade = Color(0xFF000000)
    val shine = Color(0xFFFFFFFF)
}
