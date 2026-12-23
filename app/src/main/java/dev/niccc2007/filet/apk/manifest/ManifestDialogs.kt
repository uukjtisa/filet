package dev.niccc2007.filet.apk.manifest

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.apk.AndroidNames
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.SectionLabel
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgChip
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgPick
import dev.niccc2007.filet.ui.dialogs.DlgSegments
import dev.niccc2007.filet.ui.tabs.ToggleRow
import dev.niccc2007.filet.ui.HScroll
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.theme.Filet

/** The picker's filters: one at a time, All being none. */
private enum class PermFilter(val words: String, val keeps: (PhonePermissions.Item) -> Boolean) {
    ALL("All", { true }),
    ANDROID("Android", { it.android }),
    APPS("From apps", { !it.android }),
    DANGEROUS("Dangerous", { it.level == PhonePermissions.Level.DANGEROUS }),
    NORMAL("Normal", { it.level == PhonePermissions.Level.NORMAL }),
    SIGNATURE("Signature", { it.level == PhonePermissions.Level.SIGNATURE }),
}

/**
 * Every permission on this phone, to add to the manifest ([PhonePermissions]). Ticked ones are
 * added together; ones the manifest has already are shown and can't be ticked.
 */
@Composable
internal fun PermissionPicker(have: Set<String>, onDismiss: () -> Unit, onAdd: (List<String>) -> Unit) {
    val colors = Filet.colors
    val context = LocalContext.current
    val all by produceState<List<PhonePermissions.Item>?>(null) { value = PhonePermissions.ordered(PhonePermissions.all(context.packageManager)) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(PermFilter.ALL) }
    val ticked = remember { mutableStateListOf<String>() }

    Dlg(onDismiss = onDismiss, focusFirst = false) {
        DlgHeader(
            FiletIcons.Shield,
            "Add permissions",
            sub = all?.let { "${it.size} on this phone: Android's own, ones its apps declare, and ones its apps ask for" },
            onClose = onDismiss,
        )
        DlgBody(scroll = false) {
            DlgField("", query, { query = it }, hint = "Search by name or what it does")
            HScroll(Modifier.fillMaxWidth().padding(bottom = 8.dp), spacing = 5.dp) {
                PermFilter.entries.forEach { f -> DlgChip(f.words, filter == f) { filter = f } }
            }
            val list = all
            if (list == null) {
                Box(Modifier.fillMaxWidth().height(160.dp), Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            } else {
                val shown = remember(list, query, filter) { list.filter { filter.keeps(it) && PhonePermissions.matches(it, query) } }
                // A name typed that nothing on this phone has (a newer Android's, an app's not
                // installed) is offered as it was typed, the way the old field took any name.
                val typed = remember(list, query) { PhonePermissions.typedName(query)?.takeIf { n -> list.none { it.name == n } } }
                val sections = remember(shown) { PhonePermissions.sections(shown) }
                val cued = rememberLazyListState()
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp).downCue(cued), state = cued) {
                    typed?.let { n ->
                        item(key = "typed") {
                            PickRow(PhonePermissions.Item(n, null, PhonePermissions.Level.UNKNOWN, null, 0), n in have, n in ticked) { on ->
                                if (on) ticked += n else ticked -= n
                            }
                        }
                    }
                    sections.forEach { (title, these) ->
                        item(key = "s-$title") { SectionLabel(title) }
                        items(these, key = { "p-" + it.name }) { PickRow(it, it.name in have, it.name in ticked) { on -> if (on) ticked += it.name else ticked -= it.name } }
                    }
                    if (shown.isEmpty() && typed == null) item {
                        Text("Nothing matches.", fontSize = 12.sp, color = colors.fg3, modifier = Modifier.padding(12.dp))
                    }
                }
            }
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn(if (ticked.isEmpty()) "Add" else "Add ${ticked.size}", kind = BtnKind.PRIMARY, enabled = ticked.isNotEmpty()) {
                onAdd(ticked.toList())
                onDismiss()
            }
        }
    }
}

@Composable
private fun PickRow(item: PhonePermissions.Item, have: Boolean, ticked: Boolean, onTick: (Boolean) -> Unit) {
    val from = when {
        item.from == null && item.apps == 0 -> "as typed"
        item.from == null -> "asked by ${item.apps} app${if (item.apps == 1) "" else "s"}, declared by none"
        else -> item.from + if (item.apps > 0) " · ${item.apps} app${if (item.apps == 1) "" else "s"}" else ""
    }
    val level = item.level.name.lowercase()
    // Greyed when the manifest has it already: listed, so a search for it finds it, but not ticked.
    Box(Modifier.graphicsLayer { alpha = if (have) 0.45f else 1f }) {
        DlgPick(
            if (ticked || have) FiletIcons.Check else FiletIcons.Shield,
            item.label ?: item.name.substringAfterLast('.'),
            detail = item.name + " · " + from + if (have) " · already in" else "",
            tag = level,
            selected = ticked,
        ) { if (!have) onTick(!ticked) }
    }
}

/** A new package for the app, so a copy installs beside the original ([PackageChange]). */
@Composable
internal fun ChangePackageDialog(state: ManifestFormState, onDismiss: () -> Unit) {
    val colors = Filet.colors
    val m = state.read.getOrNull() ?: return
    var pkg by remember { mutableStateOf(m.packageName) }
    var label by remember { mutableStateOf("") }
    val why = if (pkg == m.packageName) null else PackageChange.refuse(pkg)
    // dry run first. i'm not an animal
    val plan = remember(state.text, pkg) { runCatching { PackageChange.plan(state.text, pkg) }.getOrNull() }
    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            FiletIcons.Rename,
            "Change package",
            sub = "A new package is another app to Android: it installs beside this one, with its own data.",
            onClose = onDismiss,
        )
        DlgBody {
            DlgField("New package", pkg, { pkg = it.trim() }, error = why)
            DlgField("New label (optional)", label, { label = it })
            if (plan != null) {
                val parts = buildList {
                    if (plan.authorities > 0) add("${plan.authorities} provider ${if (plan.authorities == 1) "authority" else "authorities"}")
                    if (plan.permissions > 0) add("${plan.permissions} permission${if (plan.permissions == 1) "" else "s"} the app declares for itself")
                    add("class names written short (\".MainActivity\")")
                }
                Text(
                    "Filet also renames, to match: " + parts.joinToString(", ").replace(Regex(", ([^,]*)$"), ", and $1") + ".",
                    fontSize = 11.sp, lineHeight = 15.sp, color = colors.fg2,
                )
            }
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Change", kind = BtnKind.PRIMARY, enabled = why == null && (pkg != m.packageName || label.isNotBlank())) {
                state.edit { t -> PackageChange.apply(t, pkg, label.trim().ifEmpty { null }) }
                onDismiss()
            }
        }
    }
}

/** A permission tapped: the Android versions it is asked for on, and Remove. */
@Composable
internal fun PermissionDialog(state: ManifestFormState, p: Manifest.Permission, item: PhonePermissions.Item?, onDismiss: () -> Unit) {
    val current = p.maxSdk
    val options = buildList {
        add("Any version")
        if (current != null) add(AndroidNames.name(current))
        add("Custom")
    }
    var custom by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf(current?.toString().orEmpty()) }
    val selected = when {
        custom -> options.lastIndex
        current == null -> 0
        else -> 1
    }
    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            FiletIcons.Shield,
            p.name.substringAfterLast('.'),
            sub = listOfNotNull(item?.label, item?.level?.name?.lowercase(), item?.from).joinToString(" · ").ifEmpty { p.name },
            onClose = onDismiss,
        )
        DlgBody {
            Text("Up to", fontSize = 10.5.sp, color = Filet.colors.fg3, modifier = Modifier.padding(bottom = 5.dp))
            DlgSegments(options, selected) { i ->
                when (options[i]) {
                    "Any version" -> { custom = false; state.edit { t -> ManifestEdits.setPermissionMax(t, p.name, null) } }
                    "Custom" -> custom = true
                    else -> custom = false
                }
            }
            if (custom) {
                Spacer(Modifier.height(10.dp))
                DlgField("API level", typed, { s ->
                    if (s.all { it.isDigit() }) {
                        typed = s
                        s.toIntOrNull()?.let { n -> state.edit("max-" + p.name) { t -> ManifestEdits.setPermissionMax(t, p.name, n) } }
                    }
                }, numeric = true, suffix = typed.toIntOrNull()?.let { AndroidNames.name(it) })
            }
        }
        DlgFooter {
            DlgBtn("Remove", kind = BtnKind.DANGER) {
                state.edit { t -> ManifestEdits.removePermission(t, p.name) }
                onDismiss()
            }
            DlgBtn("Close", kind = BtnKind.PRIMARY, onClick = onDismiss)
        }
    }
}

/** The orientations offered by name; anything else the manifest has is shown as written. */
private val TURNS = listOf(null to "Any", "portrait" to "Portrait", "landscape" to "Landscape", "fullSensor" to "Turns")

/** An activity tapped: whether it launches, its orientation, exported and on. */
@Composable
internal fun ComponentDialog(state: ManifestFormState, m: Manifest, c: Manifest.Component, onDismiss: () -> Unit) {
    val activity = c.kind == Manifest.Component.Kind.ACTIVITY
    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Layers, c.name.substringAfterLast('.'), sub = m.fullName(c.name), onClose = onDismiss)
        DlgBody {
            ToggleRow("Launches", c.launches) { v -> state.edit { t -> ManifestEdits.setLaunches(t, c.kind, c.name, v) } }
            ToggleRow("Exported", c.exported) { v -> state.edit { t -> ManifestEdits.setExported(t, c.kind, c.name, v) } }
            ToggleRow("On", c.enabled) { v -> state.edit { t -> ManifestEdits.setEnabled(t, c.kind, c.name, v) } }
            if (activity) {
                val turns = if (TURNS.any { it.first == c.orientation }) TURNS else TURNS + (c.orientation to c.orientation!!)
                Text("Orientation", fontSize = 10.5.sp, color = Filet.colors.fg3, modifier = Modifier.padding(top = 10.dp, bottom = 5.dp))
                DlgSegments(turns.map { it.second }, turns.indexOfFirst { it.first == c.orientation }) { i ->
                    state.edit { t -> ManifestEdits.setOrientation(t, c.kind, c.name, turns[i].first) }
                }
            }
        }
        DlgFooter { DlgBtn("Close", kind = BtnKind.PRIMARY, onClick = onDismiss) }
    }
}
