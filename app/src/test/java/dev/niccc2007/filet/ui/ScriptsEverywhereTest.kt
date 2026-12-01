package dev.niccc2007.filet.ui

import dev.niccc2007.filet.apk.InstalledApps
import dev.niccc2007.filet.browser.naturalCompare
import dev.niccc2007.filet.playback.MusicScrollLabel
import dev.niccc2007.filet.webdav.DavDiscovery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text in any script, wherever the app matches, marks, names or sorts it. */
class ScriptsEverywhereTest {

    @Test fun a_list_finds_what_the_file_search_finds() {
        assertTrue(TextMatch.matches("resume", "Résumé"))
        assertTrue(TextMatch.matches("गाने", "हिंदी गाने"))
        assertFalse(TextMatch.matches("कल", "कुल"))
    }

    @Test fun a_lists_highlight_is_whole_characters() {
        assertEquals(listOf(0..2), TextMatch.spans("हिंदी", "ह"))
        assertEquals(listOf(0..3), TextMatch.spans("👍🏽 ok", "👍"))
        assertEquals(listOf(0..5), TextMatch.spans("Résumé.pdf", "resume"))
    }

    @Test fun a_joined_script_is_marked_without_a_weight_change() {
        val ink = androidx.compose.ui.graphics.Color.Red
        assertEquals(null, matchStyle(ink, joins = true).fontWeight)
        assertTrue(matchStyle(ink).fontWeight != null)
    }

    @Test fun an_app_name_keeps_its_script() {
        assertEquals("हिंदी", InstalledApps.sanitise("हिंदी"))
        assertEquals("a_b", InstalledApps.sanitise("a👍b"))
        assertEquals("a_b", InstalledApps.sanitise("a/b"))
    }

    @Test fun digits_of_every_script_sort_by_value() {
        assertTrue(naturalCompare("फ़ाइल ९", "फ़ाइल १०") < 0)
        assertTrue(naturalCompare("file 2", "file 10") < 0)
        assertTrue(naturalCompare("file ०२", "file १") > 0)
    }

    @Test fun the_music_letter_is_a_whole_letter() {
        assertEquals("क", MusicScrollLabel.initial("कहानी"))
        assertEquals("𐐀", MusicScrollLabel.initial("𐐨abc"))
        assertEquals("#", MusicScrollLabel.initial("👍 song"))
    }

    @Test fun the_network_name_fits_its_bytes() {
        val name = DavDiscovery.serviceName("फ़ोन".repeat(10), "हिंदी".repeat(10))
        assertTrue(name.toByteArray(Charsets.UTF_8).size <= 63)
        assertEquals(DavDiscovery.NAME_PREFIX + "pixel-home", DavDiscovery.serviceName("pixel", "home"))
    }

    @Test fun a_download_keeps_its_name_in_any_script() {
        val d = dev.niccc2007.filet.nearby.Disposition.attachment("हिंदी.zip")
        assertTrue(d, d.startsWith("attachment; filename=\"_____.zip\"; filename*=UTF-8''%E0%A4%B9"))
        assertTrue(d.endsWith(".zip"))
        assertEquals("attachment; filename=\"plain name.txt\"", dev.niccc2007.filet.nearby.Disposition.attachment("plain name.txt"))
        assertTrue(dev.niccc2007.filet.nearby.Disposition.attachment("a\"b").contains("filename*=UTF-8''a%22b"))
    }
}
