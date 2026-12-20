package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import androidx.compose.ui.unit.dp
import org.junit.Test

class SelectionBarConfigTest {

    private fun action(id: String) = SelectionAction(
        id = id,
        label = id,
        icon = androidx.compose.ui.graphics.vector.ImageVector
            .Builder("x", 1.dp, 1.dp, 1f, 1f).build(),
        run = {},
    )

    private val live = listOf(
        "copy", "move", "compress", "rename", "openwith",
        "details", "bookmark", "share", "shortcut", "delete",
    ).map(::action)

    @Test
    fun `the split loses nothing and duplicates nothing`() {
        // The invariant the whole object exists for. An action in neither list is unreachable;
        // an action in both is two buttons doing one thing. Both are silent.
        for (bar in listOf(
            SelectionBarConfig.DEFAULT,
            listOf("copy"),
            listOf("delete", "copy", "share"),
            emptyList(),
        )) {
            val (onBar, more) = SelectionBarConfig.split(live, bar)
            val ids = (onBar + more).map { it.id }
            assertEquals("$bar lost or duplicated", live.size, ids.size)
            assertEquals("$bar", live.map { it.id }.toSet(), ids.toSet())
        }
    }

    @Test
    fun `the bar follows the chosen order, the rest keep theirs`() {
        val (onBar, more) = SelectionBarConfig.split(live, listOf("delete", "copy"))
        assertEquals(listOf("delete", "copy"), onBar.map { it.id })
        // The remainder keeps the order selectionActions produced, which carries the grouping.
        assertEquals(live.map { it.id } - setOf("delete", "copy"), more.map { it.id })
    }

    @Test
    fun `an id with no live action is skipped, not drawn as a gap`() {
        // `install` only exists for an APK. A permanent hole in the bar for every other
        // selection is worse than a shorter bar.
        val (onBar, _) = SelectionBarConfig.split(live, listOf("copy", "install", "delete"))
        assertEquals(listOf("copy", "delete"), onBar.map { it.id })
    }

    @Test
    fun `a stored bar survives renames and bad edits`() {
        assertEquals(SelectionBarConfig.DEFAULT, SelectionBarConfig.normalise(null))
        assertEquals(SelectionBarConfig.DEFAULT, SelectionBarConfig.normalise(""))
        // Every id gone means the fallback, not a blank strip with no way back to Settings.
        assertEquals(SelectionBarConfig.DEFAULT, SelectionBarConfig.normalise("nope,gone"))
        assertEquals(listOf("copy"), SelectionBarConfig.normalise("copy,copy, copy "))
        assertEquals(listOf("copy", "delete"), SelectionBarConfig.normalise("copy,nope,delete"))
    }

    @Test
    fun `a stored bar holds any number`() {
        // The bar slides now, so there is no five to stop at.
        val all = SelectionBarConfig.IDS.joinToString(",")
        assertEquals(SelectionBarConfig.IDS, SelectionBarConfig.normalise(all))
    }

    @Test
    fun `encode and normalise round trip`() {
        val ids = listOf("delete", "copy", "share")
        assertEquals(ids, SelectionBarConfig.normalise(SelectionBarConfig.encode(ids)))
    }

    @Test
    fun `the last entry cannot be removed`() {
        // A bar with nothing on it is one More button and a count, which reads as a failure to
        // load rather than as a choice.
        assertEquals(listOf("copy"), SelectionBarConfig.toggled(listOf("copy"), "copy"))
    }

    @Test
    fun `adding is never refused`() {
        val most = SelectionBarConfig.IDS.dropLast(1)
        assertEquals(SelectionBarConfig.IDS, SelectionBarConfig.toggled(most, SelectionBarConfig.IDS.last()))
    }

    @Test
    fun `an unknown id changes nothing`() {
        val ids = listOf("copy", "delete")
        assertEquals(ids, SelectionBarConfig.toggled(ids, "not-an-action"))
    }

    @Test
    fun `every choosable id is one the action list actually produces`() {
        // The drift this catches: renaming an action's id and leaving the table alone gives a
        // Settings row that switches on something nobody can find.
        val icon = androidx.compose.ui.graphics.vector.ImageVector
            .Builder("x", 1.dp, 1.dp, 1f, 1f).build()
        val icons = SelectionIcons(
            icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon,
            icon, icon,
        )
        val on = SelectionCallbacks(
            copy = {}, move = {}, send = {}, delete = {}, compress = {}, rename = {},
            openWith = {}, details = {}, bookmark = {}, nearby = {}, shortcut = {},
            copyPath = {}, folderIcon = {},
        )
        // Folders get their own rows (Change icon), which a selection of files never shows.
        val forFolders = selectionActions(
            count = 2, readOnly = null, icons = icons, on = on,
            shape = SelectionShape(count = 2, folders = 2),
        ).map { it.id }.toSet()
        val produced = forFolders + selectionActions(
            count = 1,
            readOnly = null,
            icons = icons,
            on = on,
            // Every conditional action switched ON, because the question this asks is whether the
            // catalogue can ever produce each id - not whether it does for one particular file.
            //
            // The shape has to qualify for everything too, now that rows are ABSENT when they
            // are meaningless rather than present and blocked. A default shape has no playable
            // and no media items, so playlist, queue and gallery would be missing and this
            // would fail for the right reason at the wrong question.
            shape = SelectionShape(count = 1, folders = 0, playable = 1, media = 1),
            installable = true,
            hasMetadata = true,
            announceable = true,
        ).map { it.id }.toSet()

        for (id in SelectionBarConfig.IDS) {
            assertTrue("$id is choosable but never produced", id in produced)
        }
    }

    @Test
    fun `an entry moves one place and nothing else changes`() {
        val ids = listOf("copy", "move", "rename", "delete")
        assertEquals(listOf("delete", "copy", "move", "rename"), SelectionBarConfig.moved(ids, 3, 0))
        assertEquals(listOf("move", "copy", "rename", "delete"), SelectionBarConfig.moved(ids, 0, 1))
        // Out of range is a dead button, not a clamp that swaps the wrong pair.
        assertEquals(ids, SelectionBarConfig.moved(ids, 0, -1))
        assertEquals(ids, SelectionBarConfig.moved(ids, 3, 4))
        assertEquals(ids, SelectionBarConfig.moved(ids, 2, 2))
    }

    @Test
    fun `the menu's icon row is unchanged until the bar is arranged`() {
        assertEquals(QUICK_IDS, SelectionBarConfig.contextQuick(null))
        assertEquals(QUICK_IDS, SelectionBarConfig.contextQuick(""))
    }

    @Test
    fun `an arranged bar leads the menu's icon row, topped up from the standard verbs`() {
        val row = SelectionBarConfig.contextQuick("delete,details,copy")
        assertEquals(listOf("delete", "details", "copy", "move", "rename"), row)
        // Never a duplicate, and never longer than the row has room for.
        assertEquals(row.distinct(), row)
        assertEquals(QUICK_IDS.size, SelectionBarConfig.contextQuick(SelectionBarConfig.IDS.joinToString(",")).size)
    }

    @Test
    fun `a bar that held Nearby, Fast share or Send holds Share in that place`() {
        assertEquals(listOf("copy", "share", "delete"), SelectionBarConfig.normalise("copy,nearby,fastshare,delete"))
        assertEquals(listOf("share"), SelectionBarConfig.normalise("fastshare"))
        // Send went under Share as Send to: a bar that had it keeps a button where it stood.
        assertEquals(listOf("copy", "share", "delete"), SelectionBarConfig.normalise("copy,send,delete"))
        assertEquals(listOf("share", "copy"), SelectionBarConfig.normalise("send,copy,share"))
        assertEquals(listOf("share"), SelectionBarConfig.normalise("send"))
    }

    @Test
    fun `send is no longer a button of its own`() {
        assertTrue("send" !in SelectionBarConfig.IDS)
        assertTrue("send" !in QUICK_IDS)
    }

    @Test
    fun `the default bar is the six a selection is mostly for`() {
        assertEquals(listOf("copy", "move", "rename", "delete", "share", "compress"), SelectionBarConfig.DEFAULT)
    }

    @Test
    fun `the default bar is valid`() {
        for (id in SelectionBarConfig.DEFAULT) {
            assertNotNull("$id has no label", SelectionBarConfig.labelFor(id))
            assertTrue("$id is not choosable", id in SelectionBarConfig.IDS)
        }
    }
}
