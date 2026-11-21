package dev.niccc2007.filet.shortcuts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shortcuts list is saved in plain settings, so none that points into the Locker is kept. */
class ShortcutStoreLockerTest {

    private fun record(kind: ShortcutKind, target: String) =
        ShortcutRecord(id = "x", kind = kind, label = "x", target = target, createdAt = 1L)

    @Test fun a_shortcut_into_the_locker_is_never_kept() {
        assertFalse(ShortcutStore.keeps(record(ShortcutKind.FILE, "locker:///Bank/march.pdf")))
    }

    @Test fun every_other_kind_is_kept() {
        assertTrue(ShortcutStore.keeps(record(ShortcutKind.FILE, "local:///storage/emulated/0/Download/a.pdf")))
        assertTrue(ShortcutStore.keeps(record(ShortcutKind.ACTION, "SEARCH")))
        assertTrue(ShortcutStore.keeps(record(ShortcutKind.TAB, "playlists")))
    }
}
