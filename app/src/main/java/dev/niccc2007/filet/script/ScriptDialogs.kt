package dev.niccc2007.filet.script

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgNote
import dev.niccc2007.filet.ui.dialogs.DlgPick
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.theme.Filet

/**
 * The cards a script brings up: consent before it runs, and the questions it asks while it runs.
 *
 * Placed by every screen a script can be run from - the Scripts tab and the editor - and drawn by
 * the newest of them only. The editor sits over the Scripts tab with both composed, and a card
 * drawn by each would be two cards, one answering for the other.
 */
@Composable
fun ScriptDialogs(vm: BrowserViewModel) {
    val token = remember { Any() }
    DisposableEffect(token) {
        Hosts.list += token
        onDispose { Hosts.list -= token }
    }
    if (Hosts.list.lastOrNull() !== token) return

    val ask by vm.scriptAsk.collectAsState()
    ask?.let { (script, _) ->
        ApprovalDialog(
            script = script,
            onDismiss = { vm.answerScriptAsk(null) },
            onAllowOnce = { vm.answerScriptAsk(false) },
            onAlwaysAllow = { vm.answerScriptAsk(true) },
        )
    }
    val question by vm.scriptQuestions.shown.collectAsState()
    // A line for `input` is typed into the terminal when one is on screen; a card only without.
    val terminals by vm.scriptQuestions.terminals.collectAsState()
    question?.let { q ->
        if (q is ScriptQuestion.Line && terminals > 0) return@let
        QuestionDialog(q) { a -> vm.scriptQuestions.answer(a) }
    }
}

private object Hosts {
    val list = mutableStateListOf<Any>()
}

/**
 * Consent, in plain words, before anything runs.
 *
 * "Always allow" is bound to this exact source: editing the script, or anything replacing it,
 * invalidates the approval. An external intent can *offer* a script; only this dialog runs one.
 */
@Composable
private fun ApprovalDialog(
    script: Script,
    onDismiss: () -> Unit,
    onAllowOnce: () -> Unit,
    onAlwaysAllow: () -> Unit,
) {
    val colors = Filet.colors
    Dlg(onDismiss = onDismiss) {
        // WARN, not NORMAL. This is the one dialogue in the app that grants a capability, and
        // the tile colour is the fastest signal that it is not an ordinary confirmation.
        DlgHeader(
            FiletIcons.Script,
            "Run “${script.name}”?",
            sub = if (script.permissions.elevated) "It asks for elevated access" else null,
            tone = DlgTone.WARN,
        )
        DlgBody {
            Text("This script will be allowed to:", fontSize = 12.sp, color = colors.fg2)
            Spacer(Modifier.height(6.dp))
            script.permissions.describe().forEach {
                Text("· $it", fontSize = 12.sp, lineHeight = 17.sp)
            }
            Spacer(Modifier.height(8.dp))
            // Kept, and shut. The two facts about the grant's SCOPE have to be reachable - but
            // they are facts for the reader who goes looking, not a paragraph for the one who
            // already knows.
            DlgNote(
                "What this approval covers",
                "Nothing outside that list is reachable, even if the script asks. The approval " +
                    "is for this exact version - editing the script asks again.",
            )
        }
        // Three answers, and the order is the point. "Run once" is primary because it is the
        // safe one; "Always allow" is a plain button because it writes a standing grant - the
        // button that changes a default is never the one wearing the accent.
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Always allow", onClick = onAlwaysAllow)
            DlgBtn("Run once", kind = BtnKind.PRIMARY, onClick = onAllowOnce)
        }
    }
}

/** `ui.confirm`, `ui.ask` and `ui.choose`. Dismissing answers nothing, which the script reads as nil or false. */
@Composable
private fun QuestionDialog(q: ScriptQuestion, answer: (ScriptAnswer) -> Unit) {
    val colors = Filet.colors
    val none = { answer(ScriptAnswer.None) }
    Dlg(onDismiss = none, dismissOnScrim = false) {
        when (q) {
            is ScriptQuestion.Confirm -> {
                DlgHeader(FiletIcons.Script, q.title.ifEmpty { q.script }, sub = if (q.title.isEmpty()) null else q.script)
                DlgBody { Text(q.text, fontSize = 13.sp, lineHeight = 18.sp) }
                DlgFooter {
                    // STANDARD OK: the script wrote the question, so Filet cannot name its action.
                    DlgBtn("No") { answer(ScriptAnswer.Yes(false)) }
                    // STANDARD OK: the script wrote the question, so Filet cannot name its action.
                    DlgBtn("Yes", kind = BtnKind.PRIMARY) { answer(ScriptAnswer.Yes(true)) }
                }
            }
            is ScriptQuestion.Ask -> {
                var text by remember(q) { mutableStateOf(q.initial) }
                DlgHeader(FiletIcons.Script, q.title, sub = q.script)
                DlgBody { DlgField("", text, { text = it }) }
                DlgFooter {
                    DlgBtn("Cancel", onClick = none)
                    DlgBtn("Done", kind = BtnKind.PRIMARY) { answer(ScriptAnswer.Text(text)) }
                }
            }
            is ScriptQuestion.Line -> {
                // Started from somewhere with no terminal showing: the same line, on a card.
                var text by remember(q) { mutableStateOf("") }
                DlgHeader(FiletIcons.Script, q.title.ifEmpty { "Type a line" }, sub = q.script)
                DlgBody { DlgField("", text, { text = it }) }
                DlgFooter {
                    DlgBtn("Cancel", onClick = none)
                    DlgBtn("Send", kind = BtnKind.PRIMARY) { answer(ScriptAnswer.Text(text)) }
                }
            }
            is ScriptQuestion.Choose -> {
                DlgHeader(FiletIcons.Script, q.title, sub = q.script)
                DlgBody {
                    q.options.forEachIndexed { i, o ->
                        DlgPick(FiletIcons.Script, o) { answer(ScriptAnswer.Index(i)) }
                        Spacer(Modifier.height(6.dp))
                    }
                }
                DlgFooter { DlgBtn("Cancel", onClick = none) }
            }
            // Picks go through Filet's own picker, not a card. See BrowserViewModel.scriptHost.
            is ScriptQuestion.Pick -> Text("", color = colors.fg3)
        }
    }
}

/** A name for a new script, or a new name for one: the file is named the same. */
@Composable
fun ScriptNameDialog(title: String, initial: String, confirm: String, onDone: (String?) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    Dlg(onDismiss = { onDone(null) }) {
        DlgHeader(FiletIcons.Script, title)
        DlgBody {
            DlgField("Name", name, { name = it }, hint = "Its file in the Scripts folder is named the same")
        }
        DlgFooter {
            DlgBtn("Cancel") { onDone(null) }
            DlgBtn(confirm, kind = BtnKind.PRIMARY, enabled = name.isNotBlank()) { onDone(name.trim()) }
        }
    }
}
