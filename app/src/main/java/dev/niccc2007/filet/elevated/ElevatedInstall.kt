package dev.niccc2007.filet.elevated

import android.content.Context
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.apk.SplitInstall
import dev.niccc2007.filet.vfs.provider.elevated.ElevatedClient
import java.io.InputStream

/**
 * Installs through Elevated access (spec: installs without per-file prompts): an APK, a split
 * APK, an XAPK or an APK inside a zip, all through [SplitInstall.install]'s one entry point.
 *
 * Each piece is written by the service into a folder of its own under /data/local/tmp (where the
 * shell user may write and `pm` may read), installed in one `pm` session, and the folder removed.
 * Staged rather than piped to `pm install-write -`: a piece read out of an archive may not know
 * its size before it is read, and `pm` must be told the size of what it reads from its input.
 */
object ElevatedInstall {
    private const val STAGE = "/data/local/tmp/filet-install"

    fun clientIfRunning(context: Context): ElevatedClient? =
        runCatching { FiletApp.graphOf(context.applicationContext).elevated }.getOrNull()
            ?.takeIf { it.running }?.client

    suspend fun install(
        context: Context,
        client: ElevatedClient,
        label: String,
        entries: List<String>,
        open: suspend (String) -> Pair<InputStream, Long>?,
    ): SplitInstall.Result {
        val dir = "$STAGE/" + System.currentTimeMillis()
        val record = runCatching { FiletApp.graphOf(context.applicationContext).elevated.record }.getOrNull()
        try {
            val staged = ArrayList<String>()
            for ((i, entry) in entries.withIndex()) {
                val (input, _) = open(entry) ?: return failed(record, label, "Could not read $entry.")
                val path = "$dir/$i.apk"
                input.use { source -> client.openWrite(path, append = false).use { source.copyTo(it, 256 * 1024) } }
                staged += path
            }
            val create = client.exec(listOf("pm", "install-create", "-r"))
            val session = PmWords.session(create.out) ?: return failed(record, label, create.why)
            for ((i, path) in staged.withIndex()) {
                val wrote = client.exec(listOf("pm", "install-write", session.toString(), "$i-" + entries[i].substringAfterLast('/'), path))
                if (!PmWords.success(wrote.out)) {
                    client.exec(listOf("pm", "install-abandon", session.toString()))
                    return failed(record, label, wrote.why)
                }
            }
            val commit = client.exec(listOf("pm", "install-commit", session.toString()))
            if (!PmWords.success(commit.out)) return failed(record, label, PmWords.failure(commit.out + commit.err) ?: commit.why)
            record?.invoke(
                "Installed $label" + if (entries.size > 1) " (${entries.size} parts)" else "",
                "Elevated access, no prompt",
                false,
            )
            return SplitInstall.Result.Installed
        } catch (e: Exception) {
            return failed(record, label, e.message ?: "the install failed")
        } finally {
            runCatching { client.exec(listOf("rm", "-rf", dir)) }
        }
    }

    private fun failed(record: ((String, String, Boolean) -> Unit)?, label: String, why: String): SplitInstall.Result {
        record?.invoke("Couldn't install $label", why, true)
        return SplitInstall.Result.Failed("Couldn't install $label: $why")
    }
}

/** Reading `pm`'s answers. Pure, for the tests. */
object PmWords {
    /** The session id out of "Success: created install session [1234]". */
    fun session(out: String): Int? = Regex("""\[(\d+)]""").find(out)?.groupValues?.get(1)?.toIntOrNull()

    fun success(out: String): Boolean = out.lineSequence().any { it.trim().startsWith("Success") }

    /** "INSTALL_FAILED_VERSION_DOWNGRADE" out of "Failure [INSTALL_FAILED_VERSION_DOWNGRADE: …]", in words where known. */
    fun failure(out: String): String? {
        val code = Regex("""Failure \[([A-Z_]+)""").find(out)?.groupValues?.get(1) ?: return null
        return when (code) {
            "INSTALL_FAILED_VERSION_DOWNGRADE" -> "a newer version is already installed"
            "INSTALL_FAILED_UPDATE_INCOMPATIBLE" -> "the installed app is signed by someone else"
            "INSTALL_FAILED_INSUFFICIENT_STORAGE" -> "not enough space"
            "INSTALL_FAILED_NO_MATCHING_ABIS" -> "it isn't built for this phone's processor"
            "INSTALL_FAILED_OLDER_SDK" -> "it needs a newer Android"
            "INSTALL_FAILED_MISSING_SPLIT" -> "a part it needs is missing"
            else -> code
        }
    }
}

/** Where an OBB from a bundle goes: Android/obb/<its package>/, from its name (main.<version>.<package>.obb). */
object ObbPlace {
    fun packageOf(name: String): String? {
        val m = Regex("""^(main|patch)\.\d+\.(.+)\.obb$""", RegexOption.IGNORE_CASE).find(name.substringAfterLast('/')) ?: return null
        return m.groupValues[2].takeIf { it.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")) }
    }

    fun target(name: String, storageRoot: String = "/storage/emulated/0"): String? =
        packageOf(name)?.let { "$storageRoot/Android/obb/$it/" + name.substringAfterLast('/') }
}
