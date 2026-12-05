package dev.niccc2007.filet.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistSplitTest {

    private fun split(credit: String, vararg known: String): List<String> {
        val keys = known.map(MusicNames::key).toSet()
        return ArtistSplit.names(credit) { MusicNames.key(it) in keys }
    }

    @Test
    fun `featuring always splits, in every way it is written`() {
        assertEquals(listOf("Drake", "Rihanna"), split("Drake feat. Rihanna"))
        assertEquals(listOf("Drake", "Rihanna"), split("Drake ft. Rihanna"))
        assertEquals(listOf("Drake", "Rihanna"), split("Drake Featuring Rihanna"))
        assertEquals(listOf("Drake", "Rihanna"), split("Drake (feat. Rihanna)"))
        assertEquals(listOf("Drake", "Rihanna"), split("Drake [ft. Rihanna]"))
    }

    @Test
    fun `a tag of several values always splits`() {
        assertEquals(listOf("Daft Punk", "Pharrell Williams"), split("Daft Punk; Pharrell Williams"))
        assertEquals(listOf("Daft Punk", "Pharrell Williams"), split("Daft Punk / Pharrell Williams"))
        // A slash inside a name, with no spaces around it, is the name's.
        assertEquals(listOf("AC/DC"), split("AC/DC"))
    }

    @Test
    fun `a name that ends in feat is one act`() {
        assertEquals(listOf("Little Feat"), split("Little Feat"))
        assertEquals(listOf("Feat"), split("Feat"))
    }

    @Test
    fun `a duo stays whole unless its members record apart here`() {
        assertEquals(listOf("Simon & Garfunkel"), split("Simon & Garfunkel"))
        assertEquals(listOf("Simon & Garfunkel"), split("Simon & Garfunkel", "Simon"))
        assertEquals(listOf("Simon", "Garfunkel"), split("Simon & Garfunkel", "Simon", "Garfunkel"))
        assertEquals(listOf("Tyler, The Creator"), split("Tyler, The Creator"))
        assertEquals(listOf("Crosby, Stills & Nash"), split("Crosby, Stills & Nash", "Nash"))
    }

    @Test
    fun `and, comma and x split between acts that have songs of their own`() {
        assertEquals(listOf("Drake", "Future"), split("Drake & Future", "Drake", "Future"))
        assertEquals(listOf("Drake", "Future"), split("Drake x Future", "Drake", "Future"))
        assertEquals(listOf("Drake", "Future"), split("Drake × Future", "Drake", "Future"))
        assertEquals(listOf("Drake", "Future", "Metro Boomin"), split("Drake, Future & Metro Boomin", "Drake", "Future", "Metro Boomin"))
        // A comma alone, where the duo after it is one act.
        assertEquals(listOf("Jay", "Simon & Garfunkel"), split("Jay, Simon & Garfunkel", "Jay", "Simon & Garfunkel"))
    }

    @Test
    fun `the certain and the conditional cuts work together`() {
        assertEquals(
            listOf("Drake", "Future", "Rihanna"),
            split("Drake & Future feat. Rihanna", "Drake", "Future"),
        )
        assertEquals(listOf("Simon & Garfunkel", "Rihanna"), split("Simon & Garfunkel feat. Rihanna"))
    }

    @Test
    fun `each part knows where it stands in the credit`() {
        val credit = "Drake (feat. Rihanna)"
        val parts = ArtistSplit.parts(credit) { false }
        assertEquals(2, parts.size)
        for (p in parts) assertEquals(p.text, credit.substring(p.start, p.end))
        assertEquals("Rihanna", parts[1].text)
    }

    @Test
    fun `what is known is what stands alone once the certain cuts are made`() {
        val known = ArtistSplit.knownKeys(listOf("Simon & Garfunkel", "Drake feat. Rihanna", null, "<unknown>", ""))
        assertEquals(setOf(MusicNames.key("Simon & Garfunkel"), "drake", "rihanna"), known)
        assertTrue(MusicNames.key("Simon") !in known)
    }
}
