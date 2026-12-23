package dev.niccc2007.filet.apk.manifest

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.handlers.EXTRA_SCROLL
import dev.niccc2007.filet.handlers.FiletCodeEditor
import dev.niccc2007.filet.handlers.FiletLanguage
import dev.niccc2007.filet.handlers.Syntax
import dev.niccc2007.filet.handlers.ViewerAction
import dev.niccc2007.filet.handlers.filetScheme
import dev.niccc2007.filet.ui.theme.Filet
import io.github.rosemoe.sora.widget.EditorSearcher

/** The Code tab's editor, held so the bar's Find, Undo and Redo reach it. */
@Stable
internal class ManifestCodeHandle {
    var editor by mutableStateOf<FiletCodeEditor?>(null)
    var finding by mutableStateOf(false)
    var query by mutableStateOf("")
    var canUndo by mutableStateOf(false)
    var canRedo by mutableStateOf(false)

    fun sync() {
        canUndo = editor?.canUndo() == true
        canRedo = editor?.canRedo() == true
    }
}

/**
 * The manifest's text in Filet's code editor, its look and its search, for the APK editor's Code
 * tab. Its undo is the editor's own: the form's undo ends where typing starts ([ManifestFormState.typed]).
 */
@Composable
internal fun ManifestCode(state: ManifestFormState, handle: ManifestCodeHandle, modifier: Modifier = Modifier) {
    val colors = Filet.colors
    val scheme = MaterialTheme.colorScheme
    androidx.compose.foundation.layout.Column(modifier) {
        if (handle.finding) {
            Row(
                Modifier.fillMaxWidth().background(colors.high).padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = handle.query,
                    onValueChange = {
                        handle.query = it
                        // no editor. nothing to see here
                        val ed = handle.editor ?: return@BasicTextField
                        if (it.isEmpty()) ed.searcher.stopSearch()
                        else ed.searcher.search(it, EditorSearcher.SearchOptions(EditorSearcher.SearchOptions.TYPE_NORMAL, true))
                    },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 13.sp, color = scheme.onSurface, fontFamily = FontFamily.Monospace),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.weight(1f),
                )
                ViewerAction(FiletIcons.Up, "Previous") { handle.editor?.searcher?.gotoPrevious() }
                ViewerAction(FiletIcons.Download, "Next") { handle.editor?.searcher?.gotoNext() }
                ViewerAction(FiletIcons.Close, "Close find") {
                    handle.finding = false
                    handle.query = ""
                    handle.editor?.searcher?.stopSearch()
                }
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize().padding(end = 4.dp),
            factory = { ctx ->
                FiletCodeEditor(ctx).apply {
                    setEditorLanguage(FiletLanguage(Syntax.forExtension("xml")))
                    colorScheme = filetScheme(
                        bg = scheme.background.toArgb(),
                        fg = scheme.onSurface.toArgb(),
                        accent = colors.accent.toArgb(),
                        comment = colors.fg3.toArgb(),
                        literal = colors.good.toArgb(),
                        annotation = colors.warn.toArgb(),
                        lineNumber = colors.fg3.toArgb(),
                        selection = colors.sel.toArgb(),
                        currentLine = colors.hover.toArgb(),
                        api = androidx.compose.ui.graphics.lerp(colors.accent, scheme.onSurface, 0.45f).toArgb(),
                    )
                    setTypefaceText(Typeface.MONOSPACE)
                    setTextSize(13f)
                    setLineNumberEnabled(true)
                    setTabWidth(4)
                    setWordwrap(false)
                    setVerticalExtraSpaceFactor(EXTRA_SCROLL)
                    setText(state.text)
                    subscribeAlways(io.github.rosemoe.sora.event.ContentChangeEvent::class.java) {
                        state.typed(text.toString())
                        handle.sync()
                    }
                    handle.editor = this
                    handle.sync()
                }
            },
            onRelease = {
                if (handle.editor === it) handle.editor = null
                it.release()
            },
        )
    }
}
