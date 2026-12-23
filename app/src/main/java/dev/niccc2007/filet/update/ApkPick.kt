package dev.niccc2007.filet.update

import dev.niccc2007.filet.apk.InstallCase

/** One APK of a release: where it is and how big, 0 when that isn't known. */
data class ApkFile(val url: String, val bytes: Long)

/**
 * Which of a release's APKs this phone downloads.
 *
 * A release attaches five: `filet-<version>.apk`, which runs on every phone, and one for each
 * processor in [ABIS], `filet-<version>.<abi>.apk`, with only that processor's libraries. All five
 * carry one version code, so any of them installs over any other.
 *
 * The names are load-bearing. Up to 0.8.2 the updater took the first `.apk` GitHub listed, and
 * GitHub lists a release's files by name, whatever order they were uploaded in. With a dash before
 * the processor, `filet-0.9.0-arm64-v8a.apk` came ahead of `filet-0.9.0.apk` and would have been
 * given to every phone. After the dot "apk" sorts before "arm" and "x86", so the universal one stays
 * first. Never rename them without checking that.
 */
object ApkPick {

    /** The processors a release has an APK of its own for, as Android names them. */
    val ABIS = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")

    fun universalName(version: String) = "filet-$version.apk"

    fun smallName(version: String, abi: String) = "filet-$version.$abi.apk"

    /** This phone's own APK: the first processor it prefers ([supported], best first) that releases are built for. */
    fun abiFor(supported: List<String>): String? = supported.firstOrNull { it in ABIS }

    /** What to download, and the APK for every phone to fall back on when that one was a small one. */
    data class Choice(val apk: ApkFile, val universal: ApkFile?)

    /** From a release's list of files, in any order. Null when none is an APK for this phone. */
    fun fromAssets(version: String, assets: List<Pair<String, ApkFile>>, supported: List<String>): Choice? {
        // The github flavour's APKs, not the fdroid one, and not a mapping file.
        val apks = assets.filter { (name, _) -> name.endsWith(".apk", true) && !name.contains("fdroid", true) }
        val universal = (
            apks.firstOrNull { it.first.equals(universalName(version), true) }
                // Named some other way: whichever doesn't say it is for one processor.
                ?: apks.firstOrNull { (name, _) -> ABIS.none { name.contains(it, true) } }
            )?.second
        val small = supported.filter { it in ABIS }
            .firstNotNullOfOrNull { abi -> apks.firstOrNull { it.first.equals(smallName(version, abi), true) } }?.second
        return when {
            small != null -> Choice(small, universal)
            universal != null -> Choice(universal, null)
            else -> null
        }
    }

    /** Where a release's small APK would be, beside its universal one at [universalUrl]. Null when that isn't where releases keep it. */
    fun smallUrl(universalUrl: String, abi: String): String? =
        if (universalUrl.endsWith(".apk")) universalUrl.removeSuffix(".apk") + ".$abi.apk" else null

    /** [release] with the small APK in front, when asking for it answered [code] and [length]; as it was on anything else. */
    fun fromHead(release: Release, smallUrl: String, code: Int, length: Long): Release {
        val universal = release.apkUrl ?: return release
        if (code != 200 || length <= 0) return release
        return release.copy(apkUrl = smallUrl, apkBytes = length, universal = ApkFile(universal, release.apkBytes))
    }

    /** What is known about a downloaded APK. */
    data class Facts(val packageName: String, val apk: InstallCase.Apk, val installed: InstallCase.Installed?, val phone: InstallCase.Phone)

    /**
     * Why a downloaded APK must not go to Android's installer, or null to hand it over.
     *
     * Only what was read and is wrong refuses. [facts] null, or a part of them that couldn't be read,
     * is not a refusal: Android checks everything again, and a check here that was wrong would keep
     * every phone from ever updating.
     */
    fun refused(facts: Facts?, packageName: String, offered: Version): String? {
        if (facts == null) return null
        if (facts.packageName.isNotEmpty() && facts.packageName != packageName) return "The download is another app, ${facts.packageName}."
        InstallCase.cant(facts.apk, facts.phone)?.let { return InstallCase.cantBody("The download", it) }
        val named = facts.apk.versionName?.takeIf { it.isNotBlank() }?.let { Version.parse(it) }?.takeIf { it != Version() }
        if (named != null && named < offered) return "The download is $named, not $offered."
        return when (InstallCase.kind(facts.apk, facts.installed, facts.phone)) {
            InstallCase.Kind.OTHER_KEY -> "The download is signed with another key, so it isn't an update of this Filet."
            InstallCase.Kind.OLDER -> "The download is older than the Filet on this phone."
            InstallCase.Kind.SAME -> "The download is the version already on this phone."
            InstallCase.Kind.NEW, InstallCase.Kind.UPDATE, InstallCase.Kind.CANT -> null
        }
    }
}
