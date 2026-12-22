package dev.niccc2007.filet.apk

import android.content.Context
import android.content.pm.PackageManager
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import dev.niccc2007.filet.jobs.JobLedger
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import java.io.File
import java.util.zip.ZipFile

/** Everything the inspector shows about an APK, gathered once. */
data class ApkInfo(
    val label: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val compileSdk: Int?,
    val debuggable: Boolean,
    val permissions: List<String>,
    val activities: List<String>,
    val dexEntries: List<String>,
    /** [ApkTools.NOT_COUNTED] when a dex on a share would not give its count. */
    val classCount: Int,
    val nativeAbis: List<String>,
    val signerSubject: String?,
    val signerSha256: String?,
    val sizeBytes: Long,
    val warnings: List<String>,
    /** False in the facts that come first: reading the signature takes a pass over the whole file. */
    val signerRead: Boolean = true,
    /** The bundle it was read from, whose main APK the rest is about. Null for a single APK. */
    val bundle: AppBundle? = null,
)

/**
 * Reading, decompiling, rebuilding and signing an APK, on the device.
 *
 * Two parsers on purpose:
 *
 * - `PackageManager.getPackageArchiveInfo` for the summary, because it is the *operating
 *   system's own* parser and will agree with what actually installs.
 * - **ARSCLib** for anything that has to be edited and written back. It reads and writes
 *   binary XML and `resources.arsc` directly, with no aapt2 and no NDK - which is the only
 *   reason manifest editing is possible in a plain Kotlin app.
 *
 * APKEditor is deliberately NOT used for the heavy path: it loads every dex at once and OOMs
 * on large apps. Dexes are streamed one at a time here instead.
 */
class ApkTools(
    private val context: Context,
    private val vfs: Vfs,
    private val ledger: JobLedger,
    /** Local copies of remote files. Null in a test that never touches one. */
    private val staging: dev.niccc2007.filet.ops.RemoteStaging? = null,
) {

    /**
     * The file to actually read for [apk].
     *
     * A split bundle is not an APK, it is a zip holding several. The label, version, permissions
     * and signature the inspector shows live in the main APK inside it, so that one is copied out
     * to the cache and read as an ordinary APK. Copied rather than streamed because the platform's
     * own parser takes a path and nothing else.
     */
    internal suspend fun readableApk(apk: VPath): String {
        if (!BundleRoute.isBundle(apk.name)) {
            vfs.osPath(apk)?.let { return it }
            // A file on a share has no path, and the parsers here all take one. Staging a copy
            // is what turns "Inspect APKs from local storage" - accurate and useless - into the
            // feature working. See RemoteStaging, and REMOTE-FILES.md for why this is the last
            // resort rather than the first move.
            val node = runCatching { vfs.stat(apk) }.getOrNull()
            val staged = staging?.stage(apk, node?.size ?: -1L, node?.mtime ?: 0L)
            if (staged != null) return staged.absolutePath
            throw IllegalArgumentException("Inspect APKs from local storage.")
        }
        val node = runCatching { vfs.stat(apk) }.getOrNull()
        val held = bundle(apk)
        // A Locker bundle's main APK goes to Filet's private cache, which every lock empties.
        val dir = dev.niccc2007.filet.data.FiletStore.dirFor(context, dev.niccc2007.filet.data.FiletStore.Area.BUNDLES, apk)
        // Bug identified here: the copy was named after the bundle alone and written afresh by every
        // reader. The screen, the install's check and the icon read at once, so one could parse a
        // file another was still writing, and two bundles of one name shared it. It is named for
        // the bundle's path, size and time now, and is only there under that name once it is whole.
        val key = dev.niccc2007.filet.ops.RangedArchives.keyOf(apk.toString(), node?.size ?: -1L, node?.mtime ?: 0L)
        val out = File(dir, "$key$BASE")
        return copying.withLock {
            if (!out.isFile || out.length() != held.base.size) {
                val part = File(dir, "$key.part")
                try {
                    withContext(Dispatchers.IO) {
                        dir.mkdirs()
                        source(apk).open(held.base.entry).use { input ->
                            part.outputStream().use { o ->
                                val buf = ByteArray(256 * 1024)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    o.write(buf, 0, n)
                                }
                            }
                        }
                        out.delete()
                        if (!part.renameTo(out)) throw IllegalArgumentException("The main APK in this bundle couldn't be copied out to read.")
                    }
                } finally {
                    part.delete()
                }
                dir.listFiles { f -> f.name.endsWith(BASE) }.orEmpty().sortedByDescending { it.lastModified() }.drop(BASES_KEPT).forEach { it.delete() }
            }
            out.absolutePath
        }
    }

    /** One main APK is copied out at a time: a second reader waits for the first's copy instead of making its own. */
    private val copying = kotlinx.coroutines.sync.Mutex()

    /** The bundle at [apk] as the archive it is, to list and open its entries. */
    private suspend fun source(apk: VPath): BundleReader.Source {
        // A bundle with no path here - on a share, or on another app's drive - is read from a copy
        // of the whole bundle, since its entries are reached by seeking.
        val on = vfs.osPath(apk)
            ?: runCatching { vfs.stat(apk) }.getOrNull()?.let { staging?.stage(apk, it.size, it.mtime)?.absolutePath }
            ?: throw IllegalArgumentException("Inspect bundles from local storage.")
        if (apk.name.endsWith(".apkm", ignoreCase = true)) oldApkm(apk)?.let { throw BundleUnreadable(it) }
        return BundleReader.Mounted(vfs, ArchiveProvider.mount(on))
    }

    /** Why [apk] can't be opened when it is APKMirror's old encrypted kind, else null. */
    suspend fun oldApkm(apk: VPath): String? = withContext(Dispatchers.IO) {
        val head = runCatching {
            vfs.openRead(apk).use { input ->
                val b = ByteArray(BundleReader.HEAD)
                java.io.DataInputStream(input).readFully(b)
                b
            }
        }.getOrNull()
        if (head != null && BundleReader.isOldEncrypted(head)) BundleReader.OLD_APKM else null
    }

    /**
     * What the bundle at [apk] holds.
     * @throws BundleUnreadable with the reason in words, when it can't be read as one.
     */
    suspend fun bundle(apk: VPath): AppBundle = withContext(Dispatchers.IO) {
        val from = source(apk)
        try {
            BundleReader.read(from, apk.name, BundleReader.phone(context))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: BundleUnreadable) {
            throw e
        } catch (e: Exception) {
            throw BundleUnreadable("This bundle could not be read: ${e.message ?: "unreadable"}")
        }
    }

    /**
     * What is in [apk].
     *
     * @param first is handed everything but the signature as soon as that is read. Android checks
     *   the whole file against its signature before it says who signed it, which on a large game is
     *   seconds, and the name, the version and the rest don't need it.
     */
    suspend fun inspect(apk: VPath, first: (suspend (ApkInfo) -> Unit)? = null): ApkInfo = withContext(Dispatchers.IO) {
        inPlace(apk)?.let { return@withContext it }
        val held = if (BundleRoute.isBundle(apk.name)) bundle(apk) else null
        val whole = if (held != null) runCatching { vfs.stat(apk)?.size }.getOrNull() else null
        val os = readableApk(apk)
        val file = File(os)
        val warnings = ArrayList<String>()

        val pm = context.packageManager
        val pkgInfo = runCatching {
            pm.getPackageArchiveInfo(os, PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES)
        }.getOrNull()
        if (pkgInfo == null) warnings += "Android's own parser could not read this APK."

        val manifest = runCatching {
            ZipFile(file).use { zip ->
                val entry = zip.getEntry("AndroidManifest.xml") ?: return@use null
                zip.getInputStream(entry).use { Arsc.alone { AndroidManifestBlock.load(it) } }
            }
        }.getOrNull()
        if (manifest == null) warnings += "AndroidManifest.xml could not be decoded."

        val dexEntries = ArrayList<String>()
        val abis = LinkedHashSet<String>()
        var classes = 0
        ZipFile(file).use { zip ->
            for (e in zip.entries()) {
                val n = e.name
                if (n.endsWith(".dex") && !n.contains('/')) dexEntries += n
                if (n.startsWith("lib/")) n.split('/').getOrNull(1)?.let { abis += it }
            }
            for (dexName in dexEntries) {
                currentCoroutineContext().ensureActive()
                // The header alone: it holds the count, and reading every dex whole to count its
                // classes is what kept this screen on a spinner for a large game.
                runCatching {
                    val head = ByteArray(ApkBytes.DEX_HEADER)
                    zip.getInputStream(zip.getEntry(dexName)).use { java.io.DataInputStream(it).readFully(head) }
                    classes += ApkBytes.dexClassCount(head) ?: 0
                }
            }
        }

        fun facts(signer: ByteArray?, read: Boolean) = assemble(
            pkgInfo = pkgInfo,
            manifest = manifest,
            fallbackLabel = if (held != null) apk.name.substringBeforeLast('.') else file.nameWithoutExtension,
            dexEntries = dexEntries,
            classCount = classes,
            abis = (abis + held?.processors.orEmpty()).toList(),
            signerDer = signer,
            sizeBytes = whole ?: file.length(),
            warnings = warnings,
        ).copy(signerRead = read, bundle = held)

        first?.invoke(facts(null, read = false))
        val signer = runCatching {
            pm.getPackageArchiveInfo(os, PackageManager.GET_SIGNING_CERTIFICATES)
        }.getOrNull()?.signingInfo?.apkContentsSigners?.firstOrNull()
        facts(signer?.toByteArray(), read = true)
    }

    /**
     * What an install needs to know, read by Android's own parser so it agrees with what installs:
     * the APK, whatever is installed under its package, and this phone. Null when the file can't be
     * read (not an APK, or one only a copy could be read from and that failed). The install
     * dialogue and the APK screen's Install both decide from this ([InstallCase.of]).
     *
     * Signers are every certificate in the signing lineage when there is one, else the current
     * signers, as SHA-256 hex: an APK whose key was rotated still carries the old certificate, and
     * it is that overlap with the installed copy which lets Android update over it.
     *
     * Reading the signature checks the whole file, which takes seconds on a large game; callers
     * run it behind a "Read the app" step.
     */
    suspend fun installFacts(apk: VPath): Triple<InstallCase.Apk, InstallCase.Installed?, InstallCase.Phone>? =
        installRead(apk)?.let { Triple(it.apk, it.installed, it.phone) }

    /** [installFacts] with the name and package the dialogue titles itself with, read in the same pass. */
    class InstallRead(
        val apk: InstallCase.Apk,
        val installed: InstallCase.Installed?,
        val phone: InstallCase.Phone,
        val label: String,
        val packageName: String,
    )

    suspend fun installRead(apk: VPath): InstallRead? = withContext(Dispatchers.IO) {
        try {
            val os = readableApk(apk)
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            val flags = if (android.os.Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            val info = pm.getPackageArchiveInfo(os, flags) ?: return@withContext null
            val abis = LinkedHashSet<String>()
            // Bug identified here: only the main APK's libraries were looked at. A bundle keeps them
            // in pieces of their own, so one with none for this phone was offered as if it would run.
            if (BundleRoute.isBundle(apk.name)) abis += bundle(apk).processors
            ZipFile(File(os)).use { zip ->
                for (e in zip.entries()) {
                    val n = e.name
                    if (n.startsWith("lib/")) n.split('/').getOrNull(1)?.takeIf { it.isNotBlank() }?.let { abis += it }
                }
            }
            val mine = InstallCase.Apk(
                versionCode = info.longVersionCode,
                versionName = info.versionName,
                minSdk = info.applicationInfo?.minSdkVersion?.takeIf { it > 0 },
                abis = abis.toList(),
                signers = signersOf(info),
            )
            val had = runCatching { pm.getPackageInfo(info.packageName, flags) }.getOrNull()?.let {
                InstallCase.Installed(it.longVersionCode, it.versionName, signersOf(it))
            }
            val label = info.applicationInfo?.let { runCatching { pm.getApplicationLabel(it).toString() }.getOrNull() }.orEmpty()
            InstallRead(
                mine, had,
                InstallCase.Phone(android.os.Build.VERSION.SDK_INT, android.os.Build.SUPPORTED_ABIS.toList()),
                label, info.packageName,
            )
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private fun signersOf(info: android.content.pm.PackageInfo): Set<String> {
        val raw: List<android.content.pm.Signature> = if (android.os.Build.VERSION.SDK_INT >= 28) {
            val si = info.signingInfo ?: return emptySet()
            (if (si.hasPastSigningCertificates()) si.signingCertificateHistory else si.apkContentsSigners)?.toList().orEmpty()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.toList().orEmpty()
        }
        return raw.map { sig ->
            java.security.MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
                .joinToString("") { b -> "%02x".format(b) }
        }.toSet()
    }

    /**
     * An APK on a share, read where it lies: the manifest, the resource table, the icon's files,
     * the dex headers and the signing block, through ranged reads. Step 3 of `REMOTE-FILES.md`.
     *
     * Android's parser reads the head [RangedApk] writes, so the label, permissions and
     * activities are its answers, as they are for a local file. The signer and the class count
     * come from the bytes, because a head has neither a signature nor dex bodies.
     *
     * @return null to read a staged copy instead: a file on this phone, a bundle, a small file
     *   (fetched whole, which is quicker), a server that ignores ranges, or an APK that would
     *   not read this way. Never throws for those.
     */
    private suspend fun inPlace(apk: VPath): ApkInfo? {
        if (BundleRoute.isBundle(apk.name) || !vfs.isRemote(apk)) return null
        val node = runCatching { vfs.stat(apk) }.getOrNull() ?: return null
        if (node.size < dev.niccc2007.filet.ops.RangedArchives.WHOLE_BELOW) return null
        if (!runCatching { vfs.supportsRanges(apk) }.getOrDefault(false)) return null
        val head = headFor(apk, node.size, node.mtime)
        val blocks = dev.niccc2007.filet.vfs.RangedBlocks(node.size) { from, until ->
            kotlinx.coroutines.runBlocking(Dispatchers.IO) { vfs.readRange(apk, from, until) }
        }
        val facts = runCatching { RangedApk(blocks).read(head, android.os.Build.VERSION.SDK_INT) }.getOrElse {
            dev.niccc2007.filet.log.FiletLog.w("ranged", "APK did not read in place, staging " + apk, it)
            head.delete()
            return null
        }
        dev.niccc2007.filet.log.FiletLog.i(
            "ranged",
            "read " + apk.name + " (" + node.size + " bytes) in " + blocks.requests + " requests, " + blocks.fetched + " bytes",
        )
        val warnings = ArrayList<String>()
        val pkgInfo = runCatching {
            context.packageManager.getPackageArchiveInfo(
                head.absolutePath,
                PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES,
            )
        }.getOrNull()
        // Without a source the label is looked up nowhere and comes back as the package name.
        pkgInfo?.applicationInfo?.apply {
            sourceDir = head.absolutePath
            publicSourceDir = head.absolutePath
        }
        if (pkgInfo == null) warnings += "Android's own parser could not read this APK."
        return assemble(
            pkgInfo = pkgInfo,
            manifest = facts.manifest,
            fallbackLabel = apk.name.substringBeforeLast('.'),
            dexEntries = facts.dexEntries,
            classCount = facts.classCount ?: NOT_COUNTED,
            abis = facts.nativeAbis,
            signerDer = facts.signer,
            sizeBytes = node.size,
            warnings = warnings,
        )
    }

    /**
     * Where the head of an APK on a share goes: named for its path, size and modification time,
     * so a changed APK gets a new head and never shows the old one's icon.
     */
    private fun headFor(apk: VPath, size: Long, mtime: Long): File {
        val dir = File(
            dev.niccc2007.filet.data.FiletStore.dir(context, dev.niccc2007.filet.data.FiletStore.Area.REMOTE),
            HEADS,
        )
        val key = dev.niccc2007.filet.ops.RangedArchives.keyOf(apk.toString(), size, mtime)
        trimHeads(dir, keep = key)
        return File(dir, "$key.apk")
    }

    /** At most [HEADS_KEPT] heads, the least recently used removed first. */
    private fun trimHeads(dir: File, keep: String) {
        val all = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".apk") }.orEmpty()
        if (all.size < HEADS_KEPT) return
        for (f in all.sortedBy { it.lastModified() }.take(all.size - HEADS_KEPT + 1)) {
            if (f.name != "$keep.apk") f.delete()
        }
    }

    /**
     * The icon inside an APK, at [px]: from the file itself when it is on this phone, from its
     * head when it is on a share and was read in place, and from a staged copy otherwise.
     */
    suspend fun icon(apk: VPath, px: Int): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
        if (BundleRoute.isBundle(apk.name)) {
            // Its own picture, else its main APK's.
            val picture = bundle(apk).icon?.let { entry -> source(apk).open(entry).use { dev.niccc2007.filet.media.Thumbnails.bundlePicture(it, px) } }
            return@withContext picture ?: dev.niccc2007.filet.media.Thumbnails.apkIcon(context, readableApk(apk), px)
        }
        val local = vfs.osPath(apk)
        if (local != null) return@withContext dev.niccc2007.filet.media.Thumbnails.apkIcon(context, local, px)
        if (!vfs.isRemote(apk)) return@withContext null
        val node = runCatching { vfs.stat(apk) }.getOrNull() ?: return@withContext null
        val head = headFor(apk, node.size, node.mtime)
        val source = head.takeIf { it.isFile }
            ?: staging?.stage(apk, node.size, node.mtime)
        source?.let {
            it.setLastModified(System.currentTimeMillis())
            dev.niccc2007.filet.media.Thumbnails.apkIcon(context, it.absolutePath, px)
        }
    }

    /** Everything the inspector shows, from whichever parsers answered. */
    private fun assemble(
        pkgInfo: android.content.pm.PackageInfo?,
        manifest: AndroidManifestBlock?,
        fallbackLabel: String,
        dexEntries: List<String>,
        classCount: Int,
        abis: List<String>,
        signerDer: ByteArray?,
        sizeBytes: Long,
        warnings: List<String>,
    ): ApkInfo {
        val pm = context.packageManager
        val cert = signerDer?.let {
            runCatching {
                java.security.cert.CertificateFactory.getInstance("X.509")
                    .generateCertificate(it.inputStream()) as java.security.cert.X509Certificate
            }.getOrNull()
        }
        return ApkInfo(
            label = pkgInfo?.applicationInfo?.let { pm.getApplicationLabel(it).toString() }
                ?: manifest?.applicationLabelString
                ?: fallbackLabel,
            packageName = pkgInfo?.packageName ?: manifest?.packageName ?: "unknown",
            versionName = pkgInfo?.versionName ?: manifest?.versionName ?: "",
            versionCode = pkgInfo?.longVersionCode ?: (manifest?.versionCode?.toLong() ?: 0L),
            minSdk = pkgInfo?.applicationInfo?.minSdkVersion ?: manifest?.minSdkVersion ?: 0,
            targetSdk = pkgInfo?.applicationInfo?.targetSdkVersion ?: manifest?.targetSdkVersion ?: 0,
            compileSdk = manifest?.compileSdkVersion,
            debuggable = manifest?.isDebuggable == true,
            permissions = (pkgInfo?.requestedPermissions?.toList() ?: manifest?.usesPermissions ?: emptyList()).sorted(),
            activities = pkgInfo?.activities?.mapNotNull { it.name }?.sorted() ?: emptyList(),
            dexEntries = dexEntries,
            classCount = classCount,
            nativeAbis = abis,
            signerSubject = cert?.subjectX500Principal?.name,
            signerSha256 = cert?.let {
                java.security.MessageDigest.getInstance("SHA-256").digest(it.encoded)
                    .joinToString(":") { b -> "%02X".format(b) }
            },
            sizeBytes = sizeBytes,
            warnings = warnings,
        )
    }

    /**
     * How many of [permissions] Android classes as dangerous.
     *
     * Asked of the platform per permission rather than matched against a list kept here: the
     * set changes with the API level, and a list in this file would be wrong on some devices
     * and right on others with nothing to say which.
     *
     * A permission the platform does not know - one an app declares for itself - is not counted
     * as dangerous, because it is not a runtime grant and reporting it as one inflates the
     * number that is supposed to mean something.
     */
    suspend fun dangerousCount(permissions: List<String>): Int = dangerous(permissions).size

    /**
     * Which of these permissions Android itself classes as dangerous.
     *
     * The names rather than a count, because the inspector needs both: the count for the one line
     * it shows up front, and the names to put those permissions at the top of the list and mark
     * them. A list of sixty permissions in declaration order asks the reader to know which of them
     * matter, which is the question they opened the inspector to have answered.
     *
     * Asked of the platform, never matched against a table: the protection level of a permission
     * is a property of the device's own definition of it, and a baked-in list is wrong on any
     * device that defines one differently.
     */
    suspend fun dangerous(permissions: List<String>): Set<String> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        permissions.filterTo(LinkedHashSet()) { name ->
            runCatching {
                val info = pm.getPermissionInfo(name, 0)
                @Suppress("DEPRECATION")
                val level = info.protectionLevel
                (level and android.content.pm.PermissionInfo.PROTECTION_MASK_BASE) ==
                    android.content.pm.PermissionInfo.PROTECTION_DANGEROUS
            }.getOrDefault(false)
        }
    }

    companion object {
        /**
         * What dexlib2 and baksmali are told when READING.
         *
         * Reading is forgiving - a high level simply means every opcode has a name - so this
         * is deliberately generous and can move forward with new Android releases.
         */
        const val READ_API_LEVEL = 35

        /** [ApkInfo.classCount] when a dex header on a share would not read: shown as not counted. */
        const val NOT_COUNTED = -1

        /** The folder, in the remote-files cache, that heads of APKs on shares are written to. */
        const val HEADS = "apk-heads"

        /** Heads kept: each is the manifest, the resource table and an icon, a few hundred KB. */
        const val HEADS_KEPT = 24

        /** How a bundle's copied main APK ends, and how many are kept: the last few looked at. */
        private const val BASE = "-base.apk"
        private const val BASES_KEPT = 4
    }
}
