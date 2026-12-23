package dev.niccc2007.filet.apk.manifest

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.apk.ActionChip
import dev.niccc2007.filet.apk.AndroidNames
import dev.niccc2007.filet.apk.ChipKind
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.DlgChip
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgSegments
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.tabs.Pill
import dev.niccc2007.filet.ui.tabs.PillTone
import dev.niccc2007.filet.ui.tabs.ToggleRow
import dev.niccc2007.filet.ui.theme.Filet

/**
 * The manifest being edited: its text as opened, its text now, and the form's own undo.
 *
 * The text is the one truth. The form reads it and every change is an edit of it, so the Code tab
 * and the form can't disagree. Typing in the Code tab ends the form's undo: its steps would put
 * back text from before the typing, and take the typing with it.
 */
@Stable
internal class ManifestFormState(first: String) {
    var original by mutableStateOf(first)
        private set
    var text by mutableStateOf(first)
        private set
    private val past = ArrayList<String>()
    private val future = ArrayList<String>()
    private var lastKey: String? = null
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    /** The text read, or why it can't be. */
    val read: Result<Manifest> by derivedStateOf { runCatching { Manifest.of(text) } }
    val opened: Manifest? by derivedStateOf { runCatching { Manifest.of(original) }.getOrNull() }
    val dirty: Boolean get() = text != original
    val changes: Int by derivedStateOf {
        val a = opened
        val b = read.getOrNull()
        if (a == null || b == null) (if (dirty) 1 else 0) else Manifest.changes(a, b)
    }

    /** One edit; edits in a row with the same [key] (a field being typed in) are one undo step. */
    fun edit(key: String? = null, f: (String) -> String) {
        // typing broken xml is a human right
        val now = runCatching { f(text) }.getOrNull() ?: return
        if (now == text) return
        if (key == null || key != lastKey) {
            past += text
            future.clear()
        }
        lastKey = key
        text = now
        sync()
    }

    fun typed(now: String) {
        if (now == text) return
        text = now
        past.clear()
        future.clear()
        lastKey = null
        sync()
    }

    fun undo() {
        // nothing left to undo. sorry
        val p = past.removeLastOrNull() ?: return
        future += text
        text = p
        lastKey = null
        sync()
    }

    fun redo() {
        val n = future.removeLastOrNull() ?: return
        past += text
        text = n
        lastKey = null
        sync()
    }

    /** What is in the file now is what was opened: after a save, or the file read again. */
    fun reset(to: String = text) {
        original = to
        text = to
        past.clear()
        future.clear()
        lastKey = null
        sync()
    }

    private fun sync() {
        canUndo = past.isNotEmpty()
        canRedo = future.isNotEmpty()
    }
}

/**
 * The manifest as a form, over [state]'s text: the APK editor's Form tab and a workspace
 * manifest's Form are this one composable.
 *
 * @param stringOf the text of a `@string/` reference, for the label; null when it can't be read.
 * @param head a line above the form, or null.
 */
@Composable
internal fun ManifestForm(state: ManifestFormState, stringOf: (String) -> String?, head: String?, modifier: Modifier = Modifier) {
    val colors = Filet.colors
    val read = state.read
    val m = read.getOrNull()
    if (m == null) {
        val e = read.exceptionOrNull()
        Box(modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
            Text(
                (e as? XmlError)?.message ?: e?.message ?: "This isn't a manifest the form can read.",
                fontSize = 12.5.sp, color = colors.bad,
            )
        }
        return
    }
    val was = state.opened
    val context = LocalContext.current
    val phone by androidx.compose.runtime.produceState<Map<String, PhonePermissions.Item>>(emptyMap()) {
        value = PhonePermissions.all(context.packageManager).associateBy { it.name }
    }
    var picking by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var permission by remember { mutableStateOf<String?>(null) }
    var component by remember { mutableStateOf<Pair<Manifest.Component.Kind, String>?>(null) }
    val open = remember { mutableStateMapOf(Manifest.Component.Kind.ACTIVITY to true) }

    val list = rememberLazyListState()
    LazyColumn(modifier.fillMaxSize().downCue(list), state = list) {
        if (head != null) {
            item {
                Text(head, fontSize = 10.5.sp, color = colors.fg3, lineHeight = 14.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }

        item { Head("App", "name, package, version") }
        item {
            val raw = m.label
            val shown = raw?.let { stringOf(it) ?: it }.orEmpty()
            val first = was?.label?.let { stringOf(it) ?: it }.orEmpty()
            Marked(raw != was?.label) {
                DlgField("Label", shown, { v ->
                    // Typed back to what it read when opened: the reference again, translations and all.
                    state.edit("label") { t -> ManifestEdits.setLabel(t, if (v == first && was?.label != null) was.label!! else v) }
                })
            }
        }
        item {
            Marked(m.packageName != was?.packageName) {
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Package", fontSize = 10.5.sp, color = colors.fg3)
                        Text(m.packageName, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    ActionChip("Change package…", null, {}) { renaming = true }
                }
            }
        }
        item {
            Marked(m.versionName != was?.versionName) {
                DlgField("Version name", m.versionName.orEmpty(), { v -> state.edit("vname") { t -> ManifestEdits.setVersionName(t, v) } })
            }
        }
        item {
            Marked(m.versionCode != was?.versionCode) {
                DlgField("Version code", m.versionCode.orEmpty(), { v ->
                    if (v.all { it.isDigit() }) state.edit("vcode") { t -> ManifestEdits.setVersionCode(t, v) }
                }, numeric = true)
            }
        }
        item {
            Marked(m.installLocation != was?.installLocation) {
                Column(Modifier.padding(bottom = 10.dp)) {
                    Text("Install on", fontSize = 10.5.sp, color = colors.fg3, modifier = Modifier.padding(bottom = 5.dp))
                    DlgSegments(listOf("Auto", "Phone", "SD card"), m.installLocation.ordinal) { i ->
                        state.edit { t -> ManifestEdits.setInstall(t, Manifest.Install.entries[i]) }
                    }
                }
            }
        }

        item { Head("SDK", "Android versions") }
        Manifest.Sdk.entries.forEach { which ->
            item(key = "sdk-" + which.name) {
                val v = m.sdkOf(which)
                Marked(v != was?.sdkOf(which)) {
                    DlgField(
                        which.attr.removeSuffix("Version"),
                        v?.toString().orEmpty(),
                        { s ->
                            if (s.all { it.isDigit() }) state.edit("sdk-" + which.name) { t -> ManifestEdits.setSdk(t, which, s.toIntOrNull()) }
                        },
                        hint = if (which == Manifest.Sdk.MAX) "none" else null,
                        numeric = true,
                        suffix = v?.let { AndroidNames.name(it) },
                    )
                }
            }
        }

        item { Head("Flags", Manifest.Flag.entries.size.toString()) }
        Manifest.Flag.entries.forEach { f ->
            item(key = "flag-" + f.name) {
                val on = m.flag(f)
                Marked(was != null && on != was.flag(f)) {
                    ToggleRow(FLAG_WORDS.getValue(f), on, sub = FLAG_SUBS[f]) { v -> state.edit { t -> ManifestEdits.setFlag(t, f, v) } }
                }
            }
        }

        val perms = m.permissions
        val have = perms.map { it.name }.toSet()
        val removed = was?.permissions.orEmpty().filter { it.name !in have }
        item {
            Head("Permissions", perms.size.toString()) { ActionChip("+ Add", null, {}) { picking = true } }
        }
        items(perms, key = { "p-" + it.name }) { p ->
            val item = phone[p.name]
            val added = was != null && was.permissions.none { it.name == p.name }
            val capped = was?.permissions?.firstOrNull { it.name == p.name }?.maxSdk != p.maxSdk
            Marked(added || capped) {
                PermissionRow(p.name, item, p.maxSdk, gone = false, onOpen = { permission = p.name }) {
                    ActionIcon(FiletIcons.Close, "Remove") { state.edit { t -> ManifestEdits.removePermission(t, p.name) } }
                }
            }
        }
        items(removed, key = { "gone-" + it.name }) { p ->
            Marked(true) {
                PermissionRow(p.name, phone[p.name], p.maxSdk, gone = true, onOpen = null) {
                    ActionChip("Undo", null, {}) {
                        val src = state.original.substring(p.el.start, p.el.end)
                        state.edit { t -> ManifestEdits.restorePermission(t, src) }
                    }
                }
            }
        }

        val features = m.features
        if (features.isNotEmpty()) {
            item { Head("Features", features.size.toString()) }
            items(features, key = { "f-" + it.name }) { f ->
                Marked(was?.features?.firstOrNull { it.name == f.name }?.required != f.required) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(featureWords(f.name), fontSize = 12.5.sp)
                            Text(f.name, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DlgChip(if (f.required) "Required" else "Optional", f.required) {
                            state.edit { t -> ManifestEdits.setFeatureRequired(t, f.name, !f.required) }
                        }
                    }
                }
            }
        }

        val comps = m.components
        if (comps.isNotEmpty()) {
            item { Head("Components", comps.size.toString()) }
            Manifest.Component.Kind.entries.forEach { kind ->
                val these = comps.filter { it.kind == kind }
                if (these.isEmpty()) return@forEach
                val shown = open[kind] == true
                item(key = "k-" + kind.name) {
                    Row(
                        Modifier.fillMaxWidth().clickable { open[kind] = !shown }.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(KIND_WORDS.getValue(kind) + " · " + these.size, fontSize = 11.5.sp, color = colors.fg2, modifier = Modifier.weight(1f))
                        Icon(if (shown) FiletIcons.Up else FiletIcons.Sort, if (shown) "Collapse" else "Expand", Modifier.size(14.dp), tint = colors.fg3)
                    }
                }
                if (shown) {
                    items(these, key = { "c-" + kind.name + "-" + it.name }) { c ->
                        val o = was?.components?.firstOrNull { it.kind == c.kind && it.name == c.name }
                        val changed = o == null || o.exported != c.exported || o.enabled != c.enabled || o.launches != c.launches || o.orientation != c.orientation
                        Marked(changed) {
                            ComponentRow(m, c, open = if (kind == Manifest.Component.Kind.ACTIVITY || kind == Manifest.Component.Kind.ALIAS) ({ component = kind to c.name }) else null, state = state)
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(28.dp)) }
    }

    if (picking) PermissionPicker(m.permissions.map { it.name }.toSet(), onDismiss = { picking = false }) { names -> state.edit { t -> ManifestEdits.addPermissions(t, names) } }
    if (renaming) ChangePackageDialog(state, onDismiss = { renaming = false })
    permission?.let { name ->
        val p = m.permissions.firstOrNull { it.name == name }
        if (p == null) permission = null else PermissionDialog(state, p, phone[name], onDismiss = { permission = null })
    }
    component?.let { (kind, name) ->
        val c = m.components.firstOrNull { it.kind == kind && it.name == name }
        if (c == null) component = null else ComponentDialog(state, m, c, onDismiss = { component = null })
    }
}

/** A section's name and what it holds; [action] at its end. */
@Composable
private fun Head(title: String, detail: String?, action: (@Composable () -> Unit)? = null) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        if (detail != null) Text("  $detail", fontSize = 11.sp, color = colors.fg3, modifier = Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
        action?.invoke()
    }
}

/** [content] with a dot before it while it differs from the manifest as opened. */
@Composable
private fun Marked(changed: Boolean, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(14.dp), Alignment.Center) {
            if (changed) Box(Modifier.size(5.dp).clip(CircleShape).background(Filet.colors.accent))
        }
        Box(Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun ActionIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, what: String, onClick: () -> Unit) {
    Box(Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onClick), Alignment.Center) {
        Icon(icon, what, Modifier.size(15.dp), tint = Filet.colors.fg3)
    }
}

@Composable
private fun PermissionRow(
    name: String,
    item: PhonePermissions.Item?,
    max: Int?,
    gone: Boolean,
    onOpen: (() -> Unit)?,
    end: @Composable () -> Unit,
) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier).padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                item?.label ?: name.substringAfterLast('.'),
                fontSize = 12.5.sp,
                color = if (gone) colors.fg3 else MaterialTheme.colorScheme.onSurface,
                textDecoration = if (gone) TextDecoration.LineThrough else null,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val tail = when {
                gone -> " · removed"
                max != null -> " · up to " + AndroidNames.name(max)
                else -> ""
            }
            Text(name + tail, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = colors.fg3, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (!gone && item != null) {
            Spacer(Modifier.width(6.dp))
            LevelPill(item.level)
        }
        end()
    }
}

@Composable
internal fun LevelPill(level: PhonePermissions.Level) =
    Pill(level.name.lowercase(), if (level == PhonePermissions.Level.DANGEROUS) PillTone.Bad else PillTone.Plain)

@Composable
private fun ComponentRow(m: Manifest, c: Manifest.Component, open: (() -> Unit)?, state: ManifestFormState) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().then(if (open != null) Modifier.clickable(onClick = open) else Modifier).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(c.name.substringAfterLast('.'), fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(m.fullName(c.name), fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (c.launches) Pill("launches", PillTone.Running)
            DlgChip(if (c.exported) "exported" else "not exported", c.exported) {
                state.edit { t -> ManifestEdits.setExported(t, c.kind, c.name, !c.exported) }
            }
            DlgChip(if (c.enabled) "on" else "off", c.enabled) {
                state.edit { t -> ManifestEdits.setEnabled(t, c.kind, c.name, !c.enabled) }
            }
        }
    }
}

/** "Camera" for android.hardware.camera: the last part, as words. */
internal fun featureWords(name: String): String =
    name.substringAfterLast('.').replace('_', ' ').replaceFirstChar { it.uppercase() }

private val FLAG_WORDS = mapOf(
    Manifest.Flag.DEBUGGABLE to "Debuggable",
    Manifest.Flag.ALLOW_BACKUP to "Allow backup",
    Manifest.Flag.CLEARTEXT to "Cleartext traffic",
    Manifest.Flag.LARGE_HEAP to "Large heap",
    Manifest.Flag.TEST_ONLY to "Test only",
    Manifest.Flag.LEGACY_STORAGE to "Legacy storage",
    Manifest.Flag.EXTRACT_NATIVE_LIBS to "Extract native libraries",
)

private val FLAG_SUBS = mapOf(
    Manifest.Flag.DEBUGGABLE to "Lets a debugger attach, and any root app read its data.",
    Manifest.Flag.CLEARTEXT to "http:// as well as https://",
    Manifest.Flag.TEST_ONLY to "Android refuses to install it while on",
)

internal val KIND_WORDS = mapOf(
    Manifest.Component.Kind.ACTIVITY to "Activities",
    Manifest.Component.Kind.ALIAS to "Activity aliases",
    Manifest.Component.Kind.SERVICE to "Services",
    Manifest.Component.Kind.RECEIVER to "Receivers",
    Manifest.Component.Kind.PROVIDER to "Providers",
)
