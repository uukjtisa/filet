package dev.niccc2007.filet.apk

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.DisplayMetrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Installing a split app bundle - `.xapk`, `.apkm`, `.apks`.
 *
 * Bug identified: these three were listed in the zip family, so Filet opened them and showed
 * what was inside, and `FileKind` mapped only `apk` to the installable kind. The result read as
 * support and was not: a bundle handed to the system installer by intent is refused, because a
 * base plus its splits cannot be installed as a file. They go through a `PackageInstaller`
 * session with every chosen piece written into it and the whole thing committed at once.
 *
 * The pieces are chosen by [SplitPackage], which is where the decision that can be wrong lives
 * and where it is tested. This file is the plumbing around it.
 *
 * ## Streamed, never unpacked
 *
 * Each piece is copied from inside the archive straight into the session. A 900 MB game bundle
 * would otherwise be extracted to cache first and need twice its own size in free space, on the
 * device least likely to have it.
 */
object SplitInstall {

    /** What the caller needs to know, in words that say what to do next. */
    sealed interface Result {
        /** The system's confirmation screen is up. Nothing more to do here. */
        data object Handed : Result

        /** Installed by Elevated access, with no prompt: it is on the phone already. */
        data object Installed : Result

        data class Failed(val why: String) : Result
    }

    /**
     * Where one install's or uninstall's verdicts go, instead of a message. [token] ties the
     * system's broadcast back to this watch; [session] is the install session's id once it exists,
     * for asking Android whether it is working on it ([sessionBusy]).
     */
    class Watch(val onEvent: (InstallEvents.Event) -> Unit) {
        val token: Int = InstallEvents.nextToken()

        @Volatile
        var session: Int = -1
    }

    /** Whether Android is working on session [id] now (its confirm was accepted), or null when it has no record of it. */
    fun sessionBusy(context: Context, id: Int): Boolean? =
        runCatching { context.packageManager.packageInstaller.getSessionInfo(id)?.isActive }.getOrNull()

    /** A session Filet started and no longer wants: its staged bytes go. */
    fun abandonSession(context: Context, id: Int) {
        // abandon ship
        runCatching { context.packageManager.packageInstaller.abandonSession(id) }
    }

    /**
     * Uninstall [pkg] through Android's own uninstaller, whose confirmation is shown by Android
     * and whose verdict arrives at [watch]. Needs `REQUEST_DELETE_PACKAGES`: without it Android
     * refuses the call outright, which is a failure here, not a thrown error.
     */
    fun uninstall(context: Context, pkg: String, watch: Watch): Result? {
        InstallEvents.watch(watch)
        return runCatching {
            context.packageManager.packageInstaller.uninstall(pkg, statusIntent(context, watch.token).intentSender)
            null
        }.getOrElse {
            InstallEvents.forget(watch)
            Result.Failed("Android would not start the uninstall: ${it.message}")
        }
    }

    /**
     * The device's own answers, for [BundleReader.phone].
     *
     * Read from the running device rather than guessed, because every one of these being wrong
     * produces an app that installs and then misbehaves.
     */
    fun deviceAbis(): List<String> = Build.SUPPORTED_ABIS.toList()

    fun deviceDensity(dpi: Int): String = when {
        dpi <= DisplayMetrics.DENSITY_LOW -> "ldpi"
        dpi <= DisplayMetrics.DENSITY_MEDIUM -> "mdpi"
        dpi <= DisplayMetrics.DENSITY_HIGH -> "hdpi"
        dpi <= DisplayMetrics.DENSITY_XHIGH -> "xhdpi"
        dpi <= DisplayMetrics.DENSITY_XXHIGH -> "xxhdpi"
        else -> "xxxhdpi"
    }

    /**
     * Write every chosen piece into one session and commit it.
     *
     * @param open called once per chosen entry to get a stream on it, and the size if known.
     *   A size of -1 is allowed: `openWrite` takes it and the session sizes itself as it goes,
     *   which matters because an archive member's size is not always known before it is read.
     * @return [Result.Handed] once the system has taken over, or a sentence saying why not.
     */
    suspend fun install(
        context: Context,
        label: String,
        entries: List<String>,
        /** How an install through Elevated access goes: its dialogue's progress, rollback, going back. */
        elevated: dev.niccc2007.filet.elevated.ElevatedInstall.Options = dev.niccc2007.filet.elevated.ElevatedInstall.Options(),
        /** Android's verdicts go here when given; without it they are shown as a message ([SplitInstallReceiver]). */
        watch: Watch? = null,
        /** How far the copy into the session is, in bytes of [total] (-1 when unknown), for the installer's own path. */
        total: Long = -1,
        progress: (done: Long, total: Long) -> Unit = { _, _ -> },
        open: suspend (String) -> Pair<InputStream, Long>?,
    ): Result {
        if (entries.isEmpty()) return Result.Failed("There are no APKs inside this bundle to install.")

        // Elevated access running: the same pieces, installed by `pm` with no prompt per file.
        dev.niccc2007.filet.elevated.ElevatedInstall.clientIfRunning(context)?.let { client ->
            return dev.niccc2007.filet.elevated.ElevatedInstall.install(context, client, label, entries, open, elevated)
        }

        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppLabel(label)

        // a session. for one file. ok android
        val sessionId = runCatching { installer.createSession(params) }
            .getOrElse { return Result.Failed("Android would not start an install session: ${it.message}") }
        watch?.session = sessionId

        val session = runCatching { installer.openSession(sessionId) }
            .getOrElse {
                runCatching { installer.abandonSession(sessionId) }
                return Result.Failed("Android would not open the install session: ${it.message}")
            }

        try {
            var done = 0L
            var told = -1L
            // android has five ways to do this and i hate six of them
            for ((i, entry) in entries.withIndex()) {
                val opened = open(entry)
                    ?: return abandon(installer, session, sessionId, "Could not read $entry out of the bundle.")
                val (input, size) = opened
                // The name only has to be unique within the session; the installer reads the
                // manifest inside each piece to work out what it actually is.
                val name = "$i-" + entry.substringAfterLast('/')
                try {
                    input.use { source ->
                        session.openWrite(name, 0, size).use { out ->
                            val buf = ByteArray(COPY_BUFFER)
                            while (true) {
                                // Cancel reaches the copy between chunks: a session left behind
                                // by a cancelled install would hold its staged bytes.
                                currentCoroutineContext().ensureActive()
                                val n = source.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (done - told >= PROGRESS_EVERY) {
                                    told = done
                                    progress(done, total)
                                }
                            }
                            session.fsync(out)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return abandon(installer, session, sessionId, "Writing $entry failed: ${e.message}")
                }
            }

            progress(done, total)
            // Registered before the commit: the verdict can arrive before commit() returns.
            watch?.let { InstallEvents.watch(it) }
            session.commit(statusIntent(context, watch?.token ?: sessionId).intentSender)
            session.close()
            return Result.Handed
        } catch (t: Throwable) {
            watch?.let { InstallEvents.forget(it) }
            val failed = abandon(installer, session, sessionId, t.message ?: "the install session failed")
            if (t is CancellationException) throw t
            return failed
        }
    }

    /**
     * A half-written session is not harmless.
     *
     * Abandoned sessions hold their staged bytes until the platform gets round to them, so a
     * few failed attempts on a large bundle can quietly occupy gigabytes.
     */
    private fun abandon(
        installer: PackageInstaller,
        session: PackageInstaller.Session,
        id: Int,
        why: String,
    ): Result {
        runCatching { session.close() }
        runCatching { installer.abandonSession(id) }
        return Result.Failed(why)
    }

    private const val COPY_BUFFER = 256 * 1024
    private const val PROGRESS_EVERY = 2L * 1024 * 1024

    /** [token] is the request code too: one PendingIntent per job, or the second job's extras overwrite the first's. */
    private fun statusIntent(context: Context, token: Int): PendingIntent {
        val intent = Intent(ACTION_STATUS).setPackage(context.packageName).putExtra(EXTRA_TOKEN, token)
        return PendingIntent.getBroadcast(
            context,
            token,
            intent,
            // MUTABLE is required: the platform writes the status extras into this intent
            // before delivering it, and an immutable one arrives empty.
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
    }

    const val ACTION_STATUS = "dev.niccc2007.filet.SPLIT_INSTALL_STATUS"
    const val EXTRA_TOKEN = "dev.niccc2007.filet.INSTALL_TOKEN"

    /** One status broadcast as an event, for the dialogue that waits on it. */
    fun event(intent: Intent): InstallEvents.Event {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_SUCCESS) return InstallEvents.Event.Success
        val (confirm, message) = reading(intent)
        return when {
            confirm != null -> InstallEvents.Event.Pending(confirm)
            else -> InstallEvents.Event.Failed(status, message ?: "The install failed.")
        }
    }

    /**
     * Turn one status broadcast into a sentence, or into the confirmation screen.
     *
     * `STATUS_PENDING_USER_ACTION` is not a failure and is the common case: the platform is
     * asking for the same confirmation a plain APK gets, and the intent it hands over has to be
     * started or the install simply never happens and nothing says so.
     */
    fun reading(intent: Intent): Pair<Intent?, String?> {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        return when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                confirm to null
            }
            PackageInstaller.STATUS_SUCCESS -> null to "Installed"
            PackageInstaller.STATUS_FAILURE_ABORTED -> null to "Install cancelled"
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                null to "Already installed with a different signature. Uninstall the existing copy first."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                null to "This build is not compatible with this device."
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                null to "Not enough space to install this."
            PackageInstaller.STATUS_FAILURE_INVALID ->
                null to "The pieces in this bundle do not form a valid app: ${message ?: "invalid package"}"
            else -> null to (message ?: "The install failed.")
        }
    }
}

/**
 * Receives the session's verdict.
 *
 * Registered at runtime rather than in the manifest: it is only useful while an install this
 * process started is in flight, and a manifest-declared receiver would be woken by the platform
 * long after anybody cared.
 */
class SplitInstallReceiver(private val onResult: (String) -> Unit) : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // A job with a dialogue takes its own verdict; only an install nobody watches is a message.
        if (InstallEvents.deliver(intent.getIntExtra(SplitInstall.EXTRA_TOKEN, -1), SplitInstall.event(intent))) return
        val (confirm, message) = SplitInstall.reading(intent)
        if (confirm != null) {
            runCatching { context.startActivity(confirm) }
                .onFailure { onResult("Android would not show the install confirmation.") }
            return
        }
        message?.let(onResult)
    }

    companion object {
        fun filter() = IntentFilter(SplitInstall.ACTION_STATUS)
    }
}

/**
 * Where Android's verdicts on an install or an uninstall go: to the dialogue that started it.
 *
 * Bug identified here: a verdict was a toast. An install by Android's installer reported itself as
 * a message nobody tied to a job, so the dialogue could not tell "you cancelled on Android's
 * screen" from "installed", and a cancel left the job looking unfinished. A job watches under its
 * own token, set before the commit, and the receiver hands the verdict to it.
 */
object InstallEvents {
    sealed interface Event {
        /** Android wants its own screen shown: [confirm] is that screen. */
        data class Pending(val confirm: Intent) : Event
        data object Success : Event

        /** [status] is `PackageInstaller.STATUS_*`; [aborted] when the person backed out of Android's screen. */
        data class Failed(val status: Int, val why: String) : Event {
            val aborted: Boolean get() = status == PackageInstaller.STATUS_FAILURE_ABORTED
        }
    }

    private val watchers = ConcurrentHashMap<Int, (Event) -> Unit>()
    private val tokens = AtomicInteger(1)

    fun nextToken(): Int = tokens.getAndIncrement()

    fun watch(watch: SplitInstall.Watch) {
        watchers[watch.token] = watch.onEvent
    }

    fun forget(watch: SplitInstall.Watch) {
        watchers.remove(watch.token)
    }

    /** True when a job was watching [token] and took the verdict. */
    fun deliver(token: Int, event: Event): Boolean {
        val f = watchers[token] ?: return false
        f(event)
        return true
    }
}
