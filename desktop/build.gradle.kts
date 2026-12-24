import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose)
}

/**
 * The desktop tool's own version, on its own release line.
 *
 * Not the app's. `docs/RELEASES.md` sets out why: the two are different products on different
 * schedules, the tool tags `filet-desktop-network-tool-vX.Y.Z`, and `ReleaseTags.kt` filters the
 * phone's updater on that shape so a desktop release can never be offered to a phone.
 */
val toolVersion = "0.3.0"

/**
 * What the build is made from, for names that must change with it (the class archive's): the commit,
 * or "dev" outside git.
 */
val buildTag: String = runCatching {
    providers.exec { commandLine("git", "rev-parse", "--short=8", "HEAD") }.standardOutput.asText.get().trim()
}.getOrNull()?.takeIf { it.isNotEmpty() } ?: "dev"

version = toolVersion

/**
 * The version as a resource, so a jar run knows it too and the updater compares against the
 * number this build was given rather than one read from a launcher that may not exist.
 */
val versionResource = tasks.register("versionResource") {
    val out = layout.buildDirectory.dir("generated/version")
    val v = toolVersion
    inputs.property("version", v)
    outputs.dir(out)
    doLast { out.get().file("filet-desktop.version").asFile.apply { parentFile.mkdirs(); writeText(v) } }
}
sourceSets.main { resources.srcDir(versionResource) }

/**
 * 21, not the 17 the shared modules target.
 *
 * Those two are consumed by an Android build and are pinned to its floor. Nothing consumes this
 * module, so it takes the JVM it is packaged with - and `jpackage`, which is how this ships to a
 * machine that has never had a JVM on it, wants a recent one.
 */
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

dependencies {
    // The protocol and the server, the same copy the phone runs.
    implementation(project(":core-dav"))
    implementation(project(":core-vfs-jvm"))

    implementation(compose.desktop.currentOs)
    // Compose Desktop draws on Swing's event thread, so that thread is this module's `Main`
    // dispatcher. Without it `Dispatchers.Main` has no implementation and throws on first use.
    implementation(libs.kotlinx.coroutines.swing)

    // For real here, not `compileOnly`. `:core-dav` leaves `org.json` unimplemented because
    // `android.jar` supplies it on the phone; a desktop JVM supplies nothing, so the shared
    // share codec would throw `NoClassDefFoundError` the first time a share list was saved.
    implementation(libs.json)

    // mDNS. Both halves of the tool: advertising what this PC offers, and listening for phones.
    implementation(libs.jmdns)

    // The native mount calls. See `mount/` for which symbol each OS needs.
    implementation(libs.jna)
    implementation(libs.jna.platform)

    // A share's QR, for the phone's scanner. zxing's core, the encoder the phone draws its own
    // share codes with - pure Java, no camera or platform code.
    implementation(libs.zxing)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

/** The window's settings for Java; the tool's own are in `jvmArgs` below, and `windowLauncher` keeps the two apart. */
val windowJvm: List<String> = "\$APPDIR/fdnt-$toolVersion-$buildTag.jsa".let { cds ->
    listOf(
        "-XX:SharedArchiveFile=$cds", "-Dfdnt.cds=$cds",
        "-XX:+UseSerialGC", "-Xms24m", "-Xmx256m", "-XX:MinHeapFreeRatio=15", "-XX:MaxHeapFreeRatio=30", "-Xss512k",
    )
}

compose.desktop {
    application {
        mainClass = "dev.niccc2007.filet.desktop.MainKt"
        /**
         * The class archive (AppCDS): Compose's ~6,800 classes mapped in one go instead of read and
         * checked one by one, measured 2.2 s -> 1.3 s to the first frame.
         *
         * A static archive, made once per build on the PC it runs on (`CdsArchive`), from the class
         * list shipped in the app's resources, into the app's own folder (`$APPDIR`; the install is
         * per user, so it is writable). Its name carries the build, so an update never maps the last
         * build's archive, and the app deletes the old ones.
         *
         * Not `-XX:+AutoCreateSharedArchive`: that records every start until the process exits
         * normally, and recording measured 10-14 s to the first frame; a tray app that Windows kills
         * at shutdown would record at every start. Until the archive exists the JVM prints one
         * warning and starts as before.
         */
        /**
         * The process that is always there: sharing, drives and the tray. Measured idle at 48 MB with
         * these against 353 MB with Java's own choices, which reserve for a server: a collector thread
         * a core, a heap a quarter of the PC, and two compilers. A share still sends as fast; the disk
         * and the network are what it waits for.
         */
        jvmArgs += listOf(
            "-XX:+UseSerialGC", "-Xms8m", "-Xmx128m", "-XX:MinHeapFreeRatio=10", "-XX:MaxHeapFreeRatio=25", "-XX:-ShrinkHeapInSteps",
            "-Xss256k", "-XX:ReservedCodeCacheSize=32m", "-XX:TieredStopAtLevel=1", "-Dsun.java2d.d3d=false",
        )

        /**
         * The JDK `jlink` and `jpackage` come from, as a toolchain and not a path.
         *
         * Left alone it is the JVM Gradle runs on, and from Android Studio that is its JBR - a JDK
         * 21 with no `jpackage`, so every installer task stopped at `checkRuntime`. Adoptium by
         * vendor, because "any 21" matches the JBR again; the foojay resolver in settings fetches
         * it where it is not installed. A machine that cannot resolve one at all (offline, nothing
         * installed) keeps the old default, so tests and the jar still build there - only the
         * installers need it.
         */
        runCatching {
            javaToolchains.launcherFor {
                languageVersion = JavaLanguageVersion.of(21)
                vendor = JvmVendorSpec.ADOPTIUM
            }.get().metadata.installationPath.asFile.absolutePath
        }.getOrNull()?.let { javaHome = it }

        nativeDistributions {
            // The adb Elevated access starts phones with over USB (see fetchAdb below), shipped
            // beside the app and found through `compose.application.resources.dir`.
            appResourcesRootDir.set(layout.buildDirectory.dir("adb-resources"))
            /**
             * What `jpackage` is allowed to build here.
             *
             * `packageDistributionForCurrentOS` picks the one that matches, and each needs a
             * tool the OS does not ship by default - WiX for EXE and MSI, `dpkg-deb` for DEB. So the
             * build scripts default to `createDistributable`, which needs nothing but the JDK
             * and produces a runnable folder; the installer is the step after that.
             *
             * **DMG is deliberately absent, and it is not an oversight.** Apple requires a
             * bundle version with a major of at least 1, so `0.1.0` is rejected outright at
             * configuration time - the only ways to add it are to lie about the version on one
             * platform or to ship a 1.0 nobody meant. Neither is worth doing for a format that
             * cannot be built or tested here anyway. It goes in when there is a Mac to run it
             * on, with a mapped bundle version and a note saying what the mapping is.
             */
            targetFormats(TargetFormat.Exe, TargetFormat.Msi, TargetFormat.Deb)

            packageName = "Filet Desktop Network Tool"
            packageVersion = toolVersion
            description = "Offer folders from this PC to Filet on your phone, and mount what the phone offers back."
            vendor = "Niccc2007"
            // GPL-3, the same as the rest of the repository. `:core-dav` is linked, so it could
            // not be anything else even if that were wanted.
            licenseFile.set(rootProject.file("LICENSE"))

            /**
             * The modules `jlink` has to keep.
             *
             * A packaged distribution carries a cut-down runtime, and `jpackage` cannot see
             * which modules are reached reflectively. Each of these is reached that way:
             *
             *  - `java.naming` - JmDNS
             *  - `java.instrument`, `jdk.unsupported` - Compose and JNA's native loader
             *  - `java.prefs` - where the autostart check and the config path are read from
             *  - `java.sql` - Compose's resource loading pulls it in on Windows
             *  - `java.net.http` - the mount probe. `HttpURLConnection` rejects PROPFIND, so
             *    the pre-mount check uses `HttpClient`; leaving this out does not degrade the
             *    probe, it makes EVERY packaged mount fail as "could not be reached", because
             *    the probe catches `NoClassDefFoundError` and reports unreachable.
             *
             * Leaving one out produces a distribution that starts and then fails at the moment
             * the feature is used, which is the worst shape of failure available here.
             */
            modules(
                "java.naming", "java.instrument", "jdk.unsupported", "java.prefs", "java.sql",
                "java.net.http",
            )

            windows {
                // Spaces are fine in the Start-menu name but not in a shortcut's file name, and
                // an MSI upgrade is keyed on this UUID - change it and an upgrade installs a
                // second copy beside the first rather than replacing it.
                upgradeUuid = "8E3C4C2A-6A5E-4D13-9B0F-7A2D1C4E5F60"
                menuGroup = "Filet"
                // The phone's folder mark at every size Explorer asks for; see icons/make_icons.py.
                iconFile.set(project.file("icons/filet.ico"))
                shortcut = true
                /**
                 * Per user, in the profile, not Program Files.
                 *
                 * Decision: an app that updates itself must be able to replace its own files, and
                 * under Program Files every update needed an administrator - a UAC prompt for each
                 * build installed here and each release from GitHub. In the profile no update asks
                 * for anything, as with the user installers of VS Code or Discord. No folder choice
                 * either: an upgrade installs to the default folder, so a chosen one would be left
                 * behind with the old copy in it.
                 */
                perUserInstall = true
                dirChooser = false
            }
            linux {
                packageName = "filet-desktop-network-tool"
                iconFile.set(project.file("src/main/resources/filet.png"))
                menuGroup = "Utility"
            }
            macOS {
                bundleID = "dev.niccc2007.filet.desktop"
            }
        }
    }
}

/**
 * The window's own launcher, "Filet Desktop.exe" beside the tool's: the same program started with
 * `--window` and the window's memory settings, which a launcher takes only from its own .cfg. The tool
 * starts it; nothing else does, so it has no shortcut.
 *
 * The installers are then made from this folder, so what is installed is what was built here.
 */
val windowLauncher = "Filet Desktop"
val toolImage = layout.buildDirectory.dir("compose/binaries/main/app/Filet Desktop Network Tool")
tasks.matching { it.name == "createDistributable" }.configureEach {
    val windowJvm = windowJvm
    val image = toolImage
    val name = windowLauncher
    inputs.property("windowJvm", windowJvm)
    doLast {
        val dir = image.get().asFile
        val exe = File(dir, "${dir.name}.exe")
        if (!exe.isFile) return@doLast
        exe.copyTo(File(dir, "$name.exe"), overwrite = true)
        val cfg = File(dir, "app/${dir.name}.cfg").readLines().filterNot { l ->
            l.startsWith("java-options=-X") || l.startsWith("java-options=-Dsun.java2d")
        }
        val at = cfg.indexOf("[JavaOptions]") + 1
        check(at > 0) { "The launcher's .cfg has no [JavaOptions]" }
        File(dir, "app/$name.cfg").writeText(
            (cfg.take(at) + windowJvm.map { "java-options=$it" } + cfg.drop(at) + listOf("", "[ArgOptions]", "arguments=--window")).joinToString("\n", postfix = "\n"),
        )
    }
}

/**
 * jpackage's own installer template with one thing added: the registry key other programs find the
 * tool by (`core/Announced`) goes with the tool when it is uninstalled, whichever way that is done.
 *
 * jpackage has no option for the registry, only a folder of files to use in place of its own. The
 * template is taken from the JDK that makes the installer and added to, so a newer JDK's changes come
 * along, and one that no longer has the two places this goes stops the build instead of leaving it out.
 */
val installerTemplate by tasks.registering {
    val out = layout.buildDirectory.dir("installer-template")
    val home = providers.provider { compose.desktop.application.javaHome }
    inputs.property("javaHome", home)
    outputs.dir(out)
    doLast {
        val jmod = File(home.get(), "jmods/jdk.jpackage.jmod")
        val own = ZipFile(jmod).use { z ->
            z.getInputStream(z.getEntry("classes/jdk/jpackage/internal/resources/main.wxs")).bufferedReader().readText()
        }
        val root = """<Directory Id="TARGETDIR" Name="SourceDir"/>"""
        val files = """<ComponentGroupRef Id="Files"/>"""
        check(root in own && files in own) { "jpackage's main.wxs in $jmod has changed; the uninstall of the registry key has nowhere to go" }
        val key = """
    <DirectoryRef Id="TARGETDIR">
      <Component Id="FiletAnnounced" Guid="{5B1E8C39-7D0B-4C0E-9C63-2E6C1B7A40D5}">
        <RegistryKey Root="HKCU" Key="Software\Filet\FDNT" ForceDeleteOnUninstall="yes">
          <RegistryValue Name="Contract" Type="integer" Value="1" KeyPath="yes"/>
        </RegistryKey>
      </Component>
    </DirectoryRef>"""
        out.get().asFile.apply { mkdirs() }.resolve("main.wxs")
            .writeText(own.replace(root, root + key).replace(files, files + """<ComponentRef Id="FiletAnnounced"/>"""))
    }
}

interface Runs { @get:Inject val exec: ExecOperations }

/**
 * The two Windows installers, made by jpackage from the folder above with [installerTemplate]. The
 * plugin's own call is replaced rather than followed: it empties the folder jpackage takes its files
 * from right before it runs, and offers no option for another.
 */
tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask>().matching { it.name == "packageMsi" || it.name == "packageExe" }.configureEach {
    if (System.getProperty("os.name").startsWith("Windows")) {
        dependsOn("createDistributable", installerTemplate)
        appImage.set(toolImage)
        val template = installerTemplate.map { it.outputs.files.singleFile }
        inputs.dir(template)
        val runs = objects.newInstance<Runs>()
        val type = if (name == "packageMsi") "msi" else "exe"
        val licence = rootProject.file("LICENSE")
        val version = toolVersion
        actions = emptyList()
        doLast {
            val to = destinationDir.get().asFile
            to.deleteRecursively()
            to.mkdirs()
            runs.exec.exec {
                // WiX, which jpackage looks for on the path; the plugin has fetched it.
                environment("PATH", wixToolsetDir.get().asFile.path + File.pathSeparator + System.getenv("PATH"))
                commandLine(
                    File(javaHome.get(), "bin/jpackage.exe").path, "--type", type, "--app-image", appImage.get().asFile.path,
                    "--dest", to.path, "--resource-dir", template.get().path, "--license-file", licence.path,
                    "--name", "Filet Desktop Network Tool", "--app-version", version, "--vendor", "Niccc2007",
                    "--description", "Offer folders from this PC to Filet on your phone, and mount what the phone offers back.",
                    "--win-per-user-install", "--win-shortcut", "--win-menu", "--win-menu-group", "Filet",
                    "--win-upgrade-uuid", "8E3C4C2A-6A5E-4D13-9B0F-7A2D1C4E5F60",
                )
            }
        }
    }
}

/**
 * Installs each installer this machine builds over the copy installed here, so a build is never
 * left waiting for someone to find it and run it.
 *
 * Runs after `packageMsi` or `packageExe` on Windows, from the MSI: it closes Filet Desktop Network Tool if it
 * is open, replaces the per-user install, and opens it again, sharing again if it was sharing.
 * See packaging/install-here.ps1. Never on CI (`CI` is set there), and `-PnoInstall` skips it.
 */
val installHere = tasks.register<Exec>("installHere") {
    group = "distribution"
    description = "Installs the MSI just built over the copy installed on this machine."
    dependsOn("packageMsi")
    val skip = providers.environmentVariable("CI").isPresent || providers.gradleProperty("noInstall").isPresent ||
        !System.getProperty("os.name").startsWith("Windows")
    onlyIf("on Windows, not CI, not -PnoInstall") { !skip }
    val msiDir = layout.buildDirectory.dir("compose/binaries/main/msi")
    val script = layout.projectDirectory.file("packaging/install-here.ps1").asFile
    val v = toolVersion
    doFirst {
        val msi = msiDir.get().asFile.listFiles { f -> f.name.endsWith("-$v.msi") }?.singleOrNull()
            ?: throw GradleException("No MSI for $v in ${msiDir.get().asFile}")
        commandLine("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", script.path, "-Msi", msi.path)
    }
}
tasks.matching { it.name == "packageMsi" || it.name == "packageExe" }.configureEach { finalizedBy(installHere) }

/**
 * adb for Windows, fetched from Google at a pinned release and checked against its SHA-256, then
 * kept to the four files it needs to run (adb.exe, its two USB DLLs, and its NOTICE of licences).
 *
 * Fetched at build time rather than kept in git: nine megabytes of binary in the history for
 * every update is what this avoids, and the checksum makes the download exactly the file it was
 * pinned to. adb's source is Apache-2.0 (the SDK terms leave open-source parts to their own
 * licence), and Filet Desktop uses an adb server already running on the PC before starting this one.
 */
val adbRelease = "37.0.4"
val adbSha256 = "03970b47fa3fa4115287c1ed1a47226bbee4d7af467abf42b31ddcdbac02722a"
val fetchAdb by tasks.registering {
    val out = layout.buildDirectory.dir("adb-resources/windows/adb")
    val zip = layout.buildDirectory.file("adb-download/platform-tools_r$adbRelease-win.zip")
    inputs.property("release", adbRelease)
    inputs.property("sha256", adbSha256)
    outputs.dir(out)
    doLast {
        val z = zip.get().asFile
        if (!z.isFile || sha256(z) != adbSha256) {
            z.parentFile.mkdirs()
            URI("https://dl.google.com/android/repository/platform-tools_r$adbRelease-win.zip").toURL()
                .openStream().use { input -> z.outputStream().use { input.copyTo(it) } }
        }
        val got = sha256(z)
        check(got == adbSha256) { "platform-tools r$adbRelease checksum is $got, expected $adbSha256" }
        val dir = out.get().asFile.apply { deleteRecursively(); mkdirs() }
        val keep = setOf("adb.exe", "AdbWinApi.dll", "AdbWinUsbApi.dll", "NOTICE.txt")
        ZipFile(z).use { archive ->
            for (e in archive.entries()) {
                val name = e.name.substringAfterLast('/')
                if (name in keep) archive.getInputStream(e).use { input -> File(dir, name).outputStream().use { input.copyTo(it) } }
            }
        }
        check(File(dir, "adb.exe").isFile) { "adb.exe missing from platform-tools r$adbRelease" }
    }
}

// check the hash or someone else gets installed
fun sha256(f: File): String = MessageDigest.getInstance("SHA-256").let { md ->
    f.inputStream().use { input ->
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
    }
    md.digest().joinToString("") { "%02x".format(it) }
}

/**
 * WinFsp's own installer, unmodified, for the drives the tool makes on Windows
 * (`mount/winfsp/WinFspSetup`, which checks the same SHA-256 before running it).
 *
 * WinFsp - Windows File System Proxy, Copyright (C) Bill Zissimopoulos. GPLv3, with an exception
 * letting free software ship this installer as it is. Its licence asks for that notice and a link to
 * https://github.com/winfsp/winfsp where the tool is described and in its window.
 */
val winfspRelease = "2.1.25156"
val winfspSha256 = "073a70e00f77423e34bed98b86e600def93393ba5822204fac57a29324db9f7a"
val fetchWinFsp by tasks.registering {
    val out = layout.buildDirectory.file("adb-resources/windows/winfsp/winfsp.msi")
    inputs.property("release", winfspRelease)
    inputs.property("sha256", winfspSha256)
    outputs.file(out)
    doLast {
        val msi = out.get().asFile
        if (!msi.isFile || sha256(msi) != winfspSha256) {
            msi.parentFile.mkdirs()
            URI("https://github.com/winfsp/winfsp/releases/download/v2.1/winfsp-$winfspRelease.msi").toURL()
                .openStream().use { input -> msi.outputStream().use { input.copyTo(it) } }
        }
        val got = sha256(msi)
        check(got == winfspSha256) { "winfsp $winfspRelease checksum is $got, expected $winfspSha256" }
    }
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(fetchAdb, fetchWinFsp) }

/**
 * The class archive's two needs in the runtime (see `jvmArgs` above).
 *
 * The JDK must be 21.0.10 or later: earlier ones skip every app class whose jar path has a space in
 * it ("Unsupported location"), and the install folder is "Filet Desktop Network Tool". The archive
 * then holds the JDK's classes alone and buys nothing, with no error anywhere, so the build refuses.
 *
 * And `java.exe` goes back in, after `jlink --strip-native-commands` took it out: the app runs
 * `java -Xshare:dump` with its own runtime to make the archive, which must come from the same JVM
 * that maps it.
 */
tasks.matching { it.name == "createRuntimeImage" }.configureEach {
    val jlink = this as org.jetbrains.compose.desktop.application.tasks.AbstractJLinkTask
    doFirst {
        val home = File(jlink.javaHome.get())
        val version = File(home, "release").takeIf { it.isFile }?.readLines()
            ?.firstOrNull { it.startsWith("JAVA_VERSION=") }?.substringAfter('=')?.trim('"').orEmpty()
        val parts = version.split('.', '+', '-').mapNotNull { it.toIntOrNull() }
        val ok = parts.size >= 3 && (parts[0] > 21 || (parts[0] == 21 && (parts[1] > 0 || parts[2] >= 10)))
        check(ok || !System.getProperty("os.name").startsWith("Windows")) {
            "The installers need JDK 21.0.10 or later for the class archive; ${home.path} is \"$version\". " +
                "Add a newer one to org.gradle.java.installations.paths."
        }
    }
    doLast {
        val java = File(jlink.javaHome.get(), "bin/java.exe")
        if (java.isFile) java.copyTo(jlink.destinationDir.get().asFile.resolve("bin/java.exe"), overwrite = true)
    }
}

/** The class list the archive is made from, into the app's resources (`cds/fdnt.classlist`). */
val cdsClassList by tasks.registering(Copy::class) {
    from(layout.projectDirectory.file("packaging/fdnt.classlist"))
    into(layout.buildDirectory.dir("adb-resources/windows/cds"))
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(cdsClassList) }
