package dev.niccc2007.filet.apk

import android.content.Context
import android.content.pm.PackageManager
import com.android.tools.smali.baksmali.Adaptors.ClassDefinition
import com.android.tools.smali.baksmali.BaksmaliOptions
import com.android.tools.smali.baksmali.formatter.BaksmaliFormatter
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.smali.Smali
import com.android.tools.smali.smali.SmaliOptions
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import dev.niccc2007.filet.jobs.JobLedger
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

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
     * A split bundle is not an APK, it is a zip holding several. Everything the inspector
     * shows - label, version, permissions, signature - lives in the BASE apk inside it, so the
     * base is copied out to the cache and read as an ordinary APK.
     *
     * Bug identified: a bundle had nowhere to go. Tapping one mounted it as an archive, and
     * the only route to Install was a screen a bundle could never reach, so it read as an app
     * Filet could open but not install.
     *
     * Copied rather than streamed because the platform's own parser takes a path and nothing
     * else. Only the base, so the cost is one APK rather than the whole bundle.
     */
    private suspend fun readableApk(apk: VPath): String {
        vfs.osPath(apk)?.let { if (!BundleRoute.isBundle(apk.name)) return it }
        if (!BundleRoute.isBundle(apk.name)) {
            // A file on a share has no path, and the parsers here all take one. Staging a copy
            // is what turns "Inspect APKs from local storage" - accurate and useless - into the
            // feature working. See RemoteStaging, and REMOTE-FILES.md for why this is the last
            // resort rather than the first move.
            val node = runCatching { vfs.stat(apk) }.getOrNull()
            val staged = staging?.stage(apk, node?.size ?: -1L, node?.mtime ?: 0L)
            if (staged != null) return staged.absolutePath
            throw IllegalArgumentException("Inspect APKs from local storage.")
        }
        // A bundle with no path here - on a share, or on another app's drive - is read from a
        // copy of the whole bundle, since its members are reached by seeking.
        val on = vfs.osPath(apk)
            ?: runCatching { vfs.stat(apk) }.getOrNull()?.let { staging?.stage(apk, it.size, it.mtime)?.absolutePath }
            ?: throw IllegalArgumentException("Inspect bundles from local storage.")
        val mount = ArchiveProvider.mount(on)
        val members = runCatching { vfs.list(mount) }.getOrElse {
            throw IllegalArgumentException("This bundle could not be read: ${it.message ?: "unreadable"}")
        }
        val base = SplitPackage.baseOf(members.map { it.name })
            ?: throw IllegalArgumentException("There is no base APK inside this bundle.")
        val member = members.first { it.name == base }
        // A Locker bundle's base goes to Filet's private cache, which every lock empties.
        val out = dev.niccc2007.filet.data.FiletStore.dirFor(
            context, dev.niccc2007.filet.data.FiletStore.Area.BUNDLES, apk,
        ).resolve(apk.name.substringBeforeLast('.') + "-base.apk")
        // Re-extracted each time rather than cached on name: the bundle may have been replaced
        // with a different build carrying the same filename, and showing the previous one's
        // permissions would be worse than the wait.
        // Off the calling thread: the bundle may be on a mounted share, and a socket read on
        // the main thread throws rather than merely stalling.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            vfs.openRead(member.path).use { input -> out.outputStream().use { input.copyTo(it) } }
        }
        return out.absolutePath
    }

    suspend fun inspect(apk: VPath): ApkInfo = withContext(Dispatchers.IO) {
        inPlace(apk)?.let { return@withContext it }
        val os = readableApk(apk)
        val file = File(os)
        val warnings = ArrayList<String>()

        val pm = context.packageManager
        val pkgInfo = runCatching {
            pm.getPackageArchiveInfo(
                os,
                PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES or
                    PackageManager.GET_SIGNING_CERTIFICATES,
            )
        }.getOrNull()
        if (pkgInfo == null) warnings += "Android's own parser could not read this APK."

        val manifest = runCatching {
            ZipFile(file).use { zip ->
                val entry = zip.getEntry("AndroidManifest.xml") ?: return@use null
                zip.getInputStream(entry).use { AndroidManifestBlock.load(it) }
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
                runCatching {
                    val bytes = zip.getInputStream(zip.getEntry(dexName)).use { it.readBytes() }
                    classes += DexBackedDexFile(Opcodes.forApi(READ_API_LEVEL), bytes).classes.size
                }
            }
        }

        val signer = pkgInfo?.signingInfo?.apkContentsSigners?.firstOrNull()

        assemble(
            pkgInfo = pkgInfo,
            manifest = manifest,
            fallbackLabel = file.nameWithoutExtension,
            dexEntries = dexEntries,
            classCount = classes,
            abis = abis.toList(),
            signerDer = signer?.toByteArray(),
            sizeBytes = file.length(),
            warnings = warnings,
        )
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
        val local = vfs.osPath(apk)
        if (local != null) return@withContext dev.niccc2007.filet.media.Thumbnails.apkIcon(context, local, px)
        if (!vfs.isRemote(apk)) return@withContext null
        val node = runCatching { vfs.stat(apk) }.getOrNull() ?: return@withContext null
        val head = headFor(apk, node.size, node.mtime)
        val source = head.takeIf { it.isFile }
            ?: if (BundleRoute.isBundle(apk.name)) null else staging?.stage(apk, node.size, node.mtime)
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
     * What is already installed under this package name, read from `PackageManager`.
     *
     * Both halves of the answer come from the same source the installer itself consults, so the
     * comparison predicts what the installer will do rather than describing what the file
     * contains. A package that is not installed is an ordinary answer, not a failure.
     */
    suspend fun installedFacts(packageName: String): Pair<Long?, String?> =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val info = runCatching {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            }.getOrNull() ?: return@withContext null to null

            val signer = info.signingInfo?.apkContentsSigners?.firstOrNull()
            val digest = signer?.let { sig ->
                runCatching {
                    val cert = java.security.cert.CertificateFactory.getInstance("X.509")
                        .generateCertificate(sig.toByteArray().inputStream())
                            as java.security.cert.X509Certificate
                    java.security.MessageDigest.getInstance("SHA-256").digest(cert.encoded)
                        .joinToString(":") { b -> "%02X".format(b) }
                }.getOrNull()
            }
            info.longVersionCode to digest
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

    /**
     * Write a working copy: every dex as a `smali_classesN` tree, everything else verbatim.
     *
     * Dexes are read one at a time. Loading all of them at once is exactly what makes the
     * popular on-device tools fall over on a large app.
     */
    suspend fun decompile(apk: VPath, workDir: File, onProgress: (String, Float?) -> Unit = { _, _ -> }): File =
        withContext(Dispatchers.IO) {
            val os = vfs.osPath(apk) ?: throw IllegalArgumentException("Decompile APKs from local storage.")
            val file = File(os)
            workDir.deleteRecursively()
            workDir.mkdirs()

            ZipFile(file).use { zip ->
                fun isDex(name: String) = name.endsWith(".dex") && !name.contains('/')
                val files = zip.entries().asSequence().filter { !it.isDirectory }.toList()
                val dexEntries = files.filter { isDex(it.name) }
                // The zip says how big every entry is before a byte is read, and a dex says how
                // many classes it holds once loaded: enough for a bar that means something.
                val copyBytes = files.filter { !isDex(it.name) }.sumOf { it.size.coerceAtLeast(0) }
                val bar = ApkProgress.decompile(dexEntries.map { it.size })
                val report = ApkReporter(onProgress)
                var copied = 0L
                for (e in files) {
                    currentCoroutineContext().ensureActive()
                    val name = e.name
                    if (isDex(name)) continue   // handled below
                    val out = File(workDir, "original/$name")
                    out.parentFile?.mkdirs()
                    zip.getInputStream(e).use { input -> out.outputStream().use { input.copyTo(it) } }
                    copied += e.size.coerceAtLeast(0)
                    report.report("resources", bar.at(0, if (copyBytes > 0) copied.toDouble() / copyBytes else 1.0))
                }

                for ((i, entry) in dexEntries.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    val dexName = entry.name
                    report.report(dexName, bar.at(i + 1, 0.0))
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    val dex = DexBackedDexFile(Opcodes.forApi(READ_API_LEVEL), bytes)
                    val root = File(workDir, smaliDirFor(dexName))
                    root.mkdirs()
                    val options = BaksmaliOptions().apply {
                        apiLevel = READ_API_LEVEL
                        parameterRegisters = true
                        localsDirective = true
                        sequentialLabels = true
                        debugInfo = true
                    }
                    val classes = dex.classes
                    var done = 0
                    for (classDef in classes) {
                        currentCoroutineContext().ensureActive()
                        report.report(dexName, bar.at(i + 1, done++.toDouble() / classes.size.coerceAtLeast(1)))
                        val type = classDef.type
                        if (!type.startsWith("L") || !type.endsWith(";")) continue
                        val rel = type.substring(1, type.length - 1) + ".smali"
                        val target = File(root, rel)
                        target.parentFile?.mkdirs()
                        target.bufferedWriter().use { w ->
                            BaksmaliFormatter().getWriter(w).use { writer ->
                                ClassDefinition(options, classDef).writeTo(writer)
                            }
                        }
                    }
                }
            }
            workDir
        }

    /**
     * Assemble the smali trees back to dex, repack, and sign.
     *
     * @return the signed APK.
     *
     * The original APK is the source for every non-dex entry, so resources, assets and native
     * libraries are byte-identical to what came in. Only the dexes are rebuilt, which keeps
     * the blast radius of a rebuild to the thing that was actually edited.
     */
    suspend fun rebuild(
        workDir: File,
        originalApk: VPath,
        outUnsigned: File,
        /**
         * The APK's own `minSdkVersion`, and the thing that decides the **dex format
         * version** smali writes.
         *
         * This is not a detail. smali picks the newest dex format the given API level allows,
         * so assembling at [READ_API_LEVEL] emits DEX 041 - which no runtime below API 35
         * can load. The rebuilt APK then installs happily and dies the moment a class is
         * touched, on every device the app actually supports. Assembling at the app's own
         * minimum keeps the output loadable everywhere the original was.
         */
        minSdk: Int,
        onProgress: (String, Float?) -> Unit = { _, _ -> },
    ): File = withContext(Dispatchers.IO) {
        val os = vfs.osPath(originalApk) ?: throw IllegalArgumentException("Rebuild from local storage.")
        val original = File(os)
        val smaliDirs = workDir.listFiles { f -> f.isDirectory && f.name.startsWith("smali") }
            ?.sortedBy { it.name } ?: emptyList()
        require(smaliDirs.isNotEmpty()) { "No smali folders in the working copy." }

        val bar = ApkProgress.rebuild(smaliDirs.map { d -> d.walk().count { it.isFile && it.name.endsWith(".smali") } })
        val report = ApkReporter(onProgress)
        val dexOut = LinkedHashMap<String, File>()
        for ((i, dir) in smaliDirs.withIndex()) {
            currentCoroutineContext().ensureActive()
            report.report("assembling ${dir.name}", bar.at(i, 0.0))
            val dexName = dexNameFor(dir.name)
            val target = File(workDir, "build/$dexName")
            target.parentFile?.mkdirs()
            val options = SmaliOptions().apply {
                apiLevel = minSdk.coerceIn(MIN_WRITE_API_LEVEL, READ_API_LEVEL)
                outputDexFile = target.absolutePath
                jobs = Runtime.getRuntime().availableProcessors().coerceAtMost(4)
            }
            val ok = Smali.assemble(options, listOf(dir.absolutePath))
            require(ok) { "smali failed to assemble ${dir.name}" }
            dexOut[dexName] = target
        }

        val repack = smaliDirs.size
        report.report("repacking", bar.at(repack, 0.0))
        outUnsigned.parentFile?.mkdirs()
        ZipOutputStream(outUnsigned.outputStream().buffered()).use { zos ->
            ZipFile(original).use { zip ->
                val entries = zip.size().coerceAtLeast(1)
                var seen = 0
                for (e in zip.entries()) {
                    currentCoroutineContext().ensureActive()
                    report.report("repacking", bar.at(repack, seen++.toDouble() / entries))
                    if (e.isDirectory) continue
                    val name = e.name
                    // The signature of the ORIGINAL is worthless once a dex changes, and
                    // leaving it in produces an APK that fails verification rather than one
                    // that is unsigned.
                    if (name.startsWith("META-INF/") &&
                        (name.endsWith(".SF") || name.endsWith(".RSA") || name.endsWith(".DSA") ||
                            name == "META-INF/MANIFEST.MF")
                    ) continue
                    if (dexOut.containsKey(name)) continue

                    val edited = File(workDir, "original/$name")
                    val entry = ZipEntry(name)
                    if (e.method == ZipEntry.STORED) {
                        entry.method = ZipEntry.STORED
                        entry.size = e.size
                        entry.compressedSize = e.compressedSize
                        entry.crc = e.crc
                    }
                    zos.putNextEntry(entry)
                    if (edited.isFile) edited.inputStream().use { it.copyTo(zos) }
                    else zip.getInputStream(e).use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            for ((name, f) in dexOut) {
                zos.putNextEntry(ZipEntry(name))
                f.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        outUnsigned
    }

    /**
     * Rebuild from the working copy and sign the result.
     *
     * The whole pipeline lives here rather than in the ViewModel because every step needs a
     * real `java.io.File` - apksig, smali and ARSCLib all refuse streams - and R3 keeps that
     * confined to this package.
     *
     * @return the signed APK, beside the original.
     */
    suspend fun rebuildAndSign(
        original: VPath,
        workDir: File,
        keys: SigningKeys,
        key: SigningKey,
        /**
         * Leave null to read it out of the APK, which is almost always what is wanted.
         *
         * It decides both the dex format smali writes and which signature schemes apksig
         * emits, so a caller guessing it wrong produces an APK that installs and then fails -
         * and a caller has no reason to know it better than the manifest does.
         */
        minSdk: Int? = null,
        onProgress: (String, Float?) -> Unit = { _, _ -> },
    ): VPath = withContext(Dispatchers.IO) {
        val sdk = minSdk ?: runCatching { inspect(original).minSdk }.getOrDefault(MIN_WRITE_API_LEVEL)
        val unsigned = File(workDir, "build/unsigned.apk")
        rebuild(workDir, original, unsigned, sdk, onProgress)
        onProgress("signing", (1 - ApkProgress.SIGN_SHARE).toFloat())
        val parent = original.parent ?: error("nowhere to put the result")
        val out = File(parent.path, original.name.removeSuffix(".apk") + "-filet.apk")
        keys.sign(key, unsigned, out, sdk)
        VPath.of("local", out.absolutePath.replace(File.separatorChar, '/'))
    }

    /** Re-sign an APK without changing anything in it. */
    suspend fun signOnly(
        apk: VPath,
        keys: SigningKeys,
        key: SigningKey,
        /** Null reads it from the APK - see [rebuildAndSign]. */
        minSdk: Int? = null,
    ): VPath = withContext(Dispatchers.IO) {
        val os = vfs.osPath(apk) ?: error("Sign APKs from local storage.")
        val sdk = minSdk ?: runCatching { inspect(apk).minSdk }.getOrDefault(MIN_WRITE_API_LEVEL)
        val parent = apk.parent ?: error("nowhere to put the result")
        val out = File(parent.path, apk.name.removeSuffix(".apk") + "-signed.apk")
        keys.sign(key, File(os), out, sdk)
        VPath.of("local", out.absolutePath.replace(File.separatorChar, '/'))
    }

    /** Read the binary manifest out of an APK for editing. */
    suspend fun readManifest(apk: VPath): AndroidManifestBlock = withContext(Dispatchers.IO) {
        val os = vfs.osPath(apk) ?: throw IllegalArgumentException("Read APKs from local storage.")
        ZipFile(File(os)).use { zip ->
            val entry = zip.getEntry("AndroidManifest.xml")
                ?: throw IllegalStateException("No AndroidManifest.xml in this APK.")
            zip.getInputStream(entry).use { AndroidManifestBlock.load(it) }
        }
    }

    /**
     * Write an edited manifest into the working copy.
     *
     * The manifest lands in `original/`, where [rebuild] prefers it over the entry from the
     * source APK. Editing it in place inside the APK is not an option: a zip is not a
     * random-access format once entry sizes change.
     */
    suspend fun writeManifest(workDir: File, manifest: AndroidManifestBlock) = withContext(Dispatchers.IO) {
        manifest.refresh()
        val out = File(workDir, "original/AndroidManifest.xml")
        out.parentFile?.mkdirs()
        out.outputStream().use { manifest.writeBytes(it) }
    }

    private fun smaliDirFor(dexName: String): String = when (dexName) {
        "classes.dex" -> "smali"
        else -> "smali_" + dexName.removeSuffix(".dex")
    }

    private fun dexNameFor(dirName: String): String = when (dirName) {
        "smali" -> "classes.dex"
        else -> dirName.removePrefix("smali_") + ".dex"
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

        /**
         * The floor used when WRITING, so a broken or absent `minSdkVersion` cannot produce a
         * dex older than Filet's own minimum.
         */
        const val MIN_WRITE_API_LEVEL = 26
    }
}
