package dev.niccc2007.filet.pick

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.elevated.Elevated
import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.vfs.elevated.PickerMark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Android's own file picker, and Filet standing in for it.
 *
 * An app that asks for a file asks whichever app answers `OPEN_DOCUMENT`, `CREATE_DOCUMENT` and
 * `OPEN_DOCUMENT_TREE`, and Android's picker claims all three above any app that can be installed.
 * It is never asked past while it is on, so the only way to be the picker is for it to be off, and
 * switching a system app off is the shell's to do: Elevated access, not a setting of Filet's.
 *
 * ## Why the state is looked at and never remembered
 *
 * Both halves live in Android: whether Filet's [ALIAS] answers, and whether the phone's picker is
 * off. Either can be changed from outside Filet (App info has an Enable button), and a switch that
 * remembered its own answer would go on saying On over a phone where it isn't.
 *
 * ## Which app is the picker
 *
 * Looked up, never named: it is `com.android.documentsui` on some phones and
 * `com.google.android.documentsui` on others. The mark is the permission to manage documents,
 * which only the system's own picker is given; a file manager that came with the phone also
 * answers these and must not be switched off.
 *
 * ## Other file managers
 *
 * Android's picker is asked past them, and Filet isn't: it ranks as they do, so with one installed
 * Android asks which to use, every time and for each kind of file. Standing in for the picker means
 * not being asked about, so Filet is made the default as "Always" would ([claim]). Android forgets a
 * default when the list of apps that could answer changes, so it is claimed again at the next [look].
 */
object SystemPicker {
    const val ALIAS = "dev.niccc2007.filet.pick.SystemPick"
    const val SETTINGS_KEY = "picker.replace"

    private const val MANAGE_DOCUMENTS = "android.permission.MANAGE_DOCUMENTS"
    private val one = Mutex()

    /** [why]: what went wrong the last time the switch was pressed, until it is pressed again. */
    data class State(val on: Boolean = false, val busy: Boolean = false, val why: String? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** An app that answers when a file is asked for. */
    data class Answers(val pkg: String, val system: Boolean, val managesDocuments: Boolean, val enabled: Boolean)

    /** The phone's own pickers among [found]. */
    fun pickersIn(found: List<Answers>, own: String): List<Answers> =
        found.filter { it.system && it.managesDocuments && it.pkg != own }.distinctBy { it.pkg }

    /** Filet is the picker when it answers and nothing of the phone's own does. */
    fun standsIn(alias: Boolean, pickers: List<Answers>): Boolean = alias && pickers.none { it.enabled }

    /** Reads both halves again, for a screen that shows them. */
    suspend fun look(context: Context) = withContext(Dispatchers.IO) {
        // are we the picker now. are we really
        val on = runCatching { standsIn(aliasOn(context), pickers(context)) }.getOrDefault(false)
        _state.update { it.copy(on = on) }
        if (on) claim(context)
    }

    /** The asks another app would be offered for, given to Filet. Needs Elevated access; without it Android goes on asking. */
    private fun claim(context: Context) {
        val e = FiletApp.graphOf(context).elevated
        if (!e.running) return
        val pm = context.packageManager
        for (ask in asks()) {
            if (pm.resolveActivity(ask, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == context.packageName) continue
            val all = pm.queryIntentActivities(ask, PackageManager.MATCH_DEFAULT_ONLY).map { ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToString() }
            val said = runCatching { e.client.makeDefault(user(), ask.action!!, ask.type, alias(context).flattenToString(), all) }.getOrElse { it.message.orEmpty() }
            if (said != "ok") FiletLog.w("picker", "default for ${ask.action}: $said")
        }
    }

    /** Filet answers, and the phone's picker is switched off. All of it, or none of it. */
    suspend fun replace(context: Context) = switching(context) { e ->
        val pickers = pickers(context)
        // Filet first: between the two commands the phone always has a picker.
        setAlias(context, true)
        val user = user()
        e.client.shell("echo '${PickerMark.write(user, pickers.map { it.pkg })}' > ${PickerMark.FILE}")
        val refused = pickers.firstNotNullOfOrNull { p ->
            e.client.exec(PickerMark.off(user, p.pkg)).takeUnless { it.ok }?.let { "This phone won't switch its picker off: ${it.why}" }
        }
        val why = refused ?: if (answersAll(context)) null else "Filet couldn't take over, so Android's picker is back on."
        if (why != null) putBack(context, e, pickers)
        e.record(if (why == null) "Filet replaced Android's file picker" else "Couldn't replace Android's file picker", why ?: pickers.joinToString { it.pkg }, why != null)
        why
    }

    /** Android's picker back on, and Filet's answer taken away. */
    suspend fun restore(context: Context) = switching(context) { e ->
        val pickers = pickers(context)
        putBack(context, e, pickers)
        val why = if (pickers(context).any { it.enabled }) null else "Android's picker didn't switch back on."
        // Never left with neither: Filet goes on answering until Android's is back.
        if (why != null) setAlias(context, true)
        e.record(if (why == null) "Android's file picker is back" else "Couldn't put Android's file picker back", why ?: pickers.joinToString { it.pkg }, why != null)
        why
    }

    /**
     * Whether Filet can open Android's picker for itself, to be given a folder of another app's:
     * Termux and cloud drives are in that one alone. Switched on for the one ask while Filet stands
     * in for it; [takeBack] switches it off again when the answer comes.
     */
    sealed interface Lent {
        /** Ask [to], or whichever answers when null. */
        data class Ready(val to: String?) : Lent
        data class No(val why: String) : Lent
    }

    suspend fun lend(context: Context): Lent = withContext(Dispatchers.IO) {
        val pickers = pickers(context)
        if (!standsIn(aliasOn(context), pickers) || pickers.isEmpty()) return@withContext Lent.Ready(null)
        val e = FiletApp.graphOf(context).elevated
        if (!e.running) return@withContext Lent.No("Android's file picker is off. Start elevated access to add another app's folder.")
        val user = user()
        // leave a note so we can put it back
        val ran = runCatching { e.client.exec(PickerMark.on(user, pickers.first().pkg)) }.getOrNull()
        if (ran?.ok != true) Lent.No("Android's file picker didn't switch on.") else Lent.Ready(pickers.first().pkg)
    }

    /** After [lend]: off again. Nothing to do when it was never lent. */
    suspend fun takeBack(context: Context) = withContext(Dispatchers.IO) {
        val on = pickers(context).filter { it.enabled }
        if (!aliasOn(context) || on.isEmpty()) return@withContext
        val e = FiletApp.graphOf(context).elevated
        runCatching { on.forEach { e.client.exec(PickerMark.off(user(), it.pkg)) } }
            .onFailure { FiletLog.w("picker", "take back: $it") }
        look(context)
    }

    private suspend fun switching(context: Context, work: suspend (Elevated) -> String?) = one.withLock {
        _state.update { it.copy(busy = true, why = null) }
        val why = withContext(Dispatchers.IO) {
            val e = FiletApp.graphOf(context).elevated
            if (!e.running) "Elevated access isn't running." else runCatching { work(e) }.getOrElse { it.message ?: "It didn't answer." }
        }
        look(context)
        _state.update { it.copy(busy = false, why = why) }
    }

    private fun putBack(context: Context, e: Elevated, pickers: List<Answers>) {
        for (p in pickers) e.client.exec(PickerMark.on(user(), p.pkg))
        // Some phones keep an app switched off through `default-state`.
        for (p in pickers(context)) if (!p.enabled) e.client.exec(listOf("pm", "enable", "--user", user().toString(), p.pkg))
        e.client.exec(listOf("rm", "-f", PickerMark.FILE))
        setAlias(context, false)
    }

    /** Whether Filet, and nothing of the phone's own, answers every kind of ask. Android takes a moment to say so. */
    private suspend fun answersAll(context: Context): Boolean {
        repeat(12) {
            val all = asks().all { ask ->
                context.packageManager.queryIntentActivities(ask, PackageManager.MATCH_DEFAULT_ONLY).any { it.activityInfo.packageName == context.packageName }
            }
            if (all && pickers(context).none { it.enabled }) return true
            delay(250)
        }
        return false
    }

    private fun asks(): List<Intent> = listOf(
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(MimeMatch.ANY_TYPE),
        Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(MimeMatch.ANY_TYPE),
        Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),
    )

    private fun pickers(context: Context): List<Answers> {
        val pm = context.packageManager
        val found = asks().flatMap { pm.queryIntentActivities(it, PackageManager.MATCH_DISABLED_COMPONENTS) }.map { r ->
            val app = r.activityInfo.applicationInfo
            Answers(
                pkg = app.packageName,
                system = app.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                managesDocuments = pm.checkPermission(MANAGE_DOCUMENTS, app.packageName) == PackageManager.PERMISSION_GRANTED,
                enabled = app.enabled,
            )
        }
        return pickersIn(found, context.packageName)
    }

    private fun alias(context: Context) = ComponentName(context.packageName, ALIAS)

    private fun aliasOn(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(alias(context)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    private fun setAlias(context: Context, on: Boolean) = context.packageManager.setComponentEnabledSetting(
        alias(context),
        if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
        PackageManager.DONT_KILL_APP,
    )

    /** This phone's user, as `pm` counts them: a work profile's picker is not the main one's. */
    private fun user(): Int = android.os.Process.myUid() / 100_000
}
