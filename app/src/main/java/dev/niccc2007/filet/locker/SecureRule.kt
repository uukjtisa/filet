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
     * @param lockerInPane a pane is showing a Locker folder: its files, its Home, its set-up or
     *   its password field.
     * @param askingPassword the card asking for the Locker's password is over the screen.
     * @param opened the file a viewer has open, or null.
     */
    fun secures(blockOn: Boolean, lockerInPane: Boolean, askingPassword: Boolean, opened: VPath?): Boolean =
        blockOn && (lockerInPane || askingPassword || (opened != null && LockerPaths.isPrivate(opened)))
}
