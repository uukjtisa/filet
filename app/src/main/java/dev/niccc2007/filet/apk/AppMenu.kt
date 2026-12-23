package dev.niccc2007.filet.apk

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.ContextMenu
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.SelectionAction
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.elevated.AppPowers
import dev.niccc2007.filet.elevated.Elevated
import dev.niccc2007.filet.elevated.ElevatedPoint
import dev.niccc2007.filet.elevated.ElevatedSetup
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A held app's menu on the Apps tab (mock P6): the standard hold menu. Extract APK (what a tap
 * does) and App info always; the powers through Elevated access, and while it is off, each says
 * what it needs and leads to Set up. Clear data asks first ([onClearData]).
 */
@Composable
internal fun AppHoldMenu(
    vm: BrowserViewModel,
    app: InstalledApp,
    at: Offset,
    onClearData: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val graph = remember { FiletApp.graphOf(context.applicationContext) }
    val state by graph.elevated.state.collectAsState()
    val on = state is Elevated.State.On
    val scope = rememberCoroutineScope()
    val frozen = remember(app.packageName) { AppPowers.frozen(context, app.packageName) }
    val perms by produceState(emptyList<AppPowers.PermRow>(), app.packageName) {
        value = withContext(Dispatchers.IO) { AppPowers.permissions(context, app.packageName) }
    }
    val cache by produceState<Long?>(null, app.packageName, on) {
        value = if (on) withContext(Dispatchers.IO) { dev.niccc2007.filet.vfs.provider.elevated.AppStats.cacheBytes(context, app.packageName) } else null
    }
    // Shown only when Android keeps the version before an update Filet installed (Downgrade).
    val undoable by produceState(false, app.packageName, on) {
        value = on && vm.appJobs.rollbackFor(app.packageName) != null
    }

    fun power(done: String, block: suspend () -> String?) {
        scope.launch { vm.toast(block() ?: done) }
    }

    /** A power: runs while Elevated access does, else opens Set up and says why on the row. */
    fun gated(id: String, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, detail: String?, run: () -> Unit) =
        SelectionAction(
            id, label, icon,
            detail = if (on) detail else ElevatedPoint.NEEDS,
            group = SelectionAction.Group.EDIT,
            run = { if (on) run() else ElevatedSetup.show() },
        )

    val own = app.packageName == context.packageName
    val rows = buildList {
        add(SelectionAction("extract", "Extract APK", FiletIcons.Apk, detail = "What a tap does", run = { vm.extractInstalled(app) }))
        add(
            SelectionAction("info", "App info", FiletIcons.Info, detail = "Android's page for it", group = SelectionAction.Group.PLACE, run = {
                // give the button something to do
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.packageName))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }),
        )
        if (!own) {
            add(gated("stop", "Force stop", FiletIcons.Power, null) {
                power("Stopped ${app.label}") { AppPowers.forceStop(context, app.packageName, app.label) }
            })
            add(gated("cache", "Clear cache", FiletIcons.Broom, cache?.let { humanSize(it) }) {
                power("Cleared ${app.label}'s cache") { AppPowers.clearCache(context, app.packageName, app.label) }
            })
            add(gated("freeze", if (frozen) "Unfreeze" else "Freeze", if (frozen) FiletIcons.Eye else FiletIcons.EyeOff, if (frozen) "Frozen now" else "Hidden and stopped until unfrozen") {
                power(if (frozen) "Unfroze ${app.label}" else "Froze ${app.label}") { AppPowers.freeze(context, app.packageName, app.label, frozen) }
            })
            if (on && perms.isNotEmpty()) {
                add(
                    SelectionAction(
                        "perms", "Permissions", FiletIcons.Shield, group = SelectionAction.Group.EDIT,
                        children = perms.map { row ->
                            SelectionAction(
                                "perm:" + row.name, row.name, FiletIcons.Key,
                                section = "${app.label}'s permissions",
                                checked = row.granted,
                                run = {
                                    power(if (row.granted) "Took ${row.name} from ${app.label}" else "Gave ${app.label} ${row.name}") {
                                        AppPowers.permission(context, app.packageName, app.label, row, give = !row.granted)
                                    }
                                },
                            )
                        },
                        run = {},
                    ),
                )
            }
            if (undoable) {
                add(SelectionAction("undo-update", "Undo update", FiletIcons.Undo, detail = "Back to the version before, with its data", group = SelectionAction.Group.EDIT, run = { vm.appJobs.undoUpdate(app.packageName, app.label) }))
            }
            if (on) add(SelectionAction("clear", "Clear data…", FiletIcons.Delete, danger = true, group = SelectionAction.Group.EDIT, run = onClearData))
        }
    }
    ContextMenu(
        title = app.label,
        subtitle = app.packageName,
        meta = listOfNotNull(app.versionName.takeIf { it.isNotBlank() }?.let { "Version $it" }, humanSize(app.sizeBytes)).joinToString(" · "),
        thumb = null,
        quick = emptyList(),
        rest = rows,
        onDismiss = onDismiss,
        onBlocked = vm::toast,
        offsetX = at.x.roundToInt(),
        offsetY = at.y.roundToInt(),
    )
}
