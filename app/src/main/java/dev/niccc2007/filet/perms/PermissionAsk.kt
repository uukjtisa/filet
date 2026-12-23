package dev.niccc2007.filet.perms

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat

/**
 * Asks for one permission the way its kind is asked for, and says when the answer is in.
 *
 * Decision: one asker for both places that ask, the intro's permissions page and Settings, so the
 * two cannot drift apart again; they had, and only one of them could ask for Notifications.
 *
 * A runtime entry gets Android's dialogue, in place. When Android has stopped showing that
 * dialogue (see [Perms.refusedForGood]) the only switch left is on Filet's page in Settings, so
 * the asker goes there and says why, over that page.
 *
 * A special entry gets its settings page, tried by starting it rather than by asking the package
 * manager first. From Android 11 an app sees only some of the other apps on the phone, so "does
 * anything handle this" can answer no for a page that opens fine.
 */
@Stable
class PermissionAsker internal constructor() {
    /** The id waiting on an answer, or null when nothing is. */
    var asking: String? by mutableStateOf(null)
        internal set

    /** Counts answers, so whatever reads the grants can read them again on each. */
    var answers: Int by mutableIntStateOf(0)
        internal set

    internal var start: (Perms.Entry) -> Unit = {}
    internal var settings: () -> Unit = {}

    /** Ask for [entry]. Ignored while another ask is waiting, and for an install-time entry. */
    fun ask(entry: Perms.Entry) = start(entry)

    /** Filet's own page in Settings, the only place anything can be turned off. */
    fun manage() = settings()
}

/**
 * @param say a short message in the app, for a phone with no page at all for a permission.
 * @param onAnswered called with the id once its ask is over, granted or not.
 */
@Composable
fun rememberPermissionAsker(say: (String) -> Unit, onAnswered: (String) -> Unit = {}): PermissionAsker {
    val context = LocalContext.current
    val activity = remember(context) { context.activity() }
    val asker = remember { PermissionAsker() }
    val sayNow by rememberUpdatedState(say)
    val answered by rememberUpdatedState(onAnswered)
    // Read in a callback, never drawn, so a plain holder rather than state.
    val before = remember { BooleanArray(1) }

    fun done(id: String) {
        asker.asking = null
        asker.answers++
        answered(id)
    }

    val page = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        asker.asking?.let(::done)
    }

    // The first of [intents] that starts. A launch that finds nothing throws at once, so a dead
    // intent costs nothing and the next one is tried.
    fun open(intents: List<Intent>): Boolean = intents.any { runCatching { page.launch(it) }.isSuccess }

    // The maker's switch has its own page or its own steps; it answers when either is closed.
    val maker = rememberAutoStartAsk(onDone = { asker.asking?.let(::done) })

    val dialogue = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val id = asker.asking ?: return@rememberLauncherForActivityResult
        val after = activity?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, id) } ?: true
        if (Perms.refusedForGood(granted, before[0], after) && open(listOf(appSettingsIntent(context)))) {
            // Said by Android rather than in the app, so it shows over the page it is about.
            Toast.makeText(context, "Android no longer asks for this one. Turn it on here, under Permissions.", Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        done(id)
    }

    asker.start = start@{ entry ->
        if (asker.asking != null) return@start
        when (Perms.way(entry)) {
            Perms.Way.DIALOGUE -> {
                before[0] = activity?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, entry.id) } ?: false
                asker.asking = entry.id
                // begging for permission, attempt one
                if (runCatching { dialogue.launch(entry.id) }.isFailure) done(entry.id)
            }
            Perms.Way.PAGE -> {
                asker.asking = entry.id
                if (!open(grantIntentFor(context, entry.id))) {
                    done(entry.id)
                    sayNow("This phone has no settings page for that.")
                }
            }
            Perms.Way.MAKER -> {
                asker.asking = entry.id
                maker()
            }
            Perms.Way.NONE -> Unit
            // Filet's own walk through the one route this phone has.
            Perms.Way.SETUP -> dev.niccc2007.filet.elevated.ElevatedSetup.show()
        }
    }
    asker.settings = {
        val intent = appSettingsIntent(context)
        if (activity == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // no such settings screen on this phone. of course
        if (runCatching { (activity ?: context).startActivity(intent) }.isFailure) {
            sayNow("This phone has no settings page for that.")
        }
    }
    return asker
}

/** The activity under a Compose context, which may be wrapped by a theme or a locale. */
private fun Context.activity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
