package dev.niccc2007.filet.elevated

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import dev.niccc2007.filet.FiletGraph
import dev.niccc2007.filet.apk.AppWork
import dev.niccc2007.filet.apk.AppWorkWords
import dev.niccc2007.filet.apk.SplitInstall
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.vfs.VNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream

/**
 * The app jobs Elevated access does, each from its question to its answer in the one [AppWork]
 * dialogue: an install (and going back a version, [Downgrade]), Undo update, Clear data.
 *
 * The one owner: every way of installing (the APK screen, the file list, bundles, the Locker, an APK
 * inside a zip) reaches [install] through `installFromLocker` and `installSplitBundle`, and the Apps
 * tab's Undo update and Clear data come here too.
 */
class AppJobs(private val graph: FiletGraph, private val scope: CoroutineScope) {

    val work = AppWork()

    private val app: Context get() = graph.app

    private val client get() = graph.elevated.client

    private val root: Boolean get() = (graph.elevated.state.value as? Elevated.State.On)?.root == true

    private class Installed(val versionName: String, val versionCode: Long, val debuggable: Boolean)

    private fun installed(pkg: String): Installed? = runCatching {
        val info = app.packageManager.getPackageInfo(pkg, 0)
        Installed(
            info.versionName.orEmpty(),
            info.longVersionCode,
            (info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_DEBUGGABLE != 0,
        )
    }.getOrNull()

    private fun launchable(pkg: String): String? = pkg.takeIf { app.packageManager.getLaunchIntentForPackage(it) != null }

    fun open(pkg: String) {
        val intent = app.packageManager.getLaunchIntentForPackage(pkg) ?: return
        runCatching { app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /**
     * Install [entries] of [node] through Elevated access, shown in the dialogue. An APK older than
     * the installed version asks first and goes back the way this phone can ([Downgrade.way]); a
     * newer one keeps Android's rollback. [after] runs once it is installed and gives lines to add
     * (an OBB placed). Runs in the caller's job, so Cancel stops the caller too.
     */
    suspend fun install(
        node: VNode,
        entries: List<String>,
        total: Long,
        open: suspend (String) -> Pair<InputStream, Long>?,
        /**
         * Whether the APK may be read for its name and version first. False for a Locker file (reading
         * one stages an unsealed copy) and for one with no plain path (reading it copies it whole).
         * Unread, an older version is found by `pm`'s refusal instead of asked about.
         */
        readable: Boolean = true,
        after: suspend () -> List<String> = { emptyList() },
    ) {
        // Up at once: reading a large APK's name and version takes a moment, and a press that shows
        // nothing for that moment is the bug this dialogue fixes.
        work.show(AppWork.Kind.INSTALL, "Installing " + node.name.substringBeforeLast('.'), AppWorkWords.sub(null, total), AppWork.Stage.Working("Reading the APK"))
        val info = if (!readable) null else withContext(Dispatchers.IO) { runCatching { graph.apkTools.inspect(node.path) }.getOrNull() }
        val label = info?.label?.takeIf { it.isNotBlank() } ?: node.name.substringBeforeLast('.')
        val pkg = info?.packageName?.takeIf { Downgrade.safePackage(it) }
        val had = pkg?.let { installed(it) }
        val sub = AppWorkWords.sub(info?.versionName, total)
        val kind = AppWork.Kind.INSTALL

        var way: Downgrade.Way? = null
        if (info != null && pkg != null && had != null && Downgrade.isOlder(info.versionCode, had.versionCode)) {
            if (pkg == app.packageName) {
                work.show(kind, "Couldn't install $label", sub, AppWork.Stage.Failed("Filet can't take itself back a version."))
                return
            }
            val w = Downgrade.way(had.debuggable, root)
            if (!work.ask(kind, "Go back to ${info.versionName}?", sub, DowngradeWords.ask(label, had.versionName, w))) return
            way = w
        }
        val back = way != null
        val title = if (back) "Going back to ${info?.versionName}" else "Installing $label"
        work.show(kind, title, sub, AppWork.Stage.Copying(0, total))
        val job = currentCoroutineContext()[Job]
        work.cancel = { job?.cancel() }
        val started = android.os.SystemClock.elapsedRealtime()

        val chosen = way
        val before: (suspend () -> String?)? =
            if (pkg != null && (chosen == Downgrade.Way.KEEP_DATA_ROOT || chosen == Downgrade.Way.LOSE_DATA)) {
                suspend { setAside(pkg, data = chosen == Downgrade.Way.KEEP_DATA_ROOT) }
            } else {
                null
            }
        val options = ElevatedInstall.Options(
            rollback = !back && info != null && Downgrade.keepsRollback(info.versionCode, had?.versionCode),
            downgrade = way == Downgrade.Way.KEEP_DATA_DEBUGGABLE,
            total = total,
            beforeInstall = before,
            onStep = { s ->
                when (s) {
                    is ElevatedInstall.Step.Copying -> work.step(AppWork.Stage.Copying(s.done, s.total))
                    ElevatedInstall.Step.Installing -> {
                        work.cancel = null
                        work.step(AppWork.Stage.Working("Installing"))
                    }
                }
            },
        )
        val result = try {
            withContext(Dispatchers.IO) {
                SplitInstall.install(app, label, entries, elevated = options, open = open)
            }
        } catch (e: CancellationException) {
            work.close()
            throw e
        }
        when (result) {
            is SplitInstall.Result.Installed -> {
                val lines = ArrayList<String>()
                lines += (if (back) "Went back in " else "Installed in ") + AppWorkWords.took(android.os.SystemClock.elapsedRealtime() - started)
                when (way) {
                    Downgrade.Way.KEEP_DATA_DEBUGGABLE -> lines += "Its data was kept"
                    Downgrade.Way.KEEP_DATA_ROOT -> {
                        work.step(AppWork.Stage.Working("Putting its data back"))
                        val ran = withContext(Dispatchers.IO) { runCatching { client.shell(Downgrade.putBackScript(pkg!!)) }.getOrNull() }
                        lines += if (ran?.out?.contains("restored") == true) "Its data was kept"
                        else "Its data couldn't be put back: ${ran?.why ?: "no answer"}. A copy is in ${Downgrade.keepDir(pkg!!)}"
                    }
                    Downgrade.Way.LOSE_DATA -> {
                        withContext(Dispatchers.IO) { runCatching { client.exec(listOf("rm", "-rf", Downgrade.keepDir(pkg!!))) } }
                        lines += "Its data was deleted"
                    }
                    null -> if (options.rollback && pkg != null) {
                        val kept = withContext(Dispatchers.IO) { Downgrade.rollbackFor(client, pkg) } != null
                        if (kept) lines += "Its update can be undone from Apps"
                    }
                }
                lines += after()
                val doneTitle = if (back) "$label is back to ${info?.versionName}" else "Installed $label"
                work.end(doneTitle, AppWork.Stage.Done(lines, opens = pkg?.let { launchable(it) }))
            }
            is SplitInstall.Result.Failed -> {
                var why = result.why.removePrefix("Couldn't install $label: ")
                if (way == Downgrade.Way.KEEP_DATA_ROOT || way == Downgrade.Way.LOSE_DATA) {
                    // The newer one was uninstalled before this failed: put it back as it was.
                    work.step(AppWork.Stage.Working("Putting the version you had back"))
                    why += withContext(Dispatchers.IO) { putBackHad(pkg!!, data = way == Downgrade.Way.KEEP_DATA_ROOT) }
                }
                work.end(if (back) "Couldn't go back to ${info?.versionName}" else "Couldn't install $label", AppWork.Stage.Failed(why))
            }
            SplitInstall.Result.Handed -> work.close()
        }
    }

    /**
     * Going back without `-d`: the installed version's APKs set aside (and with root its data),
     * then uninstalled. Null when it may go on. Too late to cancel from here.
     */
    private suspend fun setAside(pkg: String, data: Boolean): String? {
        work.cancel = null
        work.step(AppWork.Stage.Working(if (data) "Setting its data aside" else "Uninstalling the newer version"))
        return withContext(Dispatchers.IO) {
            val kept = runCatching { client.shell(Downgrade.keepScript(pkg, data)) }.getOrElse { return@withContext it.message ?: "Elevated access didn't answer" }
            if (!kept.out.contains("kept")) {
                if (data) runCatching { client.shell(Downgrade.undoKeepScript(pkg)) }
                return@withContext "Couldn't set it aside: " + kept.why
            }
            val gone = runCatching { client.exec(listOf("pm", "uninstall", pkg)) }.getOrNull()
            if (gone == null || !PmWords.success(gone.out)) {
                runCatching { client.shell(Downgrade.undoKeepScript(pkg)) }
                return@withContext "Couldn't uninstall the newer version: " + (gone?.why ?: "no answer")
            }
            null
        }
    }

    /** The older version wouldn't install: the one set aside goes back, with its data under root. Words to add to why. */
    private fun putBackHad(pkg: String, data: Boolean): String {
        val back = runCatching { client.shell(Downgrade.reinstallKeptScript(pkg)) }.getOrNull()
        if (back == null || !PmWords.success(back.out)) return ". The version you had couldn't be put back; its APKs are in ${Downgrade.keepDir(pkg)}"
        if (!data) {
            runCatching { client.exec(listOf("rm", "-rf", Downgrade.keepDir(pkg))) }
            return ". The version you had is back, without its data"
        }
        val restored = runCatching { client.shell(Downgrade.putBackScript(pkg)) }.getOrNull()
        return if (restored?.out?.contains("restored") == true) ". The version you had is back, with its data"
        else ". The version you had is back; its data is in ${Downgrade.keepDir(pkg)}"
    }

    /** The rollback that undoes [pkg]'s update, when Elevated access runs and Android keeps one. */
    suspend fun rollbackFor(pkg: String): Downgrade.Rollback? =
        if (!graph.elevated.running) null else withContext(Dispatchers.IO) { Downgrade.rollbackFor(client, pkg) }

    fun undoUpdate(pkg: String, label: String) {
        scope.launch {
            val rb = rollbackFor(pkg)
            if (rb == null) {
                work.say("Android no longer keeps the version before $label's update")
                return@launch
            }
            val now = installed(pkg)?.versionName
            val sub = now?.let { "Version $it" }
            val ask = AppWork.Stage.Ask(
                body = "It goes back to the version before, with its data as it was then.",
                warn = "What it saved since the update is lost.",
                confirm = "Undo update",
                danger = false,
            )
            if (!work.ask(AppWork.Kind.UNDO, "Undo $label's update?", sub, ask)) return@launch
            work.show(AppWork.Kind.UNDO, "Undoing $label's update", sub, AppWork.Stage.Working("Going back"))
            val why = withContext(Dispatchers.IO) { Downgrade.undo(client, rb) }
            if (why == null) {
                val back = installed(pkg)?.versionName
                graph.elevated.record("Undid $label's update", listOfNotNull(now, back).joinToString(" → "), false)
                work.end(
                    if (back != null) "$label is back to $back" else "Undid $label's update",
                    AppWork.Stage.Done(listOf("Its data is as it was before the update"), opens = launchable(pkg)),
                )
            } else {
                graph.elevated.record("Couldn't undo $label's update", why, true)
                work.end("Couldn't undo $label's update", AppWork.Stage.Failed(why))
            }
        }
    }

    /** Clear data: the question, then Clearing, then Cleared, in the one dialogue. */
    fun clearData(pkg: String, label: String) {
        scope.launch {
            val size = withContext(Dispatchers.IO) { dev.niccc2007.filet.vfs.provider.elevated.AppStats.dataBytes(app, pkg) }
            val sub = size?.let { humanSize(it) }
            val ask = AppWork.Stage.Ask(
                body = "Its sign-in, settings and downloads on this phone are deleted. This can't be undone.",
                warn = null,
                confirm = "Clear data",
                danger = true,
            )
            if (!work.ask(AppWork.Kind.CLEAR, "Clear $label's data?", sub, ask)) return@launch
            work.show(AppWork.Kind.CLEAR, "Clearing $label's data", sub, AppWork.Stage.Working("Clearing"))
            val why = AppPowers.clearData(app, pkg, label)
            if (why == null) {
                work.end("Cleared $label's data", AppWork.Stage.Done(listOf(if (size != null) "Freed ${humanSize(size)}" else "Its data is gone")))
            } else {
                work.end("Couldn't clear $label's data", AppWork.Stage.Failed(why))
            }
        }
    }
}

/** The going-back question's words for each way, pure for the tests. */
object DowngradeWords {
    fun ask(label: String, installed: String, way: Downgrade.Way): AppWork.Stage.Ask = when (way) {
        Downgrade.Way.KEEP_DATA_DEBUGGABLE -> AppWork.Stage.Ask(
            body = "$label $installed is installed. This is an older version. Its data is kept.",
            warn = null,
            confirm = "Go back",
            danger = false,
        )
        Downgrade.Way.KEEP_DATA_ROOT -> AppWork.Stage.Ask(
            body = "$label $installed is installed. With root, its data is set aside and put back after.",
            warn = "An older version may not read data a newer one wrote, and can crash or reset itself.",
            confirm = "Go back",
            danger = false,
        )
        Downgrade.Way.LOSE_DATA -> AppWork.Stage.Ask(
            body = "$label $installed is installed. Android puts an older one on only after uninstalling it.",
            warn = "Its data on this phone is deleted: sign-in, settings and downloads.",
            confirm = "Uninstall and go back",
            danger = true,
        )
    }
}
