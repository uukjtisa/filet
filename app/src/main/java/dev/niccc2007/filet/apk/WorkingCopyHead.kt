package dev.niccc2007.filet.apk

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.PaneState
import dev.niccc2007.filet.ui.theme.Filet

/**
 * Where a folder stands in an APK's working copy, from paths alone, so it is cheap enough to ask
 * of every folder opened: the copy's own folder under one of the workspace folders, and whether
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
            // A copy being written is "<name>.part" until it is whole.
            if (name.isEmpty() || name.endsWith(".part")) return null
            return At(base + name, top = '/' !in rest)
        }
        return null
    }
}

/**
 * The head of a folder in an APK's working copy (the slot an archive's note uses): at the copy's
 * top, which APK it is, what was last done to it, the way back to its APK screen, a rebuild, and
 * what each folder holds; anywhere inside it, one line with the way back.
 *
 * Bug identified here: a working copy opened in the file browser was a folder of folders with
 * nothing tying it to the APK it came from, so going back to that APK, or knowing which folder
 * held the code, meant remembering where it had been opened from.
 */
@Composable
internal fun workingCopyHead(vm: BrowserViewModel, s: PaneState): (@Composable () -> Unit)? {
    val cwd = s.cwd ?: return null
    if (cwd.scheme != "local") return null
    val at = remember(cwd) { WorkingCopyPlace.of(cwd.path, vm.apkWorks.roots()) } ?: return null
    val found by produceState<ApkWorks.Found?>(null, at.root, s.loading) { value = vm.apkWorks.copyAt(at.root) }
    val f = found ?: return null
    return { WorkingCopyCard(vm, f, at.top) }
}

@Composable
private fun WorkingCopyCard(vm: BrowserViewModel, f: ApkWorks.Found, top: Boolean) {
    val colors = Filet.colors
    val works = vm.apkWorks
    val all by works.works.collectAsState()
    val busyWith by works.busyWith.collectAsState()
    val date = workDate(vm)
    val apk = f.apk
    val w = apk?.let { all[it.path.toString()] } ?: ApkWork()
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 8.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(colors.sunken)
            .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 9.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(FiletIcons.Dex, null, tint = colors.fg2, modifier = Modifier.size(15.dp))
            Text(
                if (top) "${f.name} · working copy" else "${f.name} working copy",
                fontSize = 12.5.sp,
                fontWeight = if (top) FontWeight.SemiBold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (!top && apk != null) ActionChip("APK screen", null, vm::toast) { vm.openApkOver(apk) }
        }
        if (!top) return@Column
        Text(
            if (apk == null) "Its APK isn't there any more" else ApkWorkWords.chain(w, date),
            fontSize = 11.5.sp, color = colors.fg2,
        )
        if (apk != null) {
            val busy = busyWith?.let { b -> if (b.path == apk.path) "One step at a time" else "Filet is working on ${b.name}" }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ActionChip("APK screen", null, vm::toast, ChipKind.MAIN) { vm.openApkOver(apk) }
                ActionChip("Rebuild & sign", busy ?: ApkWorkWords.rebuildBlocked(w), vm::toast) { works.rebuild(apk) }
            }
        }
        Text("What's in here", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.fg2, modifier = Modifier.padding(top = 2.dp))
        Guide(WorkingCopyGuide.code(f.smali), "the code, one folder per dex")
        Guide("original", "everything else, as in the APK")
        Guide(".filet", "Filet's records, leave it")
    }
}

@Composable
private fun Guide(name: String, holds: String) {
    val colors = Filet.colors
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(name, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.width(130.dp))
        Text(holds, fontSize = 11.5.sp, color = colors.fg2, modifier = Modifier.weight(1f))
    }
}

/** The guide's words, pure so they can be tested. */
internal object WorkingCopyGuide {
    /** "smali", "smali, smali_classes2", or "smali, smali_classes2 … 14" for a copy with many dexes. */
    fun code(dirs: List<String>): String = when (dirs.size) {
        0, 1 -> "smali"
        2 -> "${dirs[0]}, ${dirs[1]}"
        else -> "${dirs[0]}, ${dirs[1]} … ${dirs.last().filter(Char::isDigit)}"
    }
}
