package dev.niccc2007.filet.apk

import dev.niccc2007.filet.browser.humanSize
import java.util.Locale

/** What the APK screen says about each step of its work. Pure, so each line is a test. */
object ApkWorkWords {

    /** What the rebuilt APK and the signed copy are called after the APK's own name. */
    const val BUILT = "-filet.apk"
    const val SIGNED = "-signed.apk"

    /** How one step's line reads: what it holds, nothing yet, or why it can't run. */
    enum class Tone { HOLDS, NONE, WHY }

    class Line(val text: String, val tone: Tone)

    fun stem(name: String): String = if (name.endsWith(".apk", ignoreCase = true)) name.dropLast(4) else name

    /** The right side of "Edit and rebuild": the last thing that happened to the working copy. */
    fun chain(w: ApkWork, date: (Long) -> String): String {
        val run = w.running?.takeIf { it.step != ApkStep.SIGN }
        if (run != null) return verb(run.step) + percent(run)
        val decompiled = w.copy?.decompiledAt ?: 0
        val edited = w.copy?.manifestAt ?: 0
        val built = w.rebuilt?.mtime ?: 0
        return when {
            built == 0L && decompiled == 0L && edited == 0L -> "Nothing yet"
            // A file's time is kept to the second or two, so one made right after an edit can
            // read as just before it.
            built > 0 && built + SAME_MOMENT >= maxOf(decompiled, edited) -> "Rebuilt " + date(built)
            w.stale -> "Out of date"
            edited > decompiled -> "Manifest edited"
            else -> "Decompiled"
        }
    }

    /** The right side of "Sign as-is". */
    fun signed(w: ApkWork, date: (Long) -> String): String {
        val run = w.running?.takeIf { it.step == ApkStep.SIGN }
        return when {
            run != null -> "Signing"
            w.signed != null -> "Signed " + date(w.signed.mtime)
            else -> "Not yet"
        }
    }

    fun line(step: ApkStep, w: ApkWork, date: (Long) -> String): Line {
        w.running?.takeIf { it.step == step }?.let { return Line(running(it), Tone.HOLDS) }
        val copy = w.copy
        return when (step) {
            ApkStep.DECOMPILE -> when {
                copy == null -> Line("Not yet", Tone.NONE)
                w.stale -> Line("The APK has changed since the working copy was made", Tone.WHY)
                !copy.decompiled -> Line("Not yet · the working copy holds the manifest only", Tone.NONE)
                else -> Line(
                    listOf("Decompiled", count(copy.smaliFiles), humanSize(copy.bytes), date(copy.decompiledAt)).joinToString(" · "),
                    Tone.HOLDS,
                )
            }
            ApkStep.MANIFEST ->
                if (copy?.manifestEdited == true) Line("Edited " + date(copy.manifestAt), Tone.HOLDS) else Line("As it came", Tone.NONE)
            ApkStep.REBUILD -> when {
                w.rebuilt != null -> Line(file(w.rebuilt, date), Tone.HOLDS)
                copy == null -> Line("Needs a working copy: decompile, or edit the manifest", Tone.WHY)
                w.stale -> Line("The APK has changed since the working copy was made", Tone.WHY)
                else -> Line("Not built yet", Tone.NONE)
            }
            ApkStep.SIGN -> if (w.signed != null) Line(file(w.signed, date), Tone.HOLDS) else Line("Not yet", Tone.NONE)
        }
    }

    /** Why a rebuild can't start, or null when it can. */
    fun rebuildBlocked(w: ApkWork): String? = when {
        w.copy == null -> "Decompile it, or edit its manifest, first."
        w.stale -> "The APK has changed since its working copy was made. Decompile it again."
        else -> null
    }

    fun couldNot(step: ApkStep): String = when (step) {
        ApkStep.DECOMPILE -> "Couldn't decompile it"
        ApkStep.MANIFEST -> "Couldn't save the manifest"
        ApkStep.REBUILD -> "Couldn't rebuild it"
        ApkStep.SIGN -> "Couldn't sign it"
    }

    private fun verb(step: ApkStep): String = when (step) {
        ApkStep.DECOMPILE -> "Decompiling"
        ApkStep.MANIFEST -> "Saving"
        ApkStep.REBUILD -> "Rebuilding"
        ApkStep.SIGN -> "Signing"
    }

    private fun running(r: ApkWork.Run): String = when {
        r.stopping -> "Stopping"
        r.words.isEmpty() -> verb(r.step)
        // Its last step has no name to add, only what it is doing.
        r.words == "signing" -> "Signing"
        else -> verb(r.step) + " · " + r.words
    }

    private fun percent(r: ApkWork.Run): String = if (r.fraction == null || r.stopping) "" else " · ${(r.fraction * 100).toInt()}%"

    private fun count(n: Int): String = String.format(Locale.getDefault(), "%,d", n) + if (n == 1) " smali file" else " smali files"

    private fun file(n: dev.niccc2007.filet.vfs.VNode, date: (Long) -> String) =
        listOf(n.name, humanSize(n.size), date(n.mtime)).joinToString(" · ")

    private const val SAME_MOMENT = 2_000L
}
