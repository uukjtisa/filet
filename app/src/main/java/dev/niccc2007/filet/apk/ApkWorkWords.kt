package dev.niccc2007.filet.apk

import dev.niccc2007.filet.browser.humanSize
import java.util.Locale

/** What the APK screen and a workspace's head say about the work on an APK. Pure, so each line is a test. */
object ApkWorkWords {

    /** What a build and the signed copy are called after the APK's own name. */
    const val BUILT = "-filet.apk"
    const val SIGNED = "-signed.apk"
    const val MERGED = "-merged.apk"

    /** How one line reads: what it holds, nothing yet, or why it can't run. */
    enum class Tone { HOLDS, NONE, WHY }

    class Line(val text: String, val tone: Tone)

    fun stem(name: String): String = if (BundleRoute.isApk(name) || BundleRoute.isBundle(name)) name.substringBeforeLast('.') else name

    /**
     * [tail], one of the endings above, for what is made from [name]: a bundle makes a bundle. One of
     * APKMirror's .apkm files makes a plain .apks, since only APKMirror makes those.
     */
    fun tail(name: String, tail: String): String {
        if (!BundleRoute.isBundle(name)) return tail
        val ext = name.substringAfterLast('.').lowercase()
        return tail.removeSuffix("apk") + if (ext == "apkm") "apks" else ext
    }

    const val STALE = "The APK has changed since its workspace was made"

    /** The right side of the Full edit fold. */
    fun fullEdit(w: ApkWork): String {
        w.running?.takeIf { it.step in WORKSPACE_STEPS }?.let { return verb(it.step) + percent(it) }
        return when {
            w.stale -> "Out of date"
            !w.workspace -> "Not made yet"
            else -> changed(w.changes) ?: "Made"
        }
    }

    /** The Workspace row's line. */
    fun workspace(w: ApkWork, date: (Long) -> String): Line {
        w.running?.takeIf { it.step in WORKSPACE_STEPS }?.let { return Line(running(it), Tone.HOLDS) }
        val copy = w.copy
        return when {
            w.stale -> Line(STALE, Tone.WHY)
            copy == null || !w.workspace -> Line("Not made yet", Tone.NONE)
            // What changed and when it was built are the workspace's own dashboard's to say.
            else -> Line(READY, Tone.HOLDS)
        }
    }

    /** The right side of the Quick changes fold: the last quick change that is still there. */
    fun quick(w: ApkWork, date: (Long) -> String): String {
        w.running?.takeIf { it.step == ApkStep.MANIFEST || it.step == ApkStep.SIGN || it.step == ApkStep.MERGE }?.let { return verb(it.step) }
        val last = listOfNotNull(w.signed?.let { "Signed " to it.mtime }, w.merged?.let { "Merged " to it.mtime }).maxByOrNull { it.second }
        return if (last != null) last.first + date(last.second) else "Not yet"
    }

    /** Edit manifest's line: which APK's manifest it is, as the workspace has one of its own. */
    fun manifest(apkName: String, w: ApkWork): Line =
        w.running?.takeIf { it.step == ApkStep.MANIFEST }?.let { Line(running(it), Tone.HOLDS) }
            ?: Line("Of $apkName · saving asks: a new APK or replace this one", Tone.NONE)

    fun signed(w: ApkWork, date: (Long) -> String): Line {
        w.running?.takeIf { it.step == ApkStep.SIGN }?.let { return Line(running(it), Tone.HOLDS) }
        return if (w.signed != null) Line(file(w.signed, date), Tone.HOLDS) else Line("Not yet", Tone.NONE)
    }

    /** Merge's line: where it is, what it made, or that it stopped. The steps under it say the rest. */
    fun merged(w: ApkWork, date: (Long) -> String): Line = when {
        w.running?.step == ApkStep.MERGE -> Line(if (w.running.stopping) "Stopping" else "The bundle isn't changed", Tone.HOLDS)
        w.failed[ApkStep.MERGE] != null -> Line("Couldn't merge it. The bundle wasn't changed.", Tone.WHY)
        w.merged != null -> Line(file(w.merged, date), Tone.HOLDS)
        else -> Line("Not yet", Tone.NONE)
    }

    /** Why a build can't start, or null when it can. */
    fun buildBlocked(w: ApkWork): String? = when {
        w.stale -> "The APK has changed since its workspace was made. Delete the workspace and decompile it again."
        !w.workspace -> "Decompile it first."
        else -> null
    }

    /** "3 files changed", "Nothing changed", or null when that isn't known. */
    fun changed(n: Int?): String? = when (n) {
        null -> null
        0 -> "Nothing changed"
        else -> files(n) + " changed"
    }

    /** The Reset question's body: how many files go back, from which APK, and that only they are redone. */
    fun resetBody(changes: Int?, apkName: String): String {
        val what = when (changes) {
            null, 0 -> "The files you changed go"
            1 -> "The 1 file you changed goes"
            else -> "The ${files(changes)} you changed go"
        }
        return "$what back to how they are in $apkName, and files you added are removed. Only those files are redone, so it takes seconds."
    }

    fun files(n: Int): String = String.format(Locale.getDefault(), "%,d", n) + if (n == 1) " file" else " files"

    /** The head's three numbers, each a value over its label. */
    fun stats(w: ApkWork, dexes: Int, date: (Long) -> String): List<Pair<String, String>> = listOf(
        (w.changes?.let { String.format(Locale.getDefault(), "%,d", it) } ?: "—") to (if (w.changes == 1) "file changed" else "files changed"),
        dexes.toString() to "dex",
        (w.built?.let { date(it.mtime) } ?: "—") to (if (w.built != null) "last build" else "not built yet"),
    )

    /** The same boxes before the workspace has been looked at: no count, and no "not built yet". */
    fun statsUnread(dexes: Int): List<Pair<String, String>> =
        listOf("—" to "files changed", dexes.toString() to "dex", "—" to "last build")

    const val READY = "Decompiled and ready for changes"

    fun couldNot(step: ApkStep): String = when (step) {
        ApkStep.DECOMPILE -> "Couldn't decompile it"
        ApkStep.RESET -> "Couldn't reset the workspace"
        ApkStep.MANIFEST -> "Couldn't save the manifest"
        ApkStep.REBUILD -> "Couldn't build it"
        ApkStep.SIGN -> "Couldn't sign it"
        ApkStep.MERGE -> "Couldn't merge it"
    }

    private val WORKSPACE_STEPS = setOf(ApkStep.DECOMPILE, ApkStep.RESET, ApkStep.REBUILD)

    private fun verb(step: ApkStep): String = when (step) {
        ApkStep.DECOMPILE -> "Decompiling"
        ApkStep.RESET -> "Resetting"
        ApkStep.MANIFEST -> "Saving"
        ApkStep.REBUILD -> "Building"
        ApkStep.SIGN -> "Signing"
        ApkStep.MERGE -> "Merging"
    }

    private fun running(r: ApkWork.Run): String = when {
        r.stopping -> "Stopping"
        r.words.isEmpty() -> verb(r.step)
        // Its last step has no name to add, only what it is doing.
        r.words == "signing" -> "Signing"
        else -> verb(r.step) + " · " + r.words
    }

    private fun percent(r: ApkWork.Run): String = if (r.fraction == null || r.stopping) "" else " · ${(r.fraction * 100).toInt()}%"

    private fun file(n: dev.niccc2007.filet.vfs.VNode, date: (Long) -> String) =
        listOf(n.name, humanSize(n.size), date(n.mtime)).joinToString(" · ")
}

/** What each circle on the APK screen and a workspace's head says. */
internal object ApkWorkInfo {
    const val WORKSPACE = "The folder the APK is taken apart into: its code as smali, its manifest and resources as text, its libraries and files. Changes there need a full rebuild, Build & sign in the workspace, before they are in an APK. The APK itself is never changed until you choose to replace it."
    const val RESET = "Puts every file you changed back as it is in the APK, and removes the ones you added. Only what changed is made again, so it is quicker than decompiling."
    const val MANIFEST = "Edits this APK file's own manifest: its name, version, permissions and more. No decompile and no rebuild: saving changes the manifest inside the APK and signs it, as a new APK or in this one's place. A workspace has a manifest of its own, which this doesn't touch."
    const val SIGN = "Signs this APK exactly as it is, with Filet's key, as a new file beside it. No rebuild: nothing inside changes. For an APK with no signature, or whose signature Android rejects."
    const val MERGE = "Joins the APKs inside this bundle into one APK beside it, signed with Filet's key. The bundle isn't changed."
    const val INSTALL = "Installs this APK. What it does to the app already on this phone is said before it starts."

    // nobody reads readmes. wrote one anyway
    const val HEAD = "This folder is the APK taken apart. AndroidManifest.xml and res are text you can edit; each smali folder is one dex, as code; lib, assets and the rest are as they are in the APK. .filet holds Filet's records, so leave it.\n\nTips: edit in place and Build & sign: only what you changed is built again. A file opened and saved with no change doesn't count. Reset puts everything back."
    const val HEAD_BUNDLE = "This folder is the bundle taken apart, a folder for each APK in it: base is the main app, each split_ folder is a module, and pieces holds the ones for one processor, screen or language. Each is a workspace of its own. Build & sign puts them back into one bundle, all signed with the same key, and gives every piece the version and package name the main app has."
    const val BUILD = "Builds an APK from the workspace and signs it with Filet's key, so Android will install it. Asks whether to save it as a new APK or in this one's place."
    const val INSTALL_BUILT = "Installs the APK the last build saved."
    const val OPEN_BUILT = "Opens the APK the last build saved, on its own APK screen."
    const val MANIFEST_FILE = "Opens this workspace's AndroidManifest.xml in the editor. It is built into the APK at the next build."
    const val APK_SCREEN = "Back to the APK this workspace was made from."
    const val LOCATION = "Opens the folder the APK this workspace was made from is in."
}
