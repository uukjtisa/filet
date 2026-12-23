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

    /**
     * [lines] is the notice beside the button, the longest wording first: the screen shows the first
     * that fits on one line, since a version's name can be any length. [more] is what its info circle
     * says, [button] the button, [danger]/[primary] its style, [enabled] false only for CANT.
     */
    data class Look(val kind: Kind, val lines: List<String>, val more: String, val button: String, val tone: Tone, val primary: Boolean, val danger: Boolean, val enabled: Boolean) {
        val line: String get() = lines.first()
    }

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

    // five kinds of install. five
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
        val cut = brief(was)
        // A key that couldn't be read is compared as nothing, so what might still happen is said.
        val unread = if (installed != null && (apk.signers.isEmpty() || installed.signers.isEmpty())) {
            " Filet couldn't compare the signing keys. If they differ, Android refuses it."
        } else {
            ""
        }
        // please be an update
        return when (val kind = kind(apk, installed, phone)) {
            Kind.NEW -> Look(kind, listOf("Not installed"), "No app with this package name is on this phone, so it replaces nothing.", "Install", Tone.PLAIN, primary = true, danger = false, enabled = true)
            Kind.UPDATE -> Look(
                kind, listOf("Updates $was · keeps its data", "Updates $was", "Updates $cut"),
                "$was is installed. This one is newer: it replaces the app and keeps its data.$unread",
                "Update", Tone.PLAIN, primary = true, danger = false, enabled = true,
            )
            Kind.SAME -> Look(kind, listOf("Already installed"), "This version, $was, is installed. Installing it again replaces the app and keeps its data.$unread", "Reinstall", Tone.PLAIN, primary = false, danger = false, enabled = true)
            Kind.OLDER -> Look(
                kind, listOf("Older than $was", "Older than $cut"),
                "$was is installed. Android may only take an older one after uninstalling it, which deletes its data. Filet asks before anything is deleted.$unread",
                "Install older", Tone.WARN, primary = false, danger = false, enabled = true,
            )
            Kind.OTHER_KEY -> Look(
                kind, listOf("Signed with another key"),
                "The installed $was has another signing key. Android takes this one only after uninstalling it, which deletes its data. Filet asks before anything is deleted.",
                "Replace", Tone.WARN, primary = false, danger = true, enabled = true,
            )
            Kind.CANT -> {
                val why = cant(apk, phone)!!
                Look(kind, listOf(cantBrief(why)), cantBody("This app", why), "Install", Tone.WARN, primary = false, danger = false, enabled = false)
            }
        }
    }

    /** A version's name cut to fit a notice; the whole of it is behind the info circle. */
    fun brief(version: String): String = if (version.length <= 12) version else version.take(11) + "…"

    /** Why it can't run here, in the few words the notice has room for; [cantBody] has the numbers. */
    fun cantBrief(why: Cant): String = when (why) {
        is Cant.Sdk -> "Needs ${AndroidNames.name(why.needs)}"
        is Cant.Abi -> "Made for another processor"
    }

    /** An APK nothing signed: Android installs none, so it is said before a press. */
    val NOT_SIGNED = Look(
        Kind.CANT, listOf("Not signed"), "Android installs nothing unsigned. Sign it first with Sign as-is, in Tools below.",
        "Install", Tone.WARN, primary = false, danger = false, enabled = false,
    )

    /** Activity's line: short, with the two numbers or the two processor lists side by side. */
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
        1 to "1.0", 2 to "1.1", 3 to "1.5", 4 to "1.6", 5 to "2.0", 6 to "2.0.1", 7 to "2.1", 8 to "2.2", 9 to "2.3", 10 to "2.3.3",
        11 to "3.0", 12 to "3.1", 13 to "3.2", 14 to "4.0", 15 to "4.0.3", 16 to "4.1", 17 to "4.2", 18 to "4.3", 19 to "4.4", 20 to "4.4W",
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
