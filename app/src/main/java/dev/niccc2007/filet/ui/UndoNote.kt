package dev.niccc2007.filet.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.jobs.JobKind

/**
 * What was just done, with Undo, as a card ([dev.niccc2007.filet.jobs.MessageCards]). Timed out,
 * closed or swiped off, what was done stands. Null [message] takes the card away.
 *
 * The one note with Undo: the bin, Carry on's forget, a folder's new icon, the queue's Apply and Save
 * and Clean up all go through this. It draws nothing where it is called, so it sits over nothing.
 *
 * [key] raises a new card when a second note has the same words as the first.
 *
 * @param kind the job this ends, whose card it takes over.
 * @param undone said once Undo has been pressed, where undoing is done at once; null where it takes a
 *   moment and says so itself.
 */
@Composable
fun UndoNote(
    message: String?,
    onUndo: () -> Unit,
    onGone: () -> Unit,
    key: Any? = message,
    /** A second, quieter line: the bin's "2.0 GB is still on the phone, in the bin". */
    detail: String? = null,
    kind: JobKind? = null,
    undone: String? = "Undone",
) {
    val context = LocalContext.current
    val undo by rememberUpdatedState(onUndo)
    val gone by rememberUpdatedState(onGone)
    DisposableEffect(key, message != null) {
        val cards = FiletApp.graphOf(context).messages
        val card = message?.let {
            cards.say(it, kind, detail, undo = { undo(); undone?.let { said -> cards.say(said) } }, gone = { gone() })
        }
        onDispose { card?.let(cards::drop) }
    }
}
