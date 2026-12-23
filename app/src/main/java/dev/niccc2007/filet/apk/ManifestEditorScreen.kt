package dev.niccc2007.filet.apk

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.apk.manifest.CodeFormSwitch
import dev.niccc2007.filet.apk.manifest.ManifestCode
import dev.niccc2007.filet.apk.manifest.ManifestCodeHandle
import dev.niccc2007.filet.apk.manifest.ManifestForm
import dev.niccc2007.filet.apk.manifest.ManifestFormState
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.handlers.ViewerAction
import dev.niccc2007.filet.handlers.ViewerBar
import dev.niccc2007.filet.handlers.ViewerKind
import dev.niccc2007.filet.handlers.ViewerMore
import dev.niccc2007.filet.handlers.rememberLeaveGuard
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import kotlinx.coroutines.delay

/**
 * The APK file's own manifest: a quick change with no workspace and no rebuild. Save signs it as a
 * new APK or in this one's place ([ApkSavePrompt]).
 *
 * Code | Form over one text ([ManifestFormState]): the binary manifest decoded as the workspace has
 * it, and encoded back against the APK's own resources on Save. It opens on Form, which is what a
 * quick change is; switching never asks, because both tabs are the same unsaved edit.
 *
 * Bug identified here: the old form kept one ARSCLib manifest for the whole app, so a second APK
 * showed the first one's values until its own were read. The text now belongs to the screen.
 */
@Composable
fun ManifestEditorScreen(vm: BrowserViewModel, node: VNode) {
    val colors = Filet.colors
    var state by remember(node.path) { mutableStateOf<ManifestFormState?>(null) }
    var strings by remember(node.path) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var failed by remember(node.path) { mutableStateOf<String?>(null) }
    var form by remember(node.path) { mutableStateOf(true) }
    var refused by remember(node.path) { mutableStateOf<String?>(null) }
    val code = remember(node.path) { ManifestCodeHandle() }

    LaunchedEffect(node.path) {
        // binary xml. because text was too easy
        runCatching { vm.apkWorks.openManifest(node) }
            .onSuccess { state = ManifestFormState(it.text); strings = it.strings }
            .onFailure { failed = "The manifest couldn't be read: " + (it.message ?: it.toString()) }
    }
    DisposableEffect(node.path) { onDispose { vm.apkWorks.closeManifest() } }

    val s = state
    val dirty = s?.dirty == true
    // What Save would refuse, read again after each pause in typing: the encoder's own words.
    LaunchedEffect(s?.text) {
        val t = s?.text ?: return@LaunchedEffect
        if (!s.dirty) { refused = null; return@LaunchedEffect }
        // let them finish typing man
        delay(450)
        refused = vm.apkWorks.checkManifest(node, t)
    }

    fun save(after: () -> Unit = {}) {
        val st = state ?: return
        val why = refused
        if (why != null) { vm.toast(why); return }
        val text = st.text
        vm.applyManifest(node, text) { if (state === st && st.text == text) st.reset(text) }
        after()
    }

    val leave = rememberLeaveGuard(dirty = dirty, name = "AndroidManifest.xml", leave = vm::closeHandler, save = { after -> save(after) }, saveLabel = "Save")

    Column(Modifier.fillMaxSize()) {
        ViewerBar(
            title = "AndroidManifest.xml",
            subtitle = node.name + (s?.changes?.takeIf { dirty && it > 0 }?.let { "  ·  $it change" + if (it == 1) "" else "s" } ?: ""),
            onClose = leave,
        ) {
            if (s != null && !form) {
                ViewerAction(FiletIcons.Search, "Find") { code.finding = !code.finding }
                ViewerAction(FiletIcons.Undo, "Undo", enabled = code.canUndo) { code.editor?.undo(); code.sync() }
                ViewerAction(FiletIcons.Redo, "Redo", enabled = code.canRedo) { code.editor?.redo(); code.sync() }
            }
            ViewerAction(FiletIcons.Check, "Save", enabled = dirty && refused == null) { save() }
            // An editor: no Delete, and what would lose the edit waits for Save.
            ViewerMore(vm, node, ViewerKind.MANIFEST, unsaved = dirty)
        }
        if (s == null) {
            Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                val f = failed
                if (f != null) Text(f, fontSize = 12.5.sp, color = colors.bad)
                else CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
            }
            return@Column
        }
        CodeFormSwitch(form) { form = it }
        if (form) {
            ManifestForm(
                s,
                stringOf = { strings[it] },
                head = "Of ${node.name}, not a workspace. Save signs it as a new APK or in this one's place.",
                modifier = Modifier.weight(1f),
            )
        } else {
            ManifestCode(s, code, Modifier.weight(1f).imePadding())
        }
        refused?.let {
            Text(
                it.trimEnd().let { m -> if (m.endsWith(".")) m else "$m." } + " Save is held until it reads.",
                fontSize = 11.5.sp, lineHeight = 15.sp, color = colors.bad,
                modifier = Modifier.fillMaxWidth().background(colors.bad.copy(alpha = 0.08f)).padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}
