package dev.niccc2007.filet.icons

import dev.niccc2007.filet.shortcuts.ShortcutIcon
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which pinned folder shortcuts are redrawn when the folder changes: only those drawn as a folder. */
class FolderShortcutFollowTest {

    @Test
    fun `a folder icon follows the folder, its own look or the folder's`() {
        assertTrue(FolderShortcutIcon.followsFolder(ShortcutIcon.Folder(null)))
        assertTrue(FolderShortcutIcon.followsFolder(ShortcutIcon.Folder(FolderLook("download", "green"))))
    }

    @Test
    fun `an emblem on its own is never redrawn as a folder`() {
        assertFalse(FolderShortcutIcon.followsFolder(ShortcutIcon.Emblem("download", "green")))
        assertFalse(FolderShortcutIcon.followsFolder(ShortcutIcon.Filet))
        assertFalse(FolderShortcutIcon.followsFolder(ShortcutIcon.Simple))
        assertFalse(FolderShortcutIcon.followsFolder(ShortcutIcon.Drawing("files")))
    }

    @Test
    fun `a shortcut kept before the sheet had choices still follows`() {
        assertTrue(FolderShortcutIcon.followsFolder(null))
    }
}
