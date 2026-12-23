package dev.niccc2007.filet.elevated

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import dev.niccc2007.filet.FiletGraph
import dev.niccc2007.filet.apk.AppIcons
import dev.niccc2007.filet.apk.AppWork
import dev.niccc2007.filet.apk.AppWorkWords
import dev.niccc2007.filet.apk.ComingBack
import dev.niccc2007.filet.apk.InstallCase
import dev.niccc2007.filet.apk.InstallEvents
import dev.niccc2007.filet.apk.SplitInstall
import dev.niccc2007.filet.perms.Perms
import dev.niccc2007.filet.perms.grantIntentFor
import dev.niccc2007.filet.transfer.DoneNote
import dev.niccc2007.filet.vfs.VNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream

/**
 * The app jobs, each from its question to its answer in the one [AppWork] dialogue: an install (and
 * going back a version, [Downgrade]), Undo update, Clear data.
 *
 * The one owner: every way of installing (the APK screen, the file list, bundles, the Locker, an APK
 * inside a zip) reaches [install] through `installFromLocker` and `installSplitBundle`, with or
 * without Elevated access, and the Apps tab's Undo update and Clear data come here too.
 *
 * Bug identified here: without Elevated access an APK was handed to Android with ACTION_VIEW, so
 * Filet showed nothing of its own, could not ask before replacing an app signed with another key,
 * and learned nothing of how the install ended. Every install now runs here; without Elevated
 * access it is a `PackageInstaller` session whose verdict comes back through [SplitInstall.Watch].
 */
class AppJobs(
    private val graph: FiletGraph,
    private val scope: CoroutineScope,
    /** Saves an installed app as a file and answers its name; told how far it is. See `AppExtracts.keep`. */
    private val saveApp: suspend (dev.niccc2007.filet.apk.InstalledApp, (Long, Long) -> Unit) -> String,
) {

    val work = AppWork(graph.ledger)

    private val app: Context get() = graph.app

    private val client get() = graph.elevated.client

    private val root: Boolean get() = (graph.elevated.state.value as? Elevated.State.On)?.root == true

    /** Filet came to the front: the one signal a wait on Android's own screens ends or checks on. */
    private val resumed = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    /** Called when Filet's window is back in front (its Activity resumed). */
    fun cameBack() {
        resumed.tryEmit(Unit)
    }

    private class Installed(val versionName: String, val versionCode: Long, val debuggable: Boolean)

    private fun installed(pkg: String): Installed? = runCatching {
        val info = app.packageManager.getPackageInfo(pkg, 0)
        Installed(
            info.versionName.orEmpty(),
            info.longVersionCode,
            (info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_DEBUGGABLE != 0,
        )
    }.getOrNull()

    /** [pkg] as the Apps tab lists it, for saving it. */
    private fun asInstalled(pkg: String, label: String): dev.niccc2007.filet.apk.InstalledApp {
        val info = app.packageManager.getPackageInfo(pkg, 0)
        val on = checkNotNull(info.applicationInfo) { "Android doesn't say where it is." }
        val parts = on.splitSourceDirs?.toList().orEmpty()
        return dev.niccc2007.filet.apk.InstalledApp(
            pkg, label, info.versionName.orEmpty(), info.longVersionCode, on.sourceDir, parts,
            system = on.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            // Saving measures the files itself.
            sizeBytes = 0L,
        )
    }

    private fun launchable(pkg: String): String? = pkg.takeIf { app.packageManager.getLaunchIntentForPackage(it) != null }

    fun open(pkg: String) {
        val intent = app.packageManager.getLaunchIntentForPackage(pkg) ?: return
        // other apps say no all the time
        runCatching { app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /**
     * Install [entries] of [node] through Elevated access, shown in the dialogue. An APK older than
     * the installed version asks first and goes back the way this phone can ([Downgrade.way]); a
     * newer one keeps Android's rollback. [after] runs once it is installed, as the step called
     * [afterStep], and gives lines to add (an OBB placed). Runs in the caller's job, so Cancel stops
     * the caller too.
     *
     * Without Elevated access the same dialogue runs the install through Android's installer
     * ([viaInstaller]). [streamed] is called once every byte is in the install session (or the
     * install is over): a Locker held open for the read can let go then, instead of staying open
     * for as long as somebody takes to answer Android's screen.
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
        afterStep: String? = null,
        after: suspend () -> List<String> = { emptyList() },
        streamed: () -> Unit = {},
    ) {
        // Begun again where Elevated access was set up at the question: everything is read and worked out
        // afresh, and asked with what is true now.
        while (!installOnce(node, entries, total, open, readable, afterStep, after, streamed)) Unit
    }

    /** False when it is to be begun again, by the other route. */
    private suspend fun installOnce(
        node: VNode,
        entries: List<String>,
        total: Long,
        open: suspend (String) -> Pair<InputStream, Long>?,
        readable: Boolean,
        afterStep: String?,
        after: suspend () -> List<String>,
        streamed: () -> Unit,
    ): Boolean {
        val size = AppWorkWords.size(total)
        val file = node.name.substringBeforeLast('.')
        val elevated = graph.elevated.running
        // Up at once: reading a large APK's name and version takes a moment, and a press that shows
        // nothing for that moment is the bug this dialogue fixes.
        val run = work.begin(
            AppWork.Kind.INSTALL, AppWork.App(file, size = size),
            strip = if (elevated) AppWork.Strip.ELEVATED else AppWork.Strip.INSTALLER,
            from = node.path.toString(),
        )
        run.start("Installing $file", listOf(READ, if (elevated) COPY else COPY_INSTALLER, INSTALL), currentCoroutineContext()[Job], from = node.path.toString())
        return try {
            if (elevated) {
                run.step(READ, stoppable = true)
                viaElevated(run, node, entries, total, open, readable, afterStep, after, size, file, streamed)
                true
            } else {
                viaInstaller(run, node, entries, total, open, readable, after, size, file, streamed)
            }
        } catch (e: CancellationException) {
            run.gone()
            throw e
        }
    }

    private suspend fun viaElevated(
        run: AppWork.Run,
        node: VNode,
        entries: List<String>,
        total: Long,
        open: suspend (String) -> Pair<InputStream, Long>?,
        readable: Boolean,
        afterStep: String?,
        after: suspend () -> List<String>,
        size: String?,
        file: String,
        streamed: () -> Unit,
    ) {
        // do you even live here
        val info = if (!readable) null else withContext(Dispatchers.IO) { runCatching { graph.apkTools.inspect(node.path) }.getOrNull() }
        val label = info?.label?.takeIf { it.isNotBlank() } ?: file
        val pkg = info?.packageName?.takeIf { Downgrade.safePackage(it) }
        val had = pkg?.let { installed(it) }
        val icon = (if (info == null) null else runCatching { graph.apkTools.icon(node.path, ICON_PX) }.getOrNull())
            ?: pkg?.takeIf { had != null }?.let { AppIcons.of(app, it, ICON_PX) }
        val about = AppWork.App(label, icon, was = had?.versionName, now = info?.versionName?.takeIf { it.isNotBlank() }, size = size)
        run.about(about, label, "Installing $label")

        val read = if (!readable) null else runCatching { graph.apkTools.installRead(node.path) }.getOrNull()
        read?.let { r -> InstallCase.cant(r.apk, r.phone) }?.let { why ->
            run.cant(label, "Can't install $label", InstallCase.cantLine(why), InstallCase.cantBody(label, why))
            return
        }
        var way: Downgrade.Way? = null
        // Deleting was picked where it needn't be: the version there is now is saved then too.
        var saveFirst = false
        // Bug identified here: only an older version was asked about on this route, so an app signed
        // with another key went straight to `pm`, which refused it. It is asked about and uninstalled
        // like the other route's; a copy of it is kept meanwhile and put back if this one won't go on.
        val otherKey = pkg != null && had != null && read != null && InstallCase.kind(read.apk, read.installed, read.phone) == InstallCase.Kind.OTHER_KEY
        if (otherKey) {
            if (pkg == app.packageName) {
                run.failed("Couldn't install", "Couldn't install $label", "Filet can't uninstall itself to put another version over it.")
                return
            }
            run.strip(AppWork.Strip.SIGNATURE)
            val mine = filetsKey()?.let { it in read!!.apk.signers } == true
            if (!run.ask(label, InstallWords.otherKey(label, mine))) return
            way = Downgrade.Way.LOSE_DATA
        } else if (info != null && pkg != null && had != null && Downgrade.isOlder(info.versionCode, had.versionCode)) {
            if (pkg == app.packageName) {
                run.failed("Couldn't install", "Couldn't install $label", "Filet can't take itself back a version.")
                return
            }
            val w = Downgrade.way(had.debuggable, root, android.os.Build.VERSION.SDK_INT)
            val picked = run.choose("Go back to ${info.versionName}?", DowngradeWords.ask(label, had.versionName, w, android.os.Build.VERSION.RELEASE)) ?: return
            way = DowngradeWords.picked(w, picked)
            saveFirst = way != w
        }
        // Kept across a refusal: saved once, it isn't saved again.
        var saved: String? = null
        while (true) {
            val back = way != null && !otherKey
            val put = if (back) "$INSTALL ${info?.versionName}" else INSTALL
            val by = way
            val save = (by?.asShell == true || saveFirst) && saved == null
            val saving = "Save ${had?.versionName.orEmpty()}".trim()
            val uninstalls = way == Downgrade.Way.KEEP_DATA_ROOT || way == Downgrade.Way.LOSE_DATA
            val aside = when (by) {
                Downgrade.Way.KEEP_DATA_ROOT -> "Set its data aside"
                else -> "Uninstall ${had?.versionName.orEmpty()}".trim()
            }
            if (back) run.about(about, label, "Going back to $label ${info?.versionName}")
            run.plan(
                listOfNotNull(COPY, saving.takeIf { save }, aside.takeIf { uninstalls }, put, DATA_BACK.takeIf { way == Downgrade.Way.KEEP_DATA_ROOT }, afterStep),
            )
            run.step(COPY, stoppable = true)
            run.moved(0, total)
            val started = android.os.SystemClock.elapsedRealtime()

            val before: (suspend () -> String?)? =
                if (pkg != null && (save || uninstalls)) {
                    suspend {
                        // The way back, should the older one not do: the newer goes on over it again.
                        val why = if (!save) null else {
                            run.step(saving, stoppable = true)
                            try {
                                saved = saveApp(asInstalled(pkg, label)) { done, of -> run.moved(done, of) }
                                null
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                "${had?.versionName.orEmpty()} couldn't be saved first, so nothing was changed: ${dev.niccc2007.filet.ops.FileOperations.readable(e)}"
                            }
                        }
                        if (why == null && uninstalls) {
                            run.step(aside)
                            setAside(pkg, data = way == Downgrade.Way.KEEP_DATA_ROOT)
                        } else {
                            why
                        }
                    }
                } else {
                    null
                }
            val options = ElevatedInstall.Options(
                rollback = way == null && info != null && Downgrade.keepsRollback(info.versionCode, had?.versionCode),
                downgrade = by == Downgrade.Way.KEEP_DATA_DEBUGGABLE || by?.asShell == true,
                total = total,
                beforeInstall = before,
                // This job's row in Activity says it; a line beside it would say it twice.
                record = false,
                onStep = { s ->
                    when (s) {
                        is ElevatedInstall.Step.Copying -> run.moved(s.done, s.total)
                        ElevatedInstall.Step.Installing -> run.step(put)
                    }
                },
            )
            val result = withContext(Dispatchers.IO) {
                SplitInstall.install(app, label, entries, elevated = options, open = open)
            }
            if (by == Downgrade.Way.KEEP_DATA_TRY) {
                val why = (result as? SplitInstall.Result.Failed)?.why
                dev.niccc2007.filet.log.FiletLog.i("elevated", Downgrade.tried(android.os.Build.VERSION.RELEASE, android.os.Build.VERSION.SDK_INT, android.os.Build.MANUFACTURER, why))
            }
            // This phone doesn't take it that way. Nothing has changed, so it can still be asked about.
            if (result is SplitInstall.Result.Failed && Downgrade.refused(by, result.why)) {
                run.stumbled()
                if (!run.ask("Go back to ${info?.versionName}?", DowngradeWords.refused(label, had?.versionName.orEmpty(), android.os.Build.VERSION.RELEASE))) {
                    streamed()
                    return
                }
                way = Downgrade.Way.LOSE_DATA
                continue
            }
            streamed()
            when (result) {
                is SplitInstall.Result.Installed -> {
                    val lines = ArrayList<String>()
                    lines += "Installed in " + AppWorkWords.took(android.os.SystemClock.elapsedRealtime() - started)
                    when (way) {
                        Downgrade.Way.KEEP_DATA_DEBUGGABLE -> lines += "Its data was kept"
                        Downgrade.Way.KEEP_DATA_SHELL, Downgrade.Way.KEEP_DATA_TRY -> lines += "Its data was kept"
                        Downgrade.Way.KEEP_DATA_ROOT -> {
                            run.step(DATA_BACK)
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
                    saved?.let { lines += "${had?.versionName.orEmpty()} is saved in ${dev.niccc2007.filet.apk.InstalledApps.FOLDER}: $it" }
                    afterStep?.let { run.step(it) }
                    lines += after()
                    run.done(
                        title = if (back) "Back to ${info?.versionName}" else "Installed",
                        said = if (back) "$label is back to ${info?.versionName}" else "Installed $label",
                        lines = lines,
                        opens = pkg?.let { launchable(it) },
                    )
                }
                is SplitInstall.Result.Failed -> {
                    var why = result.why.removePrefix("Couldn't install $label: ")
                    if (uninstalls && pkg != null && installed(pkg) == null) {
                        // The newer one was uninstalled before this failed: put it back as it was.
                        run.stumbled()
                        run.step("Put ${had?.versionName.orEmpty()} back")
                        why += withContext(Dispatchers.IO) { putBackHad(pkg, data = way == Downgrade.Way.KEEP_DATA_ROOT) }
                    }
                    run.failed(
                        title = if (back) "Couldn't go back" else "Couldn't install",
                        said = if (back) "Couldn't take $label back to ${info?.versionName}" else "Couldn't install $label",
                        why = why,
                    )
                }
                SplitInstall.Result.Handed -> run.gone()
            }
            return
        }
    }

    // ---- Through Android's own installer ---------------------------------------------------------

    private fun canInstall(): Boolean =
        android.os.Build.VERSION.SDK_INT < 26 || app.packageManager.canRequestPackageInstalls()

    /** Filet's own signing key as the installed-app comparison writes it, or null when Filet has made none yet. Never creates one. */
    private fun filetsKey(): String? = runCatching {
        graph.signingKeys.defaultAlias?.let { graph.signingKeys.loadFromAndroidKeystore(it) }?.sha256?.replace(":", "")?.lowercase()
    }.getOrNull()

    private fun isInstalled(pkg: String): Boolean = installed(pkg) != null

    private sealed interface Verdict {
        data object Done : Verdict
        data object Cancelled : Verdict
        data class Failed(val why: String) : Verdict
    }

    private sealed interface Signal {
        data class Event(val event: InstallEvents.Event) : Signal
        data object Back : Signal
        data class Settled(val gen: Int) : Signal
    }

    /**
     * The install through Android's own installer, in the same dialogue as Elevated access's: the
     * permission, the read, the one question when the app is signed with another key or is newer,
     * the uninstall that question asks for, the copy into the session, and Android's confirm.
     * What each case does is [InstallCase.kind]'s; this is the plumbing around it.
     */
    private suspend fun viaInstaller(
        run: AppWork.Run,
        node: VNode,
        entries: List<String>,
        total: Long,
        open: suspend (String) -> Pair<InputStream, Long>?,
        readable: Boolean,
        after: suspend () -> List<String>,
        size: String?,
        file: String,
        streamed: () -> Unit,
    ): Boolean {
        var over = true
        try {
            over = installerFlow(run, node, entries, total, open, readable, after, size, file, streamed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            run.failed("Couldn't install", "Couldn't install $file", e.message ?: "something went wrong")
        } finally {
            // Whatever ended it, the Locker has nothing more to give; begun again, it has.
            if (over) streamed()
        }
        return over
    }

    /** How a question with an offer ended. */
    private enum class Answered { YES, NO, ELEVATED }

    /**
     * Ask, and take Elevated access coming on meanwhile for what it is: the question is withdrawn, to
     * be asked again with what is true then. A set-up that was given up leaves it as it is.
     */
    private suspend fun askOrElevated(run: AppWork.Run, title: String, ask: AppWork.Stage.Ask): Answered {
        if (ask.offer == null) return if (run.ask(title, ask)) Answered.YES else Answered.NO
        return coroutineScope {
            val watch = launch {
                graph.elevated.state.first { it is Elevated.State.On }
                // It may have come on before the question was up.
                while (!run.withdraw()) delay(50)
            }
            val yes = run.ask(title, ask)
            watch.cancel()
            if (yes) Answered.YES else if (run.withdrawn) Answered.ELEVATED else Answered.NO
        }
    }

    private suspend fun installerFlow(
        run: AppWork.Run,
        node: VNode,
        entries: List<String>,
        total: Long,
        open: suspend (String) -> Pair<InputStream, Long>?,
        readable: Boolean,
        after: suspend () -> List<String>,
        size: String?,
        file: String,
        streamed: () -> Unit,
    ): Boolean {
        if (!canInstall() && !grantPermission(run, file)) return true
        run.step(READ, stoppable = true)
        val read = if (!readable) null else graph.apkTools.installRead(node.path)
        val label = read?.label?.takeIf { it.isNotBlank() } ?: file
        val pkg = read?.packageName?.takeIf { Downgrade.safePackage(it) }
        val had = read?.installed
        val icon = (if (read == null) null else runCatching { graph.apkTools.icon(node.path, ICON_PX) }.getOrNull())
            ?: pkg?.takeIf { had != null }?.let { AppIcons.of(app, it, ICON_PX) }
        val was = had?.let { InstallCase.version(it.versionName, it.versionCode) }
        val now = read?.apk?.let { InstallCase.version(it.versionName, it.versionCode) }
        val about = AppWork.App(label, icon, was = was, now = now, size = size)
        run.about(about, label, "Installing $label")

        val kind = read?.let { InstallCase.kind(it.apk, it.installed, it.phone) }
        if (kind == InstallCase.Kind.CANT) {
            val why = InstallCase.cant(read!!.apk, read.phone)!!
            run.cant(label, "Can't install $label", InstallCase.cantLine(why), InstallCase.cantBody(label, why))
            return true
        }
        val uninstalls = kind == InstallCase.Kind.OTHER_KEY || kind == InstallCase.Kind.OLDER
        if (uninstalls && pkg == app.packageName) {
            run.failed("Couldn't install", "Couldn't install $label", "Filet can't uninstall itself to put another version over it.")
            return true
        }
        if (kind == InstallCase.Kind.OTHER_KEY) {
            run.strip(AppWork.Strip.SIGNATURE)
            val mine = filetsKey()?.let { it in read!!.apk.signers } == true
            if (!run.ask(label, InstallWords.otherKey(label, mine))) return true
        } else if (kind == InstallCase.Kind.OLDER) {
            val debuggable = pkg?.let { installed(it) }?.debuggable == true
            val rooted = withContext(Dispatchers.IO) { dev.niccc2007.filet.vfs.provider.RootProvider.looksRooted() }
            val sdk = android.os.Build.VERSION.SDK_INT
            val offer = Downgrade.worthSetup(graph.elevated.running, debuggable, rooted, sdk)
            val ask = DowngradeWords.ask(label, was.orEmpty(), Downgrade.Way.LOSE_DATA, android.os.Build.VERSION.RELEASE)
                .copy(offer = if (offer) DowngradeWords.keepInstead(Downgrade.onlyRoot(debuggable, sdk)) else null)
            when (askOrElevated(run, "Go back to $now?", ask)) {
                Answered.YES -> Unit
                Answered.NO -> return true
                Answered.ELEVATED -> return false
            }
        }

        val put = if (kind == null || kind == InstallCase.Kind.NEW) INSTALL else "$INSTALL $now"
        val gone = "$UNINSTALL ${was.orEmpty()}".trim()
        fun steps(uninstall: Boolean) = listOfNotNull(gone.takeIf { uninstall }, COPY_INSTALLER, put)
        run.plan(steps(uninstalls))

        if (uninstalls && pkg != null) {
            // The app is about to go: be sure the file can still be read once it has.
            val probe = open(entries.first())
            if (probe == null) {
                run.failed("Couldn't install", "Couldn't install $label", "Filet couldn't read ${entries.first()}, so nothing was uninstalled.")
                return true
            }
            runCatching { probe.first.close() }
            while (true) {
                run.step(gone, stoppable = true)
                val verdict = answered(
                    run,
                    start = { w -> SplitInstall.uninstall(app, pkg, w) ?: SplitInstall.Result.Handed },
                    busy = { _ -> if (isInstalled(pkg)) false else null },
                    handed = {},
                )
                when (verdict) {
                    Verdict.Done -> break
                    Verdict.Cancelled -> if (!run.retry(CANCELLED_THERE, steps(true))) return true
                    is Verdict.Failed -> {
                        run.failed("Couldn't install", "Couldn't install $label", "Couldn't uninstall the installed version: ${verdict.why}")
                        return true
                    }
                }
            }
        }

        while (true) {
            run.step(COPY_INSTALLER, stoppable = true)
            run.moved(0, total)
            val started = android.os.SystemClock.elapsedRealtime()
            val verdict = answered(
                run,
                start = { w ->
                    withContext(Dispatchers.IO) {
                        SplitInstall.install(app, label, entries, watch = w, total = total, progress = { d, t -> run.moved(d, t) }, open = open)
                    }
                },
                busy = { w -> SplitInstall.sessionBusy(app, w.session) },
                handed = {
                    streamed()
                    run.step(put, stoppable = true)
                },
            )
            when (verdict) {
                Verdict.Done -> {
                    val lines = ArrayList<String>()
                    lines += "Installed in " + AppWorkWords.took(android.os.SystemClock.elapsedRealtime() - started)
                    if (uninstalls) lines += "Its data was deleted"
                    lines += after()
                    run.done(
                        title = if (kind == InstallCase.Kind.OLDER) "Back to $now" else "Installed",
                        said = if (kind == InstallCase.Kind.OLDER) "$label is back to $now" else "Installed $label",
                        lines = lines,
                        opens = pkg?.let { launchable(it) },
                        seen = DoneNote.onScreen,
                    )
                    return true
                }
                Verdict.Cancelled -> if (!run.retry(CANCELLED_THERE, steps(false))) return true
                is Verdict.Failed -> {
                    run.failed("Couldn't install", "Couldn't install $label", verdict.why)
                    return true
                }
            }
        }
    }

    /**
     * Permission to install apps: asked, sent to Android's page for it, and checked again when
     * Filet is back in front. Still off asks again with the other wording; granted ticks a first
     * step and goes on by itself. False when it was declined or there is no page to send to.
     */
    private suspend fun grantPermission(run: AppWork.Run, title: String): Boolean {
        var still = false
        while (true) {
            if (!run.ask(title, InstallWords.permission(still))) return false
            // Listening before Settings opens: the return can't be missed.
            val opened = coroutineScope {
                val back = async(start = CoroutineStart.UNDISPATCHED) { resumed.first() }
                val ok = grantIntentFor(app, Perms.INSTALL_APPS).any { page ->
                    runCatching { app.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                }
                if (ok) back.await() else back.cancel()
                ok
            }
            if (!opened) {
                run.failed("Couldn't install", "Couldn't install $title", "This phone has no page for Install unknown apps. Turn it on for Filet in Settings > Apps.")
                return false
            }
            if (canInstall()) {
                run.did(GRANTED)
                return true
            }
            still = true
        }
    }

    /**
     * Something Android answers on its own screen: begun by [start] (which says at once whether it
     * could begin), then waited on until a verdict comes. Android's confirm is shown the moment it
     * is asked for; coming back to Filet with no verdict checks the screen is still there
     * ([ComingBack]) and offers to show it again. [handed] runs once it is in Android's hands.
     * Cancelled while waiting, the session is abandoned so no staged bytes are left.
     */
    private suspend fun answered(
        run: AppWork.Run,
        start: suspend (SplitInstall.Watch) -> SplitInstall.Result,
        busy: (SplitInstall.Watch) -> Boolean?,
        handed: () -> Unit,
    ): Verdict {
        val signals = Channel<Signal>(Channel.UNLIMITED)
        val watch = SplitInstall.Watch { signals.trySend(Signal.Event(it)) }
        var confirm: Intent? = null
        var gen = 0
        fun show(): Boolean = confirm?.let { c -> runCatching { app.startActivity(c) }.isSuccess } == true
        lateinit var again: () -> Unit
        again = { if (show()) run.waitingOn(ANDROID_SCREEN) else run.waitingOn(NO_SCREEN, again) }
        // Every child is ended with the wait: a pending settle must not hold the scope open.
        val kids = ArrayList<Job>()
        return try {
            coroutineScope {
                kids += launch(start = CoroutineStart.UNDISPATCHED) { resumed.collect { signals.trySend(Signal.Back) } }
                when (val began = start(watch)) {
                    is SplitInstall.Result.Failed -> { kids.forEach { it.cancel() }; return@coroutineScope Verdict.Failed(began.why) }
                    SplitInstall.Result.Installed -> { kids.forEach { it.cancel() }; return@coroutineScope Verdict.Done }
                    SplitInstall.Result.Handed -> handed()
                }
                var verdict: Verdict? = null
                while (verdict == null) {
                    when (val s = signals.receive()) {
                        is Signal.Event -> when (val e = s.event) {
                            is InstallEvents.Event.Pending -> {
                                confirm = e.confirm
                                again()
                            }
                            InstallEvents.Event.Success -> verdict = Verdict.Done
                            is InstallEvents.Event.Failed -> verdict = if (e.aborted) Verdict.Cancelled else Verdict.Failed(e.why)
                        }
                        Signal.Back -> {
                            val g = ++gen
                            kids += launch {
                                delay(ComingBack.SETTLE_MS)
                                signals.trySend(Signal.Settled(g))
                            }
                        }
                        is Signal.Settled -> if (s.gen == gen && ComingBack.decide(confirm != null, busy(watch)) == ComingBack.Look.STILL_OPEN) {
                            run.waitingOn(STILL_OPEN, again)
                        }
                    }
                }
                kids.forEach { it.cancel() }
                checkNotNull(verdict)
            }
        } finally {
            kids.forEach { it.cancel() }
            InstallEvents.forget(watch)
            if (watch.session >= 0) SplitInstall.abandonSession(app, watch.session)
        }
    }

    /**
     * Going back without `-d`: the installed version's APKs set aside (and with root its data),
     * then uninstalled. Null when it may go on. Too late to cancel from here.
     */
    private suspend fun setAside(pkg: String, data: Boolean): String? {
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
                work.say(true, "Android no longer keeps the version before $label's update")
                return@launch
            }
            val had = installed(pkg)?.versionName
            val about = AppWork.App(label, AppIcons.of(app, pkg, ICON_PX), was = had)
            val run = work.begin(AppWork.Kind.UNDO, about)
            val ask = AppWork.Stage.Ask(
                body = "It goes back to the version before, with its data as it was then.",
                warn = "What it saved since the update is lost.",
                confirm = "Undo update",
                danger = false,
            )
            if (!run.ask("Undo $label's update?", ask)) return@launch
            run.start("Undoing $label's update", listOf("Put the version before back"), job = null)
            run.step("Put the version before back")
            val why = withContext(Dispatchers.IO) { Downgrade.undo(client, rb) }
            if (why == null) {
                val back = installed(pkg)?.versionName
                run.about(about.copy(now = back), label, "Undoing $label's update")
                run.done(
                    title = if (back != null) "Back to $back" else "Update undone",
                    said = if (back != null) "$label is back to $back" else "Undid $label's update",
                    lines = listOf("Its data is as it was before the update"),
                    opens = launchable(pkg),
                )
            } else {
                run.failed("Couldn't undo it", "Couldn't undo $label's update", why)
            }
        }
    }

    /** Clear data: the question, then Clearing, then Cleared, in the one dialogue. */
    fun clearData(pkg: String, label: String) {
        scope.launch {
            val size = withContext(Dispatchers.IO) { dev.niccc2007.filet.vfs.provider.elevated.AppStats.dataBytes(app, pkg) }?.let { AppWorkWords.size(it) }
            val run = work.begin(AppWork.Kind.CLEAR, AppWork.App(label, AppIcons.of(app, pkg, ICON_PX), now = installed(pkg)?.versionName, size = size))
            val ask = AppWork.Stage.Ask(
                body = "Its sign-in, settings and downloads on this phone are deleted. This can't be undone.",
                warn = null,
                confirm = "Clear data",
                danger = true,
            )
            if (!run.ask("Clear $label's data?", ask)) return@launch
            run.start("Clearing $label's data", listOf("Clear its data"), job = null)
            run.step("Clear its data")
            val why = AppPowers.clearData(app, pkg, label, record = false)
            if (why == null) {
                run.done("Data cleared", "Cleared $label's data", listOf(if (size != null) "Freed $size" else "Its data is gone"))
            } else {
                run.failed("Couldn't clear it", "Couldn't clear $label's data", why)
            }
        }
    }

    private companion object {
        const val READ = "Read the app"
        const val COPY = "Copy to the phone"
        const val COPY_INSTALLER = "Copy to the installer"
        const val UNINSTALL = "Uninstall"
        const val GRANTED = "Install unknown apps granted"
        const val ANDROID_SCREEN = "Confirm on Android's screen"
        const val STILL_OPEN = "Android's screen is still open"
        const val NO_SCREEN = "Android wouldn't show its screen"
        const val CANCELLED_THERE = "You cancelled on Android's screen"
        const val INSTALL = "Install"
        const val DATA_BACK = "Put its data back"

        /** The dialogue's icon is 46 dp: this is that at the densest screens, and no more. */
        const val ICON_PX = 192
    }
}

/** The going-back question's words for each way, pure for the tests. */
object DowngradeWords {
    const val KEEP = "Keep data"
    const val DELETE = "Delete data"

    /** Where the data can be kept, or may be, the question is a choice, and always opens on keeping it. [android]: this phone's version, as people know it. */
    fun ask(label: String, installed: String, way: Downgrade.Way, android: String): AppWork.Stage.Ask {
        val ask = words(label, installed, way, android)
        if (way == Downgrade.Way.LOSE_DATA) return ask
        val lose = words(label, installed, Downgrade.Way.LOSE_DATA, android)
        return ask.copy(
            choices = listOf(
                AppWork.Choice(KEEP, ask.body, ask.warn, ask.confirm, ask.danger),
                // Not Android's doing here, so not said to be: it goes because it was picked.
                AppWork.Choice(DELETE, "$label $installed is installed. It's uninstalled first, and $installed is saved.", lose.warn, lose.confirm, danger = true),
            ),
        )
    }

    /** Asked again after Android refused to keep the data: what happened first, then the question where it goes. */
    fun refused(label: String, installed: String, android: String): AppWork.Stage.Ask =
        ask(label, installed, Downgrade.Way.LOSE_DATA, android).let { it.copy(body = "Android $android refused to keep its data. Nothing was changed.\n${it.body}") }

    /** The way to go, asked with [way] and answered with choice [at]. */
    fun picked(way: Downgrade.Way, at: Int): Downgrade.Way = if (at == 1) Downgrade.Way.LOSE_DATA else way

    fun keepInstead(rootOnly: Boolean) = AppWork.Offer("Keep its data instead", "With Elevated access", "Set up", rootOnly)

    private fun words(label: String, installed: String, way: Downgrade.Way, android: String): AppWork.Stage.Ask = when (way) {
        Downgrade.Way.KEEP_DATA_DEBUGGABLE -> AppWork.Stage.Ask(
            body = "$label $installed is installed. This is an older version. Its data is kept.",
            warn = null,
            confirm = "Install",
            danger = false,
        )
        Downgrade.Way.KEEP_DATA_SHELL -> AppWork.Stage.Ask(
            body = "$label $installed is installed. Its data is kept, and $installed is saved first.",
            warn = "An older version may not read data a newer one wrote, and can crash or reset itself.",
            confirm = "Install",
            danger = false,
        )
        Downgrade.Way.KEEP_DATA_TRY -> AppWork.Stage.Ask(
            // PROSE OK: a question before an install that may be refused; what happens then is what is being agreed to.
            body = "$label $installed is installed. Android $android may refuse to keep its data. Filet tries, and if it's refused nothing changes and you're asked again.",
            warn = "An older version may not read data a newer one wrote, and can crash or reset itself.",
            confirm = "Try it",
            danger = false,
        )
        Downgrade.Way.KEEP_DATA_ROOT -> AppWork.Stage.Ask(
            body = "$label $installed is installed. With root, its data is set aside and put back after.",
            warn = "An older version may not read data a newer one wrote, and can crash or reset itself.",
            confirm = "Install",
            danger = false,
        )
        Downgrade.Way.LOSE_DATA -> AppWork.Stage.Ask(
            body = "$label $installed is installed. Android puts an older one on only after uninstalling it.",
            warn = "Its data on this phone is deleted: sign-in, settings and downloads.",
            confirm = "Uninstall and install",
            danger = true,
        )
    }
}

/** The install dialogue's questions for Android's own installer, pure for the tests. */
object InstallWords {
    /**
     * The permission to install apps, worded as Android words it. [still]: it was sent to
     * Settings and came back off, so the sentence says the install is blocked rather than asking again from the top.
     */
    fun permission(still: Boolean): AppWork.Stage.Ask = AppWork.Stage.Ask(
        body = if (still) {
            "**Install unknown apps** is still off for Filet, so Android blocks the install."
        } else {
            "Filet doesn't have the **Install unknown apps** permission. Android requires it before any app can install an APK."
        },
        warn = null,
        confirm = "Grant permission",
        danger = false,
    )

    /** The same app under another signing key: Android refuses it over the installed one, so it asks to delete that one first. [rebuilt]: the APK carries Filet's own key. */
    fun otherKey(label: String, rebuilt: Boolean): AppWork.Stage.Ask = AppWork.Stage.Ask(
        body = "The installed $label is signed with another key, so Android won't put this one over it." +
            if (rebuilt) " This one was rebuilt by Filet and carries Filet's key." else "",
        warn = "Uninstalling deletes its data on this phone: sign-in, settings and downloads.",
        confirm = "Uninstall and install",
        danger = true,
    )
}
