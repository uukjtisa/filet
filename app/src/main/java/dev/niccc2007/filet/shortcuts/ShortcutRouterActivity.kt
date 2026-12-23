package dev.niccc2007.filet.shortcuts

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.MainActivity
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.launch

/**
 * Resolves a pinned shortcut's stable file ID to wherever the file is *now*.
 *
 * This activity is the entire reason the shortcut rule works. The launcher hands back an ID;
 * this looks up the current path, and only then starts the app. Move the file, the shortcut
 * follows. Delete it, the shortcut is disabled with a message instead of silently doing
 * nothing when tapped.
 *
 * Translucent and `noHistory`, so it never appears in recents or flashes a blank screen.
 *
 * Bug identified here: it ran under Filet's own task affinity, so a shortcut tapped while Filet
 * had no task made this the root of Filet's task, and its excludeFromRecents then hid the whole
 * task - the file opened, and Filet vanished from Recents after the next app switch. It has an
 * empty affinity now (the manifest says why), the same as the share targets.
 */
class ShortcutRouterActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = FiletApp.graphOf(this)
        val fileId = intent.getLongExtra(Shortcuts.EXTRA_FILE_ID, -1L)
        val fallback = intent.getStringExtra(Shortcuts.EXTRA_FALLBACK_PATH)

        // A non-file shortcut: a script to run, or an app action to perform. Handled before
        // the id lookup, because neither has a path to resolve.
        val wanted = intent.getStringExtra(Shortcuts.EXTRA_ACTION)
        if (wanted != null) {
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    putExtra(EXTRA_ACTION, wanted)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
            )
            finish()
            return
        }

        lifecycleScope.launch {
            // The record Filet keeps for this icon, when it still has one: it knows where the file
            // went since, and which index build its id is from. An icon whose record is gone is
            // found by what it carries, the old way.
            val record = graph.shortcuts.all.value.firstOrNull {
                (fileId > 0 && it.fileId == fileId) || (fileId <= 0 && fallback != null && it.id == "path:$fallback")
            }
            val node = if (record != null) shortcutFile(graph, record) else {
                // the shortcut knows a path. or it did
                val pinned = fallback?.let { runCatching { VPath.parse(it) }.getOrNull() }
                dev.niccc2007.filet.identity.IdentityRules.locate(
                    last = listOfNotNull(pinned),
                    id = fileId.takeIf { it > 0 },
                    // No record says which build of the index the id is from.
                    trust = dev.niccc2007.filet.identity.IdentityRules.IdTrust.AFTER_PLACE,
                    movedTo = { p -> runCatching { graph.index.movedTo(p) }.getOrNull() },
                    byId = { id -> runCatching { graph.index.pathFor(id) }.getOrNull() },
                    look = { p -> if (dev.niccc2007.filet.locker.LockerPaths.isPrivate(p)) null else runCatching { graph.vfs.stat(p) }.getOrNull() },
                )?.first
            }
            // Found means the filesystem agreed: every step of the lookup looks before it answers,
            // the same verify-before-display rule the search results obey.
            if (node == null) {
                // it's gone. don't look at me
                fail(fileId, "Filet can't find that file. It may have been deleted.")
                return@launch
            }
            val resolved = node.path

            val open = Intent(this@ShortcutRouterActivity, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                putExtra(EXTRA_TARGET, resolved.toString())
                intent.getStringExtra(Shortcuts.EXTRA_HANDLER)?.let { putExtra(EXTRA_HANDLER, it) }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            startActivity(open)
            finish()
        }
    }

    private fun fail(fileId: Long, message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        if (fileId > 0) Shortcuts.disable(this, fileId, message)
        finish()
    }

    companion object {
        const val EXTRA_TARGET = "filet.target"
        const val EXTRA_ACTION = "filet.actionTarget"
        const val EXTRA_HANDLER = "filet.handlerOverride"
    }
}
