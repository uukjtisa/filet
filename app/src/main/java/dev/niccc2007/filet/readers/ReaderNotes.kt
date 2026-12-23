package dev.niccc2007.filet.readers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.docs.PasswordDialog
import dev.niccc2007.filet.readers.engine.DocReport
import dev.niccc2007.filet.readers.page.ReaderState
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode

/** What a reader does with a document its engine didn't show. Pure, so each case is decided once. */
enum class Unshown {
    /** Ask for the password; the page waits behind the question. */
    ASK,

    /** Say so: no view of Filet's can open it. */
    PROTECTED, DAMAGED,

    /** The view that was here before the engine, with one line on why. */
    PLAIN;

    companion object {
        /** @param plain whether there is another view for this kind. A book has none. */
        fun of(why: DocReport.Why?, plain: Boolean): Unshown? = when (why) {
            null -> null
            DocReport.Why.PASSWORD, DocReport.Why.WRONG_PASSWORD -> ASK
            DocReport.Why.PROTECTED -> PROTECTED
            // The plain views read more loosely than the engine does, so a damaged file gets its chance.
            DocReport.Why.DAMAGED, DocReport.Why.TOO_OLD, DocReport.Why.ENGINE -> if (plain) PLAIN else DAMAGED
        }
    }
}

/** Over a reader that isn't showing yet: the wait, the password, or what is wrong. Draws nothing once it shows. */
@Composable
fun ReaderNotes(vm: BrowserViewModel, node: VNode, state: ReaderState, plain: Boolean) {
    // broken, locked, or just ugly
    when (Unshown.of(state.failed, plain)) {
        null -> if (!state.shown) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(strokeWidth = 2.dp) }
        Unshown.ASK -> Locked(node.name, wrong = state.failed == DocReport.Why.WRONG_PASSWORD) { state.retry(it) }
        Unshown.PROTECTED -> ReaderMessage(
            "This book is protected",
            "It's locked to the shop it came from, so only that shop's app can open it.",
            onElsewhere = { vm.openExternally(node, force = true) }, onClose = vm::closeHandler,
        )
        Unshown.DAMAGED -> Unreadable(vm, node)
        Unshown.PLAIN -> Unit
    }
}

@Composable
fun Unreadable(vm: BrowserViewModel, node: VNode) = ReaderMessage(
    "This document could not be read",
    "The file looks damaged or incomplete. Another app may recover more of it.",
    onElsewhere = { vm.openExternally(node, force = true) }, onClose = vm::closeHandler,
)

@Composable
private fun Locked(name: String, wrong: Boolean, onOpen: (String) -> Unit) {
    var asking by remember { mutableStateOf(true) }
    LaunchedEffect(wrong) { asking = true }
    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("This document is password-protected.", fontSize = 12.sp, color = Filet.colors.warn, textAlign = TextAlign.Center)
        Spacer(Modifier.height(14.dp))
        ReaderPill("Enter the password") { asking = true }
    }
    if (asking) PasswordDialog(name, wrong, title = "Locked document", onOpen = { asking = false; onOpen(it) }, onDismiss = { asking = false })
}

/** A document that can't be shown says why in two lines, and offers somewhere it may be. */
@Composable
fun ReaderMessage(title: String, body: String, onElsewhere: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(body, fontSize = 12.sp, color = Filet.colors.fg2, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReaderPill("Open in another app", onClick = onElsewhere)
            ReaderPill("Close", quiet = true, onClick = onClose)
        }
    }
}

/** The one line over the view that stands in for the pages. */
@Composable
fun FellBack(text: String) {
    val colors = Filet.colors
    Text(
        text,
        fontSize = 11.sp,
        color = colors.warn,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.warn.copy(alpha = 0.10f))
            .padding(horizontal = 10.dp, vertical = 7.dp),
    )
}

@Composable
internal fun ReaderPill(label: String, quiet: Boolean = false, onClick: () -> Unit) {
    val colors = Filet.colors
    Text(
        label,
        fontSize = 12.sp,
        color = if (quiet) colors.fg2 else colors.accent,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (quiet) colors.sunken else colors.accent.copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}
