package dev.niccc2007.filet.apk

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.ConfirmDialog
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.PaneState
import dev.niccc2007.filet.handlers.HandlerId
import dev.niccc2007.filet.ui.tabs.InfoDot
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.launch

/**
 * Where a folder stands in an APK's workspace, from paths alone, so it is cheap enough to ask of
 * every folder opened: the workspace's own folder under one of the workspace folders, and whether
 * the folder is that one itself or somewhere inside it.
 */
internal object WorkingCopyPlace {
    data class At(val root: String, val top: Boolean)

    /** [path] and [roots] are plain paths with '/' between names. */
    fun of(path: String, roots: List<String>): At? {
        for (r in roots) {
            val base = r.trimEnd('/') + "/"
            if (!path.startsWith(base)) continue
            val rest = path.removePrefix(base).trimEnd('/')
            val name = rest.substringBefore('/')
            // A workspace being written is "<name>.part" until it is whole.
            if (name.isEmpty() || name.endsWith(".part")) return null
            return At(base + name, top = '/' !in rest)
        }
        return null
    }

    /**
     * A code folder at the top of a workspace, which the lists draw as a dex rather than a folder.
     * From the path alone, as every row asks it: a smali folder in a folder of the workspace area,
     * wherever the setting put that area.
     */
    fun isCodeFolder(path: dev.niccc2007.filet.vfs.VPath): Boolean =
        topParts(path)?.let { WorkingCopy.isSmaliDir(it.last()) } == true

    /**
     * The line a row at a workspace's top shows in place of its date and size: what that entry
     * holds (WorkspaceLayout.meaning). Null anywhere else.
     */
    fun meaning(node: dev.niccc2007.filet.vfs.VNode): String? {
        val area = inArea(node.path) ?: return null
        BundleLayout.meaning(area.rest, node.isDir)?.let { return it }
        val parts = topParts(node.path) ?: return null
        val root = parts.dropLast(1).joinToString("/")
        return WorkspaceLayout.meaning(node.name, node.isDir, decoded[root] != false)
    }

    /**
     * Whether each workspace seen had its resources decoded, by its folder, as its dashboard read
     * it. A state map, so the rows under a raw one redraw when the dashboard learns it.
     */
    val decoded = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()

    /**
     * The workspace's own AndroidManifest.xml, at its top: the one file the code editor offers a
     * Form for. A manifest anywhere else (unknown/, a library's) opens in the code editor alone.
     */
    fun isManifest(path: dev.niccc2007.filet.vfs.VPath): Boolean = topParts(path)?.last() == WorkspaceLayout.MANIFEST

    /** A path split at the workspace area: [all] of it, and the [rest] under the workspace's own folder. */
    private class InArea(val all: List<String>, val rest: List<String>)

    /**
     * An entry directly inside a workspace: a folder in a folder of the workspace area, or in the
     * folder of one APK of a bundle, which is a workspace itself ([BundleCopy]).
     */
    private fun topParts(path: dev.niccc2007.filet.vfs.VPath): List<String>? =
        inArea(path)?.takeIf { it.rest.size == 1 || it.rest.size == BundleLayout.depth(it.rest) + 1 }?.all

    private fun inArea(path: dev.niccc2007.filet.vfs.VPath): InArea? {
        // Every row asks, so a row outside the area costs one search, not a split.
        if (path.scheme != "local" || !path.path.contains(dev.niccc2007.filet.data.FiletStore.Area.APKWORK.folder)) return null
        val parts = path.path.trimEnd('/').split('/')
        // find our own folder. in our own folder
        val at = parts.lastIndexOf(dev.niccc2007.filet.data.FiletStore.Area.APKWORK.folder)
        return if (at < 0 || parts.size < at + 3) null else InArea(parts, parts.drop(at + 2))
    }
}

/**
 * The head of a folder in an APK's workspace (the slot an archive's note uses). At the workspace's
 * top, a dashboard: which APK it is, what has changed, and every action on it. Anywhere inside it,
 * one line with the way back to the APK.
 *
 * Bug identified here: a workspace opened in the file browser was a folder of folders with nothing
 * tying it to the APK it came from, and building it meant going back to the APK screen, whose
 * buttons said nothing of what the workspace held.
 */
@Composable
internal fun workingCopyHead(vm: BrowserViewModel, s: PaneState): (@Composable () -> Unit)? {
    val cwd = s.cwd ?: return null
    if (cwd.scheme != "local") return null
    val at = remember(cwd) { WorkingCopyPlace.of(cwd.path, vm.apkWorks.roots()) } ?: return null
    // Bug identified here: the head waited on a look inside the APK (its name and version) before it
    // drew at all, so it came in seconds after the files and pushed them down under a finger. Now it
    // draws from the last look at once, or from the workspace's own record in a few milliseconds,
    // and the name fills in when the look ends.
    val found by produceState(vm.apkWorks.lastFound(at.root), at.root, s.loading) {
        value = vm.apkWorks.lastFound(at.root)
        val quick = vm.apkWorks.copyAt(at.root, inspect = false)
        value = quick
        val apk = quick?.apk ?: return@produceState
        // What has changed walks every file: beside the name, never before it.
        launch { vm.apkWorks.look(apk) }
        if (quick.label == null) value = vm.apkWorks.copyAt(at.root) ?: quick
    }
    val f = found ?: return null
    return { if (at.top) WorkspaceDashboard(vm, f, at.root) else WorkspaceLine(vm, f, at.root) }
}

@Composable
private fun WorkspaceLine(vm: BrowserViewModel, f: ApkWorks.Found, root: String) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 8.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(colors.sunken)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(FiletIcons.Dex, null, tint = colors.fg2, modifier = Modifier.size(15.dp))
        Text(
            "${f.label ?: f.name} workspace",
            fontSize = 12.5.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        // Back to the dashboard from any depth; the APK screen is one of its tiles.
        ActionChip("Back to root", null, vm::toast) { vm.openWorkspaceRoot(root) }
    }
}

@Composable
private fun WorkspaceDashboard(vm: BrowserViewModel, f: ApkWorks.Found, root: String) {
    val colors = Filet.colors
    val works = vm.apkWorks
    val all by works.works.collectAsState()
    val busyWith by works.busyWith.collectAsState()
    val date = workDate(vm)
    val apk = f.apk
    val known = apk?.let { all[it.path.toString()] }
    val w = known ?: ApkWork()
    val scope = rememberCoroutineScope()
    w.copy?.decoded?.let { d -> androidx.compose.runtime.SideEffect { WorkingCopyPlace.decoded[root.trimEnd('/')] = d } }
    var resetting by remember(root) { mutableStateOf(false) }
    val icon by produceState<android.graphics.Bitmap?>(null, apk?.path) { value = apk?.let { runCatching { vm.apkIcon(it) }.getOrNull() } }
    val busy = busyWith?.let { b -> if (apk != null && b.path == apk.path) "One step at a time" else "Filet is working on ${b.name}" }
    val gone = if (apk == null) "Its APK isn't there any more" else null
    val title = listOfNotNull(f.label ?: f.name, f.version).joinToString(" ")

    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.sunken)
            .border(1.dp, colors.lineSoft, RoundedCornerShape(12.dp))
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(if (icon == null) colors.accent.copy(alpha = 0.18f) else colors.sunken),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = icon
                if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.size(32.dp))
                else Icon(FiletIcons.Apk, null, tint = colors.accent, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "$title · workspace",
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    gone ?: ("from ${apk!!.name}" + (apk.path.parent?.let { " · " + vm.placeWords(it) } ?: "")),
                    fontSize = 10.5.sp, fontFamily = FontFamily.Monospace,
                    color = if (gone != null) colors.warn else colors.fg3,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            InfoDot(if (apk != null && BundleRoute.isBundle(apk.name)) ApkWorkInfo.HEAD_BUNDLE else ApkWorkInfo.HEAD)
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // Until the look has counted, a dash: "not built yet" before it knows would be a guess.
            val stats = if (known == null && apk != null) ApkWorkWords.statsUnread(f.smali.size) else ApkWorkWords.stats(w, f.smali.size, date)
            for ((value, label) in stats) Stat(value, label)
        }
        val run = w.running
        if (run != null) {
            Spacer(Modifier.height(8.dp))
            Text(ApkWorkWords.workspace(w, date).text, fontSize = 10.5.sp, color = colors.fg2)
            Spacer(Modifier.height(5.dp))
            val bar = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
            val fr = run.fraction
            if (fr == null || run.stopping) LinearProgressIndicator(bar, color = colors.accent, trackColor = colors.high)
            else LinearProgressIndicator({ fr }, bar, color = colors.accent, trackColor = colors.high)
        }
        (w.failed[ApkStep.REBUILD] ?: w.failed[ApkStep.RESET])?.takeIf { run == null }?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, fontSize = 10.5.sp, lineHeight = 14.sp, color = colors.bad)
        }
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (run != null && apk != null && busyWith?.path == apk.path) {
                Tile("Cancel", null, if (run.stopping) "Stopping" else null, vm::toast, main = false) { works.cancel() }
            } else {
                // the big button. be nice to it
                Tile("Build & sign", ApkWorkInfo.BUILD, gone ?: busy ?: ApkWorkWords.buildBlocked(w), vm::toast, main = true) {
                    apk?.let { works.askBuild(it, f.label ?: f.name) }
                }
            }
            val built = w.built
            TilePair(
                { Tile("Install built", ApkWorkInfo.INSTALL_BUILT, if (built == null) "Nothing is built yet." else null, vm::toast) { built?.let(vm::installApk) } },
                { Tile("Open built", ApkWorkInfo.OPEN_BUILT, if (built == null) "Nothing is built yet." else null, vm::toast) { built?.let(vm::openApkOver) } },
            )
            TilePair(
                {
                    Tile("Manifest", ApkWorkInfo.MANIFEST_FILE, null, vm::toast) {
                        scope.launch {
                            val m = works.manifestIn(root)
                            if (m == null) vm.toast("This workspace has no AndroidManifest.xml.") else vm.openWith(m, HandlerId.TEXT, remember = false)
                        }
                    }
                },
                { Tile("Reset", ApkWorkInfo.RESET, gone ?: busy ?: ApkWorkWords.buildBlocked(w), vm::toast) { resetting = true } },
            )
            TilePair(
                { Tile("APK screen", ApkWorkInfo.APK_SCREEN, gone, vm::toast) { apk?.let(vm::openApkOver) } },
                { Tile("Open location", ApkWorkInfo.LOCATION, gone, vm::toast) { apk?.let(vm::revealInFolder) } },
            )
        }
    }

    if (resetting && apk != null) {
        ConfirmDialog(
            title = ApkAsk.RESET.title,
            body = ApkWorkWords.resetBody(w.changes, apk.name),
            confirm = ApkAsk.RESET.confirm,
            destructive = true,
            onDismiss = { resetting = false },
        ) { works.reset(apk) }
    }
}

@Composable
private fun RowScope.Stat(value: String, label: String) {
    val colors = Filet.colors
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(colors.high).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, fontSize = 10.5.sp, color = colors.fg2, maxLines = 1, textAlign = TextAlign.Center)
    }
}

@Composable
private fun TilePair(a: @Composable RowScope.() -> Unit, b: @Composable RowScope.() -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.weight(1f)) { Row { a() } }
        Box(Modifier.weight(1f)) { Row { b() } }
    }
}

/**
 * One of the dashboard's actions: a tile with its name and the circle saying what it does. A
 * blocked one is greyed and still answers a tap with why, as [ActionChip] does.
 */
@Composable
private fun Tile(
    text: String,
    info: String?,
    blocked: String?,
    onBlocked: (String) -> Unit,
    main: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(9.dp)
    val enabled = blocked == null
    val lit = main && enabled
    val ink = when {
        !enabled -> colors.fg3
        lit -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (lit) colors.accent else if (enabled) colors.high else colors.sunken)
            .border(1.dp, if (lit) colors.accent else colors.lineSoft, shape)
            .clickable { if (blocked == null) onClick() else onBlocked(blocked) }
            .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (main) Arrangement.Center else Arrangement.Start,
    ) {
        Text(
            text, fontSize = 12.sp, color = ink,
            fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Normal,
            modifier = if (main) Modifier else Modifier.weight(1f),
        )
        if (info != null) {
            Spacer(Modifier.width(4.dp))
            InfoDot(info, tint = if (lit) ink else null)
        }
    }
}
