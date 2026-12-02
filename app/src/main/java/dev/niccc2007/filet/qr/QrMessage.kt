package dev.niccc2007.filet.qr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.link.MessageLink
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgPick
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.niccc2007.filet.ui.scrollDown

/**
 * A text code as a message: the words at reading size on a card, not a block of monospaced text.
 *
 * Decision: every text code is shown this way, not only the ones Filet's maker made. Any phone's
 * camera shows a text code as its words, and that is what a plain text code is for - passing
 * someone a message. Selectable, so a part of it can be copied.
 */
@Composable
fun MessageCard(text: String) {
    val colors = Filet.colors
    SelectionContainer {
        Text(
            text,
            fontSize = 16.sp,
            lineHeight = 23.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colors.accent.copy(alpha = 0.08f))
                .border(1.dp, colors.accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                .heightIn(max = 320.dp)
                .scrollDown()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        )
    }
}

/**
 * A locked message, read: the passphrase asked for, then the message.
 *
 * The key takes a fraction of a second to make, so the opening runs off the main thread; a wrong
 * passphrase says so and keeps what was typed, so a slip can be corrected rather than retyped.
 */
@Composable
fun LockedMessage(message: MessageLink, vm: BrowserViewModel) {
    var pass by remember(message) { mutableStateOf("") }
    var opened by remember(message) { mutableStateOf<String?>(null) }
    var wrong by remember(message) { mutableStateOf(false) }
    var busy by remember(message) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val text = opened
    Column {
        if (text != null) {
            MessageCard(text)
            dev.niccc2007.filet.ui.dialogs.DlgCopyPick("Copy the message") { vm.copySecret(text, "Message copied") }
            return@Column
        }
        DlgField("Passphrase", pass, { pass = it; wrong = false }, password = true)
        if (wrong) DlgWarn("That passphrase does not open it, or the code is damaged.", bad = true)
        DlgPick(FiletIcons.Lock, if (busy) "Opening…" else "Open the message") {
            if (busy || pass.isEmpty()) return@DlgPick
            busy = true
            scope.launch {
                val got = withContext(Dispatchers.Default) { QrLock.unlock(message, pass.trim()) }
                busy = false
                if (got == null) wrong = true else opened = got
            }
        }
    }
}
