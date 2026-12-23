package dev.niccc2007.filet.apk

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgOption
import dev.niccc2007.filet.ui.dialogs.DlgPlace
import dev.niccc2007.filet.ui.theme.Filet

/**
 * Where a build, or an APK with its manifest edited, is saved: a new APK in a folder that can be
 * changed, or in the APK's own place. One prompt for both, hosted once in MainActivity, so a save
 * asked for from the APK screen, a workspace's head or the manifest editor reads the same.
 */
@Composable
fun ApkSavePrompt(vm: BrowserViewModel) {
    val works = vm.apkWorks
    val ask by works.asking.collectAsState()
    val a = ask ?: return
    val node = a.node
    val first = remember(a) { works.defaultSave(node) }
    var replace by remember(a) { mutableStateOf(first == null) }
    var folder by remember(a) { mutableStateOf(first?.folder) }
    val name = first?.name.orEmpty()
    val taken by produceState(false, folder, name) { value = folder?.let { works.taken(it, name) } == true }
    val all by works.works.collectAsState()
    val workspace = all[node.path.toString()]?.workspace == true

    Dlg(onDismiss = works::answered) {
        DlgHeader(
            if (a.building) FiletIcons.Zip else FiletIcons.Rename,
            if (a.building) "Build ${a.label}" else "Save ${a.label}",
            onClose = works::answered,
        )
        DlgBody {
            if (first != null) {
                DlgOption(
                    !replace, if (BundleRoute.isBundle(node.name)) "Save as a new bundle" else "Save as a new APK", sub = name,
                    content = {
                        val f = folder ?: return@DlgOption
                        DlgPlace("", f.name.ifEmpty { f.toString() }, sub = vm.placeWords(f), lit = true) {
                            // they'll pick the wrong folder anyway
                            vm.pickFolderFor("Save here", name, f) { p -> if (p != null) folder = p }
                        }
                        if (taken) {
                            Spacer(Modifier.height(5.dp))
                            Text("The $name there is replaced.", fontSize = 11.sp, color = Filet.colors.warn)
                        }
                    },
                ) { replace = false }
            }
            if (works.canReplace(node)) DlgOption(
                replace, "Replace ${node.name}",
                sub = if (workspace) "The original goes to the bin. The workspace follows the new one." else "The original goes to the bin.",
            ) { replace = true }
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = works::answered)
            DlgBtn(if (a.building) "Build & sign" else "Sign & save", kind = BtnKind.PRIMARY) {
                val f = folder
                val save = if (replace || f == null) ApkSave.Replace else ApkSave.New(f, name)
                works.answered()
                val m = a.manifest
                if (m == null) works.build(node, save, vm::reopenApk) else works.saveManifest(node, m, save, vm::reopenApk, a.then)
            }
        }
    }
}
