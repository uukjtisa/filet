package dev.niccc2007.filet.data

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import dev.niccc2007.filet.vfs.VPath
import java.io.File

/**
 * The one place in the app layer that holds a `java.io.File`.
 *
 * Rule R3 says everything above L0 talks only to the VFS, and that rule has exactly two
 * kinds of genuine exception:
 *
 * 1. **App-private working storage** - a script file, an APK working copy, a cached decode.
 *    These are not user data and never came from a user path; they belong to the process.
 * 2. **Android APIs that only accept a `File`** - `FileProvider`, `apksig`, `smali`. Nothing
 *    can be done about those, and pretending otherwise would mean a wrapper that lies.
 *
 * Concentrating both here is what keeps the rule enforceable: `tools/check-r3.mjs` allows a
 * short, reasoned list of files, and this is the app layer's whole entry on it. Everything
 * else goes through [dev.niccc2007.filet.vfs.Vfs].
 */
class AppFiles(private val context: Context) {

    /**
     * Where user scripts live.
     *
     * In the visible `Filet` folder rather than app-private storage, and that is a deliberate
     * change of behaviour: a script is somebody's WORK, and keeping it where uninstalling the
     * app silently destroys it - and where it cannot be backed up, copied to another phone, or
     * even looked at - was the wrong default for the one thing here that cannot be made again.
     * See `FiletStore.Area.disposable`.
     */
    val scriptsDir: File get() = FiletStore.dir(context, FiletStore.Area.SCRIPTS)

    /**
     * An APK's working copy: a folder named after the APK and marked with where it is.
     *
     * Bug identified here: the folder was found by the file's name alone. Two apps extracted to
     * their own folders are both `base.apk`, so they shared one, and rebuilding the second packed
     * the first one's code into it.
     */
    /**
     * Filet's app folder for working copies, `Android/data/<package>/files/APK workspace`.
     *
     * Decision: working copies go here unless the setting says shared storage, because a decompile
     * is tens of thousands of small files and shared storage takes each one through Android's media
     * filter: Argus (17,869 smali files) wrote in 412 s there and in 31 s on a direct mount, and 16
     * threads were no faster than 4. Android/data is the data partition mounted directly. It is
     * still Filet's to list and serve to the network drive; only other apps lose it, and an
     * uninstall takes it.
     */
    private fun apkWorkApp(): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, FiletStore.Area.APKWORK.folder).apply { runCatching { mkdirs() } }

    /** Where a new working copy goes, by the setting (`PrefKeys.APK_WORK_SHARED`). */
    private fun apkWorkHomeRoot(): File {
        val shared = runCatching {
            context.getSharedPreferences(PrefKeys.FILE, Context.MODE_PRIVATE).getBoolean(PrefKeys.APK_WORK_SHARED, false)
        }.getOrDefault(false)
        return if (shared) FiletStore.dir(context, FiletStore.Area.APKWORK) else apkWorkApp()
    }

    /** Every folder a working copy can be in: the app folder, then each place the cache setting allows. */
    fun apkWorkRoots(): List<File> =
        listOf(apkWorkApp()) + FiletStore.Location.entries.map { FiletStore.dir(context, FiletStore.Area.APKWORK, it) }

    private fun apkWorkName(apk: VPath): String {
        val d = java.security.MessageDigest.getInstance("SHA-256").digest(apk.toString().toByteArray())
        return apk.name.substringBeforeLast('.') + "-" + d.take(4).joinToString("") { "%02x".format(it) }
    }

    /** Where [apk]'s working copy goes when it is made now, by the setting. */
    fun apkWorkHome(apk: VPath): File = File(apkWorkHomeRoot(), apkWorkName(apk))

    /**
     * [apk]'s working copy: the one it has, wherever the setting was when it was made, or where a
     * new one goes. A copy is kept where it was made until it is decompiled again.
     */
    fun apkWorkDir(apk: VPath): File {
        val home = apkWorkHome(apk)
        if (File(home, WORK_STATE).isFile) return home
        return apkWorkRoots().map { File(it, apkWorkName(apk)) }.firstOrNull { File(it, WORK_STATE).isFile } ?: home
    }

    /** A cached copy of a file that a seeking API refuses to read as a stream. */
    fun playCache(name: String): File = File(FiletStore.dir(context, FiletStore.Area.PLAYBACK), name)

    /**
     * The same, for a copy of [source]: private when [source] is in the Locker or an open
     * encrypted archive (FiletStore.dirFor), and in a folder of its own named by [source]'s path.
     *
     * Bug identified here: copies were kept by file name alone and reused when the size matched,
     * so a song copied out of one archive was played again for another archive's file of the same
     * name and size. Files in a password-protected zip played without its password that way: the
     * player was handed the copy made earlier from an unprotected zip of the same folder, and the
     * protected file was never read.
     */
    fun playCache(name: String, source: VPath): File {
        val d = java.security.MessageDigest.getInstance("SHA-256").digest(source.toString().toByteArray())
        val own = File(FiletStore.dirFor(context, FiletStore.Area.PLAYBACK, source), d.take(6).joinToString("") { "%02x".format(it) })
        // make the folder. or don't. see if i care
        runCatching { own.mkdirs() }
        return File(own, name)
    }

    /**
     * A folder zipped to be sent with Filet Portal: a copy made to go somewhere else, so it sits
     * with the other copies, and the send deletes it when it ends. Private when [source] is in the
     * Locker, since the zip is its files unsealed. See FiletStore.dirFor.
     */
    fun portalStage(name: String, source: VPath): VPath =
        vpath(File(FiletStore.dirFor(context, FiletStore.Area.COPIES, source), "portal-$name"))

    /** Where a file shared INTO Filet lands before the user files it. */
    fun inboxCache(name: String): File = File(FiletStore.dir(context, FiletStore.Area.RECEIVED), name)

    /** [inboxCache] under [name], or `name (2)` and on when [name] is already there. See IncomingName.free. */
    fun newInboxFile(name: String): File = inboxCache(IncomingName.free(name) { inboxCache(it).exists() })

    fun scriptFile(id: String): File = File(scriptsDir, "$id.lua")

    /** Whether [path] is one of the scripts in [scriptsDir], and which: its name without `.lua`. */
    fun scriptIdOf(path: VPath): String? =
        path.takeIf { it.name.endsWith(".lua") && it.parent == vpath(scriptsDir) }?.name?.removeSuffix(".lua")

    /**
     * The scripts' run history, as text. App-private rather than beside the scripts: the Scripts
     * folder is one a person browses, and a history file in it would look like a script.
     */
    fun readScriptRuns(): String? =
        runCatching { File(context.filesDir, SCRIPT_RUNS).takeIf { it.isFile }?.readText() }.getOrNull()

    /**
     * The Nearby sends waiting for an answer, written down for the next start: no-backup storage,
     * because the list names phones on this network and must not travel to another phone in a
     * backup. Null when there is none.
     */
    fun readPushWaiting(): String? =
        runCatching { File(context.noBackupFilesDir, PUSH_WAITING).takeIf { it.isFile }?.readText() }.getOrNull()

    /**
     * Elevated access's adb identity: the key Filet pairs with Wireless debugging under, and its
     * certificate. In no-backup storage, so it never travels to another phone in a backup; a phone
     * pairs its own Filet.
     */
    fun readAdbIdentity(): Pair<ByteArray, ByteArray>? = runCatching {
        val dir = File(context.noBackupFilesDir, ADB_DIR)
        // lose this file and no update for you ever
        val key = File(dir, "key.pk8").takeIf { it.isFile }?.readBytes() ?: return@runCatching null
        val cert = File(dir, "cert.der").takeIf { it.isFile }?.readBytes() ?: return@runCatching null
        key to cert
    }.getOrNull()

    fun writeAdbIdentity(key: ByteArray, cert: ByteArray) {
        val dir = File(context.noBackupFilesDir, ADB_DIR).apply { mkdirs() }
        File(dir, "cert.der").writeBytes(cert)
        File(dir, "key.pk8").writeBytes(key)
    }

    /** [text] written beside and swapped in; null deletes the file. */
    fun writePushWaiting(text: String?) {
        runCatching {
            val f = File(context.noBackupFilesDir, PUSH_WAITING)
            if (text == null) {
                f.delete()
                return
            }
            val tmp = File(context.noBackupFilesDir, "$PUSH_WAITING.tmp")
            tmp.writeText(text)
            java.nio.file.Files.move(
                tmp.toPath(), f.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
        }
    }

    /** Written beside and swapped in, so a write cut short leaves the last history whole. */
    fun writeScriptRuns(text: String) {
        runCatching {
            val f = File(context.filesDir, SCRIPT_RUNS)
            val tmp = File(context.filesDir, "$SCRIPT_RUNS.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        }
    }

    /** Where Check keeps the damaged files it found against each archive (ArchiveChecks). App-private. */
    val archiveChecksDir: String get() = File(context.filesDir, CHECKS).path

    /**
     * Each finished Check's report, `archive-checks/reports/<job id>.json` in app-private storage,
     * written beside and swapped in as a Stage is. A job id is a number, so it cannot reach out of
     * the folder.
     */
    val checkReports: dev.niccc2007.filet.ops.ReportShelf = object : dev.niccc2007.filet.ops.ReportShelf {
        private val dir: File get() = File(context.filesDir, "$CHECKS/reports").apply { mkdirs() }

        override fun read(jobId: Long): String? =
            runCatching { File(dir, "$jobId.json").takeIf { it.isFile }?.readText() }.getOrNull()

        override fun write(jobId: Long, text: String) {
            val f = File(dir, "$jobId.json")
            val tmp = File(dir, "$jobId.json.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        }
    }

    /**
     * Where Stages are kept: `stages/<id>.json` in app-private storage, each written beside and
     * swapped in, so a write cut short leaves the last copy whole.
     *
     * Decision: the folder listing is the index. A separate index file is a second record of the
     * same thing, and after a write cut short it can name a Stage that is not there or miss one
     * that is. An id is only ever letters, digits, `-` and `_`, so it cannot reach out of the folder.
     */
    val stageFiles: dev.niccc2007.filet.stage.StageFiles = object : dev.niccc2007.filet.stage.StageFiles {
        private val dir: File get() = File(context.filesDir, STAGES).apply { mkdirs() }

        private fun of(id: String): File {
            require(STAGE_ID.matches(id)) { "not a Stage id" }
            return File(dir, "$id.json")
        }

        override fun ids(): List<String> =
            dir.listFiles().orEmpty()
                .filter { it.isFile && it.name.endsWith(".json") && !it.name.endsWith(BROKEN) }
                .map { it.name.removeSuffix(".json") }
                .filter { STAGE_ID.matches(it) }

        override fun read(id: String): String? = runCatching { of(id).takeIf { it.isFile }?.readText() }.getOrNull()

        override fun write(id: String, text: String) {
            val f = of(id)
            val tmp = File(dir, "$id.json.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) {
                f.delete()
                if (!tmp.renameTo(f)) error("the Stage could not be saved")
            }
        }

        override fun setAside(id: String) {
            val f = of(id)
            var to = File(dir, "$id$BROKEN")
            var n = 2
            while (to.exists()) to = File(dir, "$id-$n$BROKEN").also { n++ }
            f.renameTo(to)
        }

        override fun brokenIds(): List<String> =
            dir.listFiles().orEmpty()
                .filter { it.isFile && it.name.endsWith(BROKEN) }
                .map { it.name.removeSuffix(BROKEN) }
                .filter { STAGE_ID.matches(it) }

        override fun dropBroken(id: String) {
            require(STAGE_ID.matches(id)) { "not a Stage id" }
            File(dir, "$id$BROKEN").delete()
        }

        override fun delete(id: String) {
            of(id).delete()
        }
    }

    /**
     * What scripts keep between runs (`store`): `script-kept/<id>.json` in app-private storage,
     * beside the run history and not in the Scripts folder a person browses. Each written beside
     * and swapped in, so a write cut short leaves the last copy whole. An id is 32 hex digits
     * (ScriptKept.idOf), so it cannot reach out of the folder.
     */
    val keptFiles: dev.niccc2007.filet.script.KeptFiles = object : dev.niccc2007.filet.script.KeptFiles {
        private val dir: File get() = File(context.filesDir, SCRIPT_KEPT)

        private fun of(id: String): File {
            require(KEPT_ID.matches(id)) { "not a kept-values id" }
            return File(dir, "$id.json")
        }

        override fun read(id: String): String? = of(id).takeIf { it.isFile }?.readText()

        override fun write(id: String, text: String) {
            val f = of(id)
            dir.mkdirs()
            val tmp = File(dir, "$id.json.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) {
                f.delete()
                if (!tmp.renameTo(f)) error("the kept values could not be saved")
            }
        }

        override fun delete(id: String) {
            of(id).delete()
        }
    }

    /** The VPath for an app-private file, so the rest of the app can address it normally. */
    fun vpath(file: File): VPath = VPath.of("local", file.absolutePath.replace(File.separatorChar, '/'))

    /**
     * Clean up metadata's own folder in app-private storage, `music-cleanup/`: the journal its Undo
     * reads, and the originals held while a batch rewrites tags in place. Kept rather than cache,
     * so no Clear button can take the Undo, or an original whose write was never confirmed.
     */
    val cleanUpDir: VPath get() = vpath(File(context.filesDir, CLEANUP).apply { mkdirs() })

    /**
     * Somewhere private to build something that has to be a real, seekable file.
     *
     * A VPath rather than a File on purpose: 7z is the caller, it lives in the ops layer, and
     * the ops layer is above L0. Handing it a File would put a storage handle where R3 says
     * one may not be, and widening the allow-list to cover that would be treating the rule as
     * paperwork. The caller takes the path, asks the VFS for its OS spelling - the one
     * documented hole - and hands that to the writer.
     *
     * @param source what is being built from. A 7z of Locker files is built in Filet's private
     *   cache, which every lock empties, never in the shared one: it holds their plain bytes.
     */
    fun scratchPath(name: String, source: VPath? = null): VPath =
        vpath(if (source != null) playCache("build-" + name, source) else playCache("build-" + name))

    fun exists(file: File): Boolean = file.isFile

    fun size(file: File): Long = if (file.isFile) file.length() else -1L

    /**
     * A grantable URI for a file, for handing out to another app.
     *
     * A raw `file://` URI throws `FileUriExposedException` past API 24 and cannot carry a read
     * grant, so everything that leaves the process goes through here.
     */
    fun shareUri(file: File): Uri? = runCatching {
        FileProvider.getUriForFile(context, context.packageName + ".files", file)
    }.getOrNull()

    /**
     * A picture Filet made - a QR code - written to the cache and handed out as a grantable URI.
     * One file a name, replaced each time: a shared picture is read once by the app it goes to.
     */
    fun madePicture(name: String, png: ByteArray): Uri? = madeFile(safeName(name).ifEmpty { "picture" } + ".png", png)

    /** [bytes] written to the cache as [name], its extension included, and handed out the same way: Disk map's Export. */
    fun madeFile(name: String, bytes: ByteArray): Uri? = runCatching {
        val dir = File(context.cacheDir, "made").apply { mkdirs() }
        val f = File(dir, safeName(name).ifEmpty { "file" })
        f.writeBytes(bytes)
        shareUri(f)
    }.getOrNull()

    private fun safeName(name: String): String = name.map { if (it in "\\/:*?\"<>|") ' ' else it }.joinToString("").trim()

    /** A `file://` URI for in-process consumers such as `VideoView`, which cannot take a stream. */
    fun localUri(file: File): Uri = Uri.fromFile(file)

    fun fileAt(osPath: String): File = File(osPath)

    fun listLua(): List<File> =
        (scriptsDir.listFiles { f -> f.extension == "lua" } ?: emptyArray()).toList()

    fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        file.writeText(text)
    }

    fun read(file: File): String = file.readText()

    /** App-private state file [name] under the app's files, or null when there is none. */
    fun readState(name: String): String? = File(context.filesDir, name).takeIf { it.isFile }?.readText()

    /**
     * Write state file [name] whole: to a `.part` beside it, then moved over it, so a crash in the
     * middle leaves the last good copy and never half of one.
     */
    fun writeState(name: String, text: String) {
        val file = File(context.filesDir, name)
        val part = File(context.filesDir, "$name.part")
        part.writeText(text)
        java.nio.file.Files.move(
            part.toPath(), file.toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
        )
    }

    /** Where a Portal send keeps the picture shown beside its message: the app's own files. */
    fun portalAttachment(name: String): VPath = vpath(File(File(context.filesDir, "portal-att").apply { mkdirs() }, name))

    /** Where a received send's picture is opened to be shown: the cache, kept by the link. */
    fun portalIncoming(name: String): VPath = vpath(File(File(context.cacheDir, "portal-in").apply { mkdirs() }, name))

    fun delete(file: File): Boolean = file.delete()

    fun lastModified(file: File): Long = file.lastModified()

    fun nameWithoutExtension(file: File): String = file.nameWithoutExtension

    private companion object {
        /** A working copy's record, which makes a folder one. See `WorkingCopy`. */
        const val WORK_STATE = ".filet/state"
        const val SCRIPT_RUNS = "script-runs.json"
        const val PUSH_WAITING = "nearby-waiting.json"
        const val ADB_DIR = "elevated"
        const val STAGES = "stages"
        const val CHECKS = "archive-checks"
        const val CLEANUP = "music-cleanup"
        const val SCRIPT_KEPT = "script-kept"
        const val BROKEN = ".broken.json"
        val STAGE_ID = Regex("[A-Za-z0-9_-]{1,64}")
        val KEPT_ID = Regex("[0-9a-f]{32}")
    }
}
