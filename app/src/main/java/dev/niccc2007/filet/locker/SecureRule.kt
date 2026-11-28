package dev.niccc2007.filet.locker

import dev.niccc2007.filet.vfs.VPath

/**
 * When Filet's window refuses screenshots and shows blank in recent apps (`FLAG_SECURE`): with
 * Block screenshots on, while the Locker's own screens or one of its files are showing.
 *
 * Decision: only then, not for as long as the Locker is open. A Keep unlocked can hold it open
 * for hours, and blocking every screenshot of every other folder for that long would make the
 * switch one people turn off. A screenshot is a plain copy of what is on screen, so it is what
 * is on screen that decides.
 *
 * One caller, MainActivity, where every viewer and the browser draw.
 */
object SecureRule {
    /**
     * Each Locker by its own setting: secured while any Locker whose block is on shows.
     *
     * @param blocks whether the Locker with this id blocks screenshots. A locked Locker's setting is
     *   sealed inside it, so a locked one blocks: its password field is never caught by a setting
     *   nobody can read yet.
     * @param shown the folders visible panes show: a Locker's files, its Home, its set-up or its
     *   password field.
     * @param asking the Locker whose password card is over the screen, or null.
     * @param opened the file a viewer has open, or null.
     */
    fun secures(blocks: (id: String?) -> Boolean, shown: Collection<VPath>, asking: String?, opened: VPath?): Boolean =
        shown.any { LockerPaths.isPrivate(it) && blocks(LockerPaths.idOf(it)) } ||
            (asking != null && blocks(asking)) ||
            (opened != null && LockerPaths.isPrivate(opened) && blocks(LockerPaths.idOf(opened)))
}
