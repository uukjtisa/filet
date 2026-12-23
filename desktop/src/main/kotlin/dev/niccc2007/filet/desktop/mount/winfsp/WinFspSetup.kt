package dev.niccc2007.filet.desktop.mount.winfsp

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Puts WinFsp on this PC from the installer shipped inside the tool: the project's own release,
 * unmodified, which its licence allows free software to carry.
 *
 * Windows asks for an administrator once, naming WinFsp and its signer, since a driver can be put in
 * no other way. `/passive`: that question and a progress bar, with nothing to choose.
 */
internal object WinFspSetup {
    /** `winfsp-2.1.25156.msi`. The build fetches it and checks it against this; so does [install], before running it. */
    const val SHA256 = "073a70e00f77423e34bed98b86e600def93393ba5822204fac57a29324db9f7a"

    /** The installer shipped with the app. A jar run by hand has none. */
    fun bundled(): File? = System.getProperty("compose.application.resources.dir")
        ?.let { File(it, "winfsp/winfsp.msi") }?.takeIf { it.isFile }

    /** Blocking, until the person has answered Windows and it is done. Whether the driver is here now. */
    fun install(msi: File): Boolean {
        // The app's folder is the user's own, so anything run by them could have swapped the file that
        // is about to be given an administrator's rights.
        if (sha256(msi) != SHA256) return false
        val root = System.getenv("SystemRoot") ?: "C:\\Windows"
        runCatching {
            ProcessBuilder("$root\\System32\\msiexec.exe", "/i", msi.path, "/passive", "/norestart")
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                .waitFor(10, TimeUnit.MINUTES)
        }
        // Whether it worked is read back, not taken from an exit code.
        return WinFsp.load() != null
    }

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            // hash the driver. it goes in the kernel. hash it
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
