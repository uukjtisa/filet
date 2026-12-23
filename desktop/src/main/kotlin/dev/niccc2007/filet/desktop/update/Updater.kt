package dev.niccc2007.filet.desktop.update

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64

sealed interface UpdateState : java.io.Serializable {
    data object Idle : UpdateState
    data object Checking : UpdateState
    /** Checked, and nothing newer. Shown only after a check that was asked for. */
    data object Current : UpdateState
    data class Available(val offer: Offer) : UpdateState
    data class Downloading(val offer: Offer, val done: Long, val total: Long) : UpdateState
    /** Downloaded and verified; the window closes and the installer runs. */
    data class Installing(val offer: Offer) : UpdateState
    data class Failed(val message: String, val offer: Offer?) : UpdateState
}

/**
 * Updates from the repository's GitHub releases.
 *
 * Decision: install after exit, through a helper, never in place. Windows will not replace the
 * files of a running program, so the installer runs once this process has gone: a small
 * PowerShell command waits for it, runs the MSI quietly, and opens the app again - sharing again
 * if it was sharing. The MSI is a per-user install, so none of it asks for an administrator.
 *
 * A check reads the website's release feed and the small file each release carries ([Releases.DETAILS]).
 * Bug identified here: it asked only GitHub's API, which answers 60 questions an hour for a whole
 * network, so with other devices or scripts asking too, no copy behind that router could find an
 * update. The API is asked only when the feed can't settle it.
 *
 * Nothing is installed that does not match the SHA-256 given for the release's file; a release
 * without one is never offered ([Releases]). Checks on their own are silent when they
 * fail; one that was asked for says why.
 */
class Updater(
    private val scope: CoroutineScope,
    private val current: String = Version.current,
    private val api: String = "https://api.github.com/repos/$REPO/releases?per_page=40",
    private val feed: String = "https://github.com/$REPO/releases.atom",
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** A line about the last update, from the arguments the helper reopened the app with. */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    val canInstall: Boolean get() = Version.launcher != null

    private val http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()

    /** Reads `--updated` and `--update-failed=N`, which only the helper passes. */
    fun noteArgs(args: List<String>) {
        _notice.value = when {
            "--updated" in args -> "Updated to $current."
            else -> args.firstOrNull { it.startsWith("--update-failed=") }?.let { a ->
                "The update did not install (code ${a.substringAfter('=')}). This version is still installed. The installer's log is ${File(workDir(), LOG).path}."
            }
        }
    }

    fun dismissNotice() { _notice.value = null }

    /** Back to quiet after a result was read. Never while a download or install is running. */
    fun reset() {
        val s = _state.value
        if (s is UpdateState.Downloading || s is UpdateState.Installing) return
        _state.value = UpdateState.Idle
    }

    fun check(manual: Boolean) {
        val s = _state.value
        if (s is UpdateState.Checking || s is UpdateState.Downloading || s is UpdateState.Installing) return
        _state.value = UpdateState.Checking
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    when (val said = fromFeed()) {
                        is Said.Newest -> said.offer
                        Said.Unclear -> fromApi()
                    }
                }
            }
            _state.value = r.fold(
                onSuccess = { o -> if (o != null) UpdateState.Available(o) else if (manual) UpdateState.Current else UpdateState.Idle },
                onFailure = { e -> if (manual) UpdateState.Failed("Could not check for updates: ${e.message ?: "no connection"}", null) else UpdateState.Idle },
            )
        }
    }

    private sealed interface Said {
        /** The feed settled it: [offer], or null for nothing newer. */
        class Newest(val offer: Offer?) : Said
        data object Unclear : Said
    }

    /** Unclear when the feed didn't come, holds no desktop release, or its newest one has no details. */
    private fun fromFeed(): Said {
        val tags = runCatching { read(feed, "application/atom+xml") }.getOrNull()?.let(Releases::tagsIn)
        if (tags.isNullOrEmpty()) return Said.Unclear
        val tag = Releases.newestTag(tags, current) ?: return Said.Newest(null)
        val offer = runCatching { read(Releases.fileUrl(REPO, tag, Releases.DETAILS), "application/json") }.getOrNull()
            ?.let { Releases.detailsOf(it, REPO, tag) }
        return if (offer == null) Said.Unclear else Said.Newest(offer)
    }

    private fun fromApi(): Offer? = Releases.newest(read(api, "application/vnd.github+json"), current)

    private fun read(url: String, accept: String): String {
        val req = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(20))
            .header("Accept", accept)
            .header("User-Agent", "Filet-Desktop-Network-Tool/$current")
            .GET().build()
        val res = http.send(req, HttpResponse.BodyHandlers.ofString())
        // github told us to calm down
        if (res.statusCode() == 403 || res.statusCode() == 429) error("GitHub is limiting checks from this network. Try again in an hour.")
        if (res.statusCode() != 200) error("GitHub answered ${res.statusCode()}.")
        return res.body()
    }

    /**
     * Downloads and verifies [offer], starts the helper, then calls [quit] so the window closes and
     * the helper can install. [share] reopens the app sharing, as it was.
     */
    fun install(offer: Offer, share: Boolean, quit: () -> Unit) {
        val app = Version.launcher ?: return
        _state.value = UpdateState.Downloading(offer, 0, offer.installer.size)
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = workDir().apply { mkdirs() }
                    val msi = File(dir, offer.installer.name.replace(Regex("""[\\/:*?"<>|]"""), "_"))
                    download(offer, msi)
                    val script = InstallScript.build(ownPids(app), msi.path, File(dir, LOG).path, app, share)
                    ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-EncodedCommand", InstallScript.encode(script))
                        .directory(dir).redirectErrorStream(true).redirectOutput(File(dir, "helper.out")).start()
                }
            }
            r.fold(
                onSuccess = { _state.value = UpdateState.Installing(offer); quit() },
                onFailure = { e -> _state.value = UpdateState.Failed(e.message ?: "The update could not be downloaded.", offer) },
            )
        }
    }

    /** Whether this run is the installed app, which is the only one that can uninstall itself. */
    val canUninstall: Boolean get() = Version.launcher != null

    /**
     * Uninstall this app: a helper waits for it to exit, removes it through Windows' installer,
     * and with [removeData] its settings and saved phones too. Starting with the computer is
     * switched off first, so no entry is left pointing at a removed app. Null when the helper
     * was started (and [quit] called), else why not.
     */
    fun uninstall(removeData: Boolean, quit: () -> Unit): String? {
        val app = Version.launcher ?: return "Only the installed app can uninstall itself."
        val code = SelfUninstall.productCode(app) ?: return "Windows lists no uninstall entry for this app."
        val dir = workDir().apply { mkdirs() }
        val data = if (removeData) dev.niccc2007.filet.desktop.ConfigStore.defaultFile().parent.toString() else null
        runCatching { dev.niccc2007.filet.desktop.Autostart.set(false) }
        val script = InstallScript.uninstall(ownPids(app), code, File(dir, "uninstall.log").path, data, File(app).parent)
        runCatching {
            ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-EncodedCommand", InstallScript.encode(script))
                .directory(dir).redirectErrorStream(true).redirectOutput(File(dir, "uninstall.out")).start()
        }.onFailure { return it.message ?: "The uninstaller could not be started." }
        quit()
        return null
    }

    private fun download(offer: Offer, to: File) {
        val a = offer.installer
        val req = HttpRequest.newBuilder(URI(a.url)).timeout(Duration.ofMinutes(10))
            .header("User-Agent", "Filet-Desktop-Network-Tool/$current").GET().build()
        val res = http.send(req, HttpResponse.BodyHandlers.ofInputStream())
        if (res.statusCode() != 200) error("The download answered ${res.statusCode()}.")
        val sha = MessageDigest.getInstance("SHA-256")
        var done = 0L
        res.body().use { input ->
            to.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    sha.update(buf, 0, n)
                    done += n
                    _state.value = UpdateState.Downloading(offer, done, a.size)
                }
            }
        }
        val got = sha.digest().joinToString("") { "%02x".format(it) }
        if (got != a.sha256) {
            to.delete()
            error("The download did not match the release, so nothing was installed.")
        }
    }

    companion object {
        const val REPO = "uukjtisa/filet"

        /**
         * This JVM, and the launcher that started it. The installed app is two processes: the
         * jpackage launcher, which holds `Filet Desktop Network Tool.exe` open, and this JVM under it. The
         * installer has to wait for both, or it finds the exe in use.
         */
        fun ownPids(launcher: String): List<Long> {
            val me = ProcessHandle.current()
            val parent = me.parent().orElse(null)?.takeIf { p ->
                p.info().command().map { File(it).canonicalPath.equals(File(launcher).canonicalPath, ignoreCase = true) }.orElse(false)
            }
            // And what it started: the window is a process of its own, from the same install.
            return listOfNotNull(me.pid(), parent?.pid()) + me.descendants().map { it.pid() }.toList()
        }
        const val LOG = "install.log"

        /** Where downloads, the helper's output and the installer's log go. */
        fun workDir(): File = File(System.getProperty("java.io.tmpdir"), "filet-desktop-network-tool-update")
    }
}

/** The helper that installs after this process exits. Pure text, so its quoting is tested. */
object InstallScript {

    fun build(pids: List<Long>, msi: String, log: String, app: String, share: Boolean): String = buildString {
        val ids = pids.joinToString(",")
        appendLine("\$ErrorActionPreference = 'SilentlyContinue'")
        // Bounded: if the app never exits, the install is abandoned rather than run under it.
        appendLine("Wait-Process -Id $ids -Timeout 90")
        appendLine("if (Get-Process -Id $ids) { exit 1 }")
        appendLine(
            "\$p = Start-Process -FilePath 'msiexec.exe' -ArgumentList @('/i', ${q("\"$msi\"")}, '/qn', '/norestart', '/l*v', ${q("\"$log\"")}) -Wait -PassThru",
        )
        appendLine("\$code = if (\$p) { \$p.ExitCode } else { -1 }")
        // 3010 is success that wants a restart; the app itself needs none.
        appendLine("\$a = if (\$code -eq 0 -or \$code -eq 3010) { @('--updated') } else { @(\"--update-failed=\$code\") }")
        if (share) appendLine("\$a = @('--share') + \$a")
        appendLine("Start-Process -FilePath ${q(app)} -ArgumentList \$a")
    }

    /**
     * The helper that uninstalls after this process exits: Windows' installer with the product
     * [code] from the app's own uninstall entry, quietly, then [data] (the settings folder) when
     * asked. The settings folder is outside the install, so the installer alone never touches it.
     */
    fun uninstall(pids: List<Long>, code: String, log: String, data: String?, appDir: String? = null): String = buildString {
        val ids = pids.joinToString(",")
        appendLine("\$ErrorActionPreference = 'SilentlyContinue'")
        appendLine("Wait-Process -Id $ids -Timeout 90")
        appendLine("if (Get-Process -Id $ids) { exit 1 }")
        appendLine("Start-Process -FilePath 'msiexec.exe' -ArgumentList @('/x', ${q(code)}, '/qn', '/norestart', '/l*v', ${q("\"$log\"")}) -Wait")
        // What the installer never put there, so never takes away: the class archive the app made
        // (CdsArchive), then the folder once nothing is left in it.
        if (appDir != null) {
            appendLine("Get-ChildItem -LiteralPath ${q("$appDir\\app")} -Filter 'fdnt*.jsa*' | Remove-Item -Force")
            appendLine("if (-not (Get-ChildItem -LiteralPath ${q(appDir)} -Recurse -File)) { Remove-Item -LiteralPath ${q(appDir)} -Recurse -Force }")
        }
        if (data != null) appendLine("Remove-Item -LiteralPath ${q(data)} -Recurse -Force")
    }

    /** As `-EncodedCommand` takes it: UTF-16LE, base64. No quoting survives a command line better. */
    fun encode(script: String): String = Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))

    /** A PowerShell single-quoted literal: nothing inside is expanded, and a quote is doubled. */
    fun q(s: String): String = "'" + s.replace("'", "''") + "'"
}
