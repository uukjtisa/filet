package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What search does on each kind of tab.
 *
 * Bug identified: search was written for the folder pane and every other pane inherited it, so
 * searching from Settings walked the filesystem and returned files - not settings, and not
 * something that pane could display.
 */
class SearchScopeTest {

    @Test
    fun `searching in settings does not search the filesystem`() {
        // The report.
        assertNotEquals(SearchMode.FILESYSTEM, searchPlan(PaneKind.SETTINGS))
        assertEquals(SearchMode.FILTER, searchPlan(PaneKind.SETTINGS))
    }

    @Test
    fun `a folder pane still searches the device`() {
        // The control. A change that stopped the filesystem search everywhere would fix the
        // report and remove the feature.
        assertEquals(SearchMode.FILESYSTEM, searchPlan(PaneKind.FOLDER))
    }

    @Test
    fun `every list-shaped pane narrows its own rows`() {
        for (kind in listOf(
            PaneKind.SCRIPTS, PaneKind.BOOKMARKS, PaneKind.RECENT, PaneKind.HISTORY,
            PaneKind.SHORTCUTS, PaneKind.REMOTES, PaneKind.ACTIVITY,
        )) {
            assertEquals(kind.name, SearchMode.FILTER, searchPlan(kind))
        }
    }

    @Test
    fun `panes where search means nothing do not offer it`() {
        // About is a page of prose and there is nothing in it to find.
        assertEquals(SearchMode.NONE, searchPlan(PaneKind.ABOUT))
        assertFalse(searchOffered(PaneKind.ABOUT))
        // Nearby lists the devices in reach - a handful at most, nothing to narrow.
        assertEquals(SearchMode.NONE, searchPlan(PaneKind.NEARBY))
        assertFalse(searchOffered(PaneKind.NEARBY))
    }

    @Test
    fun `home searches the device`() {
        // Changed deliberately, and the old expectation is why it is worth a test of its own.
        // HOME was NONE, on the reasoning that Home is a few cards with nothing to search - but
        // the search bar and all four scope chips were rendered on Home regardless, so the
        // control was there and only the answer was missing. Typing on it returned nothing.
        //
        // A whole-device search is exactly what somebody typing on Home means, and the index can
        // answer it. Which scopes get offered there is SearchReach's job, since Home has no
        // folder for the folder-shaped ones to refer to.
        assertEquals(SearchMode.FILESYSTEM, searchPlan(PaneKind.HOME))
        assertTrue(searchOffered(PaneKind.HOME))
    }

    @Test
    fun `search is offered everywhere it can do something`() {
        for (kind in PaneKind.entries) {
            assertEquals(
                "$kind disagrees with itself about whether search is offered",
                searchPlan(kind) != SearchMode.NONE,
                searchOffered(kind),
            )
        }
    }

    @Test
    fun `every pane kind has an answer`() {
        // The hole this table exists to close. A kind added without a decision would have
        // inherited a filesystem search it cannot use, which is exactly how this happened.
        for (kind in PaneKind.entries) {
            assertTrue(kind.name, searchPlan(kind) in SearchMode.entries)
        }
    }

    @Test
    fun `the hint says which of the two it will do`() {
        assertTrue(searchHint(PaneKind.FOLDER).contains("device"))
        assertTrue(searchHint(PaneKind.SETTINGS).contains("screen"))
        // Home searches the device now, so it gets the device's hint rather than none.
        assertTrue(searchHint(PaneKind.HOME).contains("device"))
    }

    @Test
    fun `the two hints are different, so the field never lies about its scope`() {
        assertNotEquals(searchHint(PaneKind.FOLDER), searchHint(PaneKind.SETTINGS))
    }

    @Test
    fun `the reach and field chips appear only where search walks the device`() {
        // They were drawn on every tab with the field open, Settings and the categories
        // included, where "This phone" and type: did nothing at all.
        for (kind in PaneKind.entries) {
            assertEquals(kind.name, searchPlan(kind) == SearchMode.FILESYSTEM, searchChipsShown(kind))
        }
        assertTrue(searchChipsShown(PaneKind.FOLDER))
        assertTrue(searchChipsShown(PaneKind.HOME))
        assertFalse(searchChipsShown(PaneKind.SETTINGS))
        assertFalse(searchChipsShown(PaneKind.CATEGORY))
        assertFalse(searchChipsShown(PaneKind.HISTORY))
    }

    @Test
    fun `a filtering tab does not offer a field it cannot use`() {
        assertEquals("filter Settings", searchFieldHint(PaneKind.SETTINGS, "Settings"))
        assertFalse(searchFieldHint(PaneKind.CATEGORY, "Photos").contains("from:"))
        assertFalse(searchFieldHint(PaneKind.CATEGORY, "Photos").contains("*."))
        assertTrue(searchFieldHint(PaneKind.FOLDER, "Download").contains("*.pdf"))
        assertEquals(searchHint(PaneKind.HOME), searchFieldHint(PaneKind.HOME, "Home"))
    }
}
