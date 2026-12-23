package dev.niccc2007.filet.readers.find

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.handlers.ViewerAction
import dev.niccc2007.filet.readers.engine.DocReport
import dev.niccc2007.filet.readers.engine.DocOrder
import dev.niccc2007.filet.readers.page.ReaderState
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.delay

/**
 * Finding words in a document a reader's page is showing: Word, slides, sheets and books alike.
 * The page does the looking and marks what it finds; this asks, counts and steps.
 */
@Stable
class DocFind internal constructor(private val state: ReaderState) {
    var open by mutableStateOf(false)
        private set
    var words by mutableStateOf("")

    fun toggle() = if (open) close() else open = true

    fun close() {
        open = false
        words = ""
        state.found = null
        // ctrl f but it cost me a week
        state.ask(DocOrder.Find(""))
    }

    internal fun look() {
        state.found = null
        state.ask(DocOrder.Find(words.trim()))
    }

    fun next() = state.ask(DocOrder.Next)

    fun previous() = state.ask(DocOrder.Previous)

    companion object {
        /** The count beside the words, in the words the other find bars use. Pure. */
        fun count(words: String, found: DocReport.Found?): String = when {
            words.isBlank() || found == null -> ""
            found.count == 0 -> if (found.more) "" else "No matches"
            else -> (if (found.at > 0) "${found.at} of ${found.count}" else "${found.count}") + if (found.more) "…" else ""
        }
    }
}

@Composable
fun rememberDocFind(state: ReaderState): DocFind = remember(state) { DocFind(state) }

/** The bar under the viewer's own while [find] is open. */
@Composable
fun FindBar(find: DocFind, state: ReaderState) {
    if (!find.open) return
    val colors = Filet.colors
    val scheme = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    // give the box focus or they type into nothing
    LaunchedEffect(find) { runCatching { focus.requestFocus() } }
    // Once the typing pauses: a long book is read through for every search.
    LaunchedEffect(find.words) { delay(PAUSE_MS); find.look() }
    Row(
        Modifier.fillMaxWidth().background(colors.high).padding(start = 12.dp, end = 6.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            val style = TextStyle(fontSize = 13.sp, color = scheme.onSurface)
            if (find.words.isEmpty()) Text("Search", style = style.copy(color = colors.fg3))
            BasicTextField(
                value = find.words,
                onValueChange = { find.words = it },
                singleLine = true,
                textStyle = style,
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { find.next() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        val count = DocFind.count(find.words, state.found)
        if (count.isNotEmpty()) Text(count, fontSize = 11.sp, color = colors.fg3, maxLines = 1, modifier = Modifier.padding(horizontal = 6.dp))
        ViewerAction(FiletIcons.Up, "Previous") { find.previous() }
        ViewerAction(FiletIcons.Down, "Next") { find.next() }
        ViewerAction(FiletIcons.Close, "Close search") { find.close() }
    }
}

// wait till the typing stops
private const val PAUSE_MS = 250L
