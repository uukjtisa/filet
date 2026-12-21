package dev.niccc2007.filet.apk

/**
 * What installing this APK would be, worked out from three plain sets of facts before anything runs.
 * One function feeds two surfaces: the install dialogue ([dev.niccc2007.filet.elevated.AppJobs])
 * decides what to ask and what to run from [Kind], and the APK screen's pinned Install card reads
 * its line and button from [Look]. Two copies of this rule would drift, and the wrong one costs
 * somebody an app's data.
 *
 * Pure, with no Android type in the decision: the facts are read elsewhere
 * ([ApkTools.installFacts]) so every branch is tested off a phone.
 *
 * Order of the rule, strongest first:
 * 1. [Kind.CANT] beats everything: an APK this phone can't run is never offered.
 * 2. [Kind.OTHER_KEY]: the same package under another signing key. Android refuses it whichever way
 *    the version numbers run, so it is decided before they are compared. Both sides must have
 *    signers that were read, and no signer in common: a missing read is "unknown", never a clash.
 *    Sharing one signer counts as the same key, because a key rotated with a lineage carries its
 *    older certificates along.
 * 3. Then the version codes: [Kind.UPDATE], [Kind.SAME], [Kind.OLDER].
 */
object InstallCase {
    enum class Kind { NEW, UPDATE, SAME, OLDER, OTHER_KEY, CANT }
    enum class Tone { PLAIN, WARN, BAD }

    /** What the APK says about itself. [signers] are SHA-256 hex digests of its signing certificates; [abis] the lib/ folders it carries (empty = no native code). */
    data class Apk(val versionCode: Long, val versionName: String?, val minSdk: Int?, val abis: List<String>, val signers: Set<String>)

    /** What is installed under the same package, or null. */
    data class Installed(val versionCode: Long, val versionName: String?, val signers: Set<String>)

    data class Phone(val sdk: Int, val abis: List<String>)

    /** [line] is the card's status line, [button] its button, [danger]/[primary] its style, [enabled] false only for CANT. */
    data class Look(val kind: Kind, val line: String, val button: String, val tone: Tone, val primary: Boolean, val danger: Boolean, val enabled: Boolean)

    /** Why this phone can't run the APK. */
    sealed interface Cant {
        data class Sdk(val needs: Int, val has: Int) : Cant
        data class Abi(val built: List<String>, val phone: List<String>) : Cant
    }

    /** Null when the phone can run it. Native code for no processor this phone supports can't load, however new the Android. */
    fun cant(apk: Apk, phone: Phone): Cant? {
        val needs = apk.minSdk
        if (needs != null && needs > phone.sdk) return Cant.Sdk(needs, phone.sdk)
        if (apk.abis.isNotEmpty() && phone.abis.isNotEmpty() && apk.abis.none { it in phone.abis }) return Cant.Abi(apk.abis, phone.abis)
        return null
    }

    fun kind(apk: Apk, installed: Installed?, phone: Phone): Kind = when {
        cant(apk, phone) != null -> Kind.CANT
        installed == null -> Kind.NEW
        apk.signers.isNotEmpty() && installed.signers.isNotEmpty() && apk.signers.intersect(installed.signers).isEmpty() -> Kind.OTHER_KEY
        apk.versionCode > installed.versionCode -> Kind.UPDATE
        apk.versionCode == installed.versionCode -> Kind.SAME
        else -> Kind.OLDER
    }

    fun of(apk: Apk, installed: Installed?, phone: Phone): Look {
        val was = installed?.let { version(it.versionName, it.versionCode) }.orEmpty()
        return when (val kind = kind(apk, installed, phone)) {
            Kind.NEW -> Look(kind, "Not installed", "Install", Tone.PLAIN, primary = true, danger = false, enabled = true)
            Kind.UPDATE -> Look(kind, "Updates the installed $was", "Update", Tone.PLAIN, primary = true, danger = false, enabled = true)
            Kind.SAME -> Look(kind, "The same version is installed", "Reinstall", Tone.PLAIN, primary = false, danger = false, enabled = true)
            Kind.OLDER -> Look(kind, "Older than the installed $was", "Install older", Tone.WARN, primary = false, danger = false, enabled = true)
            Kind.OTHER_KEY -> Look(kind, "Installed $was is signed with another key", "Uninstall and install", Tone.WARN, primary = false, danger = true, enabled = true)
            Kind.CANT -> Look(kind, cantLine(cant(apk, phone)!!), "Install", Tone.BAD, primary = false, danger = false, enabled = false)
        }
    }

    /** The card's line: short, with the two numbers or the two processor lists side by side. */
    fun cantLine(why: Cant): String = when (why) {
        is Cant.Sdk -> "Needs ${AndroidNames.name(why.needs)} · this phone has ${AndroidNames.number(why.has)}"
        is Cant.Abi -> "Built for ${why.built.joinToString(", ")} · this phone runs ${why.phone.first()}"
    }

    /** The dialogue's sentence: "Argus needs Android 14. This phone has Android 12." */
    fun cantBody(label: String, why: Cant): String = when (why) {
        is Cant.Sdk -> "$label needs ${AndroidNames.name(why.needs)}. This phone has ${AndroidNames.name(why.has)}."
        is Cant.Abi -> "$label is built for ${why.built.joinToString(", ")}, and this phone runs ${why.phone.joinToString(", ")}."
    }

    /** "0.0.2" when the APK names its version, else the code: an APK with no version name is still comparable. */
    fun version(name: String?, code: Long): String = name?.takeIf { it.isNotBlank() } ?: code.toString()
}

/**
 * Android's version names for API levels, for sentences a person reads ("needs Android 14").
 * A level newer than this table knows is written as its API level rather than guessed: a wrong
 * version number in "this phone has Android 17" would be worse than "API 37".
 */
object AndroidNames {
    private val names = mapOf(
        21 to "5.0", 22 to "5.1", 23 to "6", 24 to "7", 25 to "7.1", 26 to "8", 27 to "8.1", 28 to "9",
        29 to "10", 30 to "11", 31 to "12", 32 to "12L", 33 to "13", 34 to "14", 35 to "15", 36 to "16",
    )

    /** "14", or "API 40" past the table. */
    fun number(sdk: Int): String = names[sdk] ?: "API $sdk"

    /** "Android 14", or "Android API 40". */
    fun name(sdk: Int): String = "Android " + number(sdk)
}

/**
 * What Filet's dialogue does when Filet comes back to the front while Android's own screen is the
 * thing being waited on. Some phones show Android's confirm as a dialogue over Filet, others as a
 * full page, and either way the dialogue must show what really happened instead of a button the
 * person already answered over there.
 *
 * Three facts decide it, and the order matters:
 * - A result that arrived (installed, cancelled, failed) is handled where it arrives and never
 *   reaches here, so only a return with no result is decided.
 * - [androidBusy] says whether Android is visibly working on it: an install
 *   session that is active, which means the confirm was accepted and the result is on its way.
 *   Showing "still open" then would invite a second confirm over a running install.
 * - Only when Android is not working and nothing came, is its screen still waiting: say so and
 *   offer to show it again.
 */
object ComingBack {
    enum class Look {
        /** Nothing to change: Android is working, or the result is on its way. */
        KEEP,

        /** Android's screen is still waiting: the note, and a button to show it again. */
        STILL_OPEN,
    }

    /** How long after coming back to wait for a result before deciding, in ms. The result is posted by the system a moment after its screen closes. */
    const val SETTLE_MS = 1_500L

    /**
     * [waitingOnAndroid] the job's current step is the one Android's screen answers. A result that
     * arrives ends the wait where it arrives, so it is never an input here. [androidBusy] null when
     * Android has no record of the session (it already finished, so a result is on its way): treated
     * as busy, because offering a second confirm over a finished install is the worse mistake.
     */
    fun decide(waitingOnAndroid: Boolean, androidBusy: Boolean?): Look = when {
        !waitingOnAndroid -> Look.KEEP
        androidBusy != false -> Look.KEEP
        else -> Look.STILL_OPEN
    }
}
