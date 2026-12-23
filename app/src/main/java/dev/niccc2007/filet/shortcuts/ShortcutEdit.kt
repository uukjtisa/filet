package dev.niccc2007.filet.shortcuts

import dev.niccc2007.filet.browser.TabTarget
import dev.niccc2007.filet.identity.IdentityRules
import dev.niccc2007.filet.script.Script
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath

/**
 * The file a file shortcut is for, found the one way Filet finds a file again
 * ([IdentityRules.locate]): a certain move in the file history, then its file id, then where it
 * was pinned (an id of unknown age comes after the place).
 *
 * A file moved or renamed since it was pinned still opens from the home screen. Looking only where
 * it was pinned called it gone, so the one icon that still worked could not be edited; going by
 * the id alone missed a rename Filet had just made, until the index listed the folder again.
 *
 * @param byId the file's path now, from the index.
 * @param movedTo where the file history says a path's file went.
 * @param trust how far the record's id is believed: none when the index has been cleared since.
 * @param stat the file at a path, or null when nothing is there.
 */
internal suspend fun <N : Any> findForEdit(
    record: ShortcutRecord,
    byId: suspend (Long) -> VPath?,
    movedTo: suspend (VPath) -> VPath? = { null },
    trust: IdentityRules.IdTrust = IdentityRules.IdTrust.BEFORE_PLACE,
    stat: suspend (VPath) -> N?,
): N? {
    // where did this shortcut point again
    val pinnedAt = runCatching { VPath.parse(record.target) }.getOrNull()
    return IdentityRules.locate(listOfNotNull(pinnedAt), record.fileId, trust, movedTo, byId, stat)?.first
}

/**
 * [record]'s file now, with the record and its icon on the home screen following it there
 * ([ShortcutStore.followed]). Null for a shortcut that is not a file's, or one whose file nothing
 * found. Every place that resolves a file shortcut goes through this: a tap, Edit, and a resend.
 */
internal suspend fun shortcutFile(graph: dev.niccc2007.filet.FiletGraph, record: ShortcutRecord): VNode? {
    if (record.kind != ShortcutKind.FILE) return null
    val epoch = runCatching { graph.index.epoch() }.getOrNull()
    val node = findForEdit(
        record,
        byId = { id -> runCatching { graph.index.pathFor(id) }.getOrNull() },
        movedTo = { p -> runCatching { graph.index.movedTo(p) }.getOrNull() },
        trust = IdentityRules.idTrust(record.ix, epoch),
        // A file that went into the Locker is gone as far as the home screen knows: its name
        // stays in the Locker.
        stat = { p -> if (dev.niccc2007.filet.locker.LockerPaths.isPrivate(p)) null else runCatching { graph.vfs.stat(p) }.getOrNull() },
    ) ?: return null
    // A record from before builds were kept learns its build once its id is seen to name this file.
    val id = record.fileId
    val ix = record.ix ?: epoch?.takeIf { id != null && runCatching { graph.index.pathFor(id) }.getOrNull() == node.path }
    graph.shortcuts.followed(record, node, ix)
    return node
}

/**
 * What the shortcut sheet edits for [record], or null when what it opens is gone.
 *
 * Every kind, and every record however old: one kept before the sheet existed has no icon and,
 * for a file, no `dir`, and neither is needed here. The file is looked at afresh, and the sheet
 * opens on the kind's own icon when none was chosen.
 *
 * @param file what [findForEdit] found, as the sheet's subject.
 * @param script a script by its id.
 */
internal fun editSubject(record: ShortcutRecord, file: PinSubject.File?, script: (String) -> Script?): PinSubject? =
    when (record.kind) {
        ShortcutKind.FILE -> file
        ShortcutKind.TAB -> TabTarget.byId(record.target)?.let { PinSubject.Tab(it) }
        ShortcutKind.ACTION -> AppAction.parse(record.target)?.let { PinSubject.Action(it) }
        ShortcutKind.SCRIPT -> script(record.target)?.let { PinSubject.Scripted(it) }
    }
