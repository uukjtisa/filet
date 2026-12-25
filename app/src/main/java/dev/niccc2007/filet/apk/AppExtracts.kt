package dev.niccc2007.filet.apk

import android.graphics.Bitmap
import dev.niccc2007.filet.FiletGraph
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.useWhole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Saving installed apps as files: the one owner of it, for one app or many.
 *
 * Bug identified here: an app made of several APKs was saved as a folder of them, which no installer
 * opens, Filet's own included. It is one bundle now, of the type that suits it ([BundleWrite.type]).
 *
 * One at a time, the rest waiting in Activity: they share one disk, so two at once are each half as
 * fast and neither's time left means anything. Nothing opens over the list. Each app has its own
 * row, whose steps are read from [steps] when the row is opened.
 */
class AppExtracts(
    private val graph: FiletGraph,
    private val scope: CoroutineScope,
    private val folder: VPath,
    private val ensureFolder: suspend (VPath) -> Unit,
    /** The last of those asked for ended, with what to say. */
    private val ended: (failed: Boolean, said: String) -> Unit,
) {
    private val lane = Mutex()

    private val _steps = MutableStateFlow<Map<Long, List<AppSteps.Step>>>(emptyMap())

    /** Each row's steps, by its id in the ledger. */
    val steps: StateFlow<Map<Long, List<AppSteps.Step>>> = _steps.asStateFlow()

    /** Apps waiting or being saved, by package: pressing one again doesn't save it twice. Main thread only. */
    private val busy = HashSet<String>()

    fun extract(apps: List<InstalledApp>) {
        val fresh = apps.filter { busy.add(it.packageName) }
        for (app in fresh) start(app, quiet = fresh.size > 1)
    }

    private fun start(app: InstalledApp, quiet: Boolean) {
        var id = -1L
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                lane.withLock { save(app, Row(id)) }.let { saved ->
                    graph.ledger.retitle(id, "Extracted ${app.label}", saved.name)
                    graph.ledger.finish(id, saved.note)
                    if (!quiet) ended(false, "Extracted ${app.label}")
                }
            } catch (e: CancellationException) {
                graph.ledger.cancel(id)
                throw e
            } catch (e: Throwable) {
                val why = dev.niccc2007.filet.ops.FileOperations.readable(e)
                FiletLog.w("apk", "extracting ${app.packageName} failed", e)
                _steps.update { it + (id to AppSteps.failed(it[id].orEmpty(), now(), why)) }
                graph.ledger.fail(id, why)
                ended(true, "Couldn't extract ${app.label}")
            } finally {
                withContext(NonCancellable + Dispatchers.Main) { busy -= app.packageName }
            }
        }
        id = graph.ledger.start(
            "Extracting ${app.label}", "to ${folder.name}",
            cancel = job, kind = JobKind.APK, waiting = true,
            runAgain = { extract(listOf(app)) },
        )
        job.invokeOnCompletion { scope.launch(Dispatchers.Main) { busy -= app.packageName } }
        job.start()
    }

    private class Saved(val name: String, val note: String)

    /** Who hears how a save goes: its own row, or the job it is a step of. */
    private interface Told {
        fun plan(steps: List<String>) = Unit
        fun replan(steps: List<String>) = Unit
        fun step(name: String) = Unit
        fun moved(name: String, done: Long, total: Long)
        fun landed(folder: VPath, to: VPath) = Unit
    }

    private inner class Row(private val id: Long) : Told {
        private fun steps(change: (List<AppSteps.Step>) -> List<AppSteps.Step>) = _steps.update { it + (id to change(it[id].orEmpty())) }
        override fun plan(steps: List<String>) = steps { AppSteps.plan(steps) }
        override fun replan(steps: List<String>) = steps { AppSteps.replan(it, steps) }
        override fun step(name: String) {
            steps { AppSteps.on(it, name, now()) }
            graph.ledger.progress(id, null, name)
        }
        override fun moved(name: String, done: Long, total: Long) =
            graph.ledger.progress(id, AppWorkWords.fraction(done, total), name, doneBytes = done, totalBytes = total)
        override fun landed(folder: VPath, to: VPath) {
            steps { AppSteps.ended(it, now()) }
            graph.ledger.landed(id, folder.toString(), listOf(to.toString() to false))
        }
    }

    /** Saves [app] as a step of another job, which says so itself: no row here. The file's name. */
    suspend fun keep(app: InstalledApp, moved: (Long, Long) -> Unit): String = lane.withLock {
        save(app, object : Told { override fun moved(name: String, done: Long, total: Long) = moved(done, total) }).name
    }

    private suspend fun save(app: InstalledApp, tell: Told): Saved = withContext(Dispatchers.IO) {
        val mine = currentCoroutineContext()[Job]
        var told = 0L
        fun step(name: String) {
            mine?.ensureActive()
            tell.step(name)
        }
        fun moved(name: String, done: Long, total: Long) {
            mine?.ensureActive()
            // not every byte needs an announcement
            if (now() - told < 100 && done < total) return
            told = now()
            tell.moved(name, done, total)
        }

        val several = app.split
        val copy = if (several) COPY_ALL else COPY_ONE
        tell.plan(listOf(READ, copy, CHECK_BUNDLE.takeIf { several } ?: CHECK_ONE))
        step(READ)
        val sources = (listOf(app.apkPath) + app.splitPaths).map(::File)
        val obbs = gameData(app.packageName)
        val type = BundleWrite.type(sources.size, !obbs.isNullOrEmpty())
        val check = if (type == "apk") CHECK_ONE else CHECK_BUNDLE
        tell.replan(listOfNotNull(copy, OBB.takeIf { type == "xapk" }, DETAILS.takeIf { type != "apk" }, check))
        val apkBytes = sources.sumOf { it.length() }
        val obbBytes = obbs.orEmpty().sumOf { it.second }
        ensureFolder(folder)
        val os = File(graph.vfs.osPath(folder) ?: throw IllegalStateException("Filet can't save in ${folder.name}."))
        check(os.usableSpace > apkBytes + obbBytes) { "Not enough space on the phone: ${humanSize(apkBytes + obbBytes)} needed." }

        val name = InstalledApps.folderNameFor(app) + "." + type
        val part = folder.child(".$name.part")
        try {
            step(copy)
            val buffer = ByteArray(256 * 1024)
            var done = 0L
            fun pour(from: InputStream, to: OutputStream, step: String, total: Long) = from.use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    to.write(buffer, 0, n)
                    done += n
                    moved(step, done, total)
                }
            }
            if (type == "apk") {
                graph.vfs.openWrite(part).useWhole { pour(graph.vfs.openRead(local(sources[0])), it, copy, apkBytes) }
            } else {
                ZipOutputStream(graph.vfs.openWrite(part).buffered()).use { zip ->
                    // APKs and game data are compressed already: packing them again costs time and saves nothing.
                    zip.setLevel(Deflater.NO_COMPRESSION)
                    fun entry(n: String, body: () -> Unit) { zip.putNextEntry(ZipEntry(n)); body(); zip.closeEntry() }
                    for (s in sources) {
                        val from = graph.vfs.openRead(local(s))
                        entry(s.name) { pour(from, zip, copy, apkBytes) }
                    }
                    if (type == "xapk") {
                        step(OBB)
                        done = 0
                        for ((path, _) in obbs.orEmpty()) {
                            val from = graph.vfs.openRead(path)
                            entry("Android/obb/${app.packageName}/${path.name}") { pour(from, zip, OBB, obbBytes) }
                        }
                    }
                    step(DETAILS)
                    val info = graph.app.packageManager.getApplicationInfo(app.packageName, 0)
                    val about = BundleWrite.App(
                        app.packageName, app.label, app.versionName, app.versionCode, info.minSdkVersion, info.targetSdkVersion,
                        // Android names each split's file after the split itself.
                        sources.mapIndexed { i, f -> BundleWrite.Apk(f.name, if (i == 0) null else f.name.removePrefix("split_").removeSuffix(".apk"), f.length()) },
                        obbs.orEmpty().map { (p, size) -> BundleWrite.Obb(p.name, "Android/obb/${app.packageName}/${p.name}", size) },
                    )
                    for ((n, text) in BundleWrite.details(about, type, System.currentTimeMillis())) entry(n) { zip.write(text.toByteArray()) }
                    AppIcons.of(graph.app, app.packageName, ICON_PX)?.let { icon -> entry("icon.png") { icon.compress(Bitmap.CompressFormat.PNG, 100, zip) } }
                }
            }
            step(check)
            check(readsBack(part, type, app, sources.size)) { "The saved file couldn't be read back, so it wasn't kept." }
            val to = folder.child(name)
            // Saving the same version again puts the new file in the old one's place.
            if (runCatching { graph.vfs.stat(to) }.getOrNull() != null) graph.vfs.delete(to)
            graph.vfs.rename(part, name)
            tell.landed(folder, to)
            graph.wrote(listOf(folder))
            Saved(name, if (obbs == null && several) "$name · game data not checked, Android/obb needs Elevated access" else name)
        } finally {
            // clean up after yourself for once
            withContext(NonCancellable) { runCatching { if (graph.vfs.stat(part) != null) graph.vfs.delete(part) } }
        }
    }

    /** Its game data files and their sizes; empty when it has none, null when Android wouldn't say. */
    private suspend fun gameData(pkg: String): List<Pair<VPath, Long>>? {
        val root = VPath.of("local", "/storage/emulated/0/Android/obb")
        return try {
            if (graph.vfs.list(root).none { it.name == pkg }) return emptyList()
            graph.vfs.list(root.child(pkg)).filter { !it.isDir && it.name.endsWith(".obb", true) }.map { it.path to it.size }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun readsBack(file: VPath, type: String, app: InstalledApp, apks: Int): Boolean {
        val os = File(graph.vfs.osPath(file) ?: return false)
        if (type == "apk") return graph.app.packageManager.getPackageArchiveInfo(os.path, 0)?.packageName == app.packageName
        return BundleReader.Zipped(os).use { BundleReader.read(it, "x.$type", BundleReader.phone(graph.app)) }
            .let { it.packageName == app.packageName && it.pieces.size == apks }
    }

    private fun local(f: File) = VPath.of("local", f.path)
    private fun now() = android.os.SystemClock.elapsedRealtime()

    companion object {
        const val READ = "Read the app"
        const val COPY_ONE = "Copy its APK"
        const val COPY_ALL = "Copy its APKs"
        const val OBB = "Copy the game data"
        const val DETAILS = "Write its details"
        const val CHECK_ONE = "Check the copy"
        const val CHECK_BUNDLE = "Check the bundle"
        private const val ICON_PX = 192
    }
}
