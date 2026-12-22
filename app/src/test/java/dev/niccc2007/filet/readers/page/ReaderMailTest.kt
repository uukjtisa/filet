package dev.niccc2007.filet.readers.page

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reports are read as if the document had written them, because its words and numbers are in them. */
class ReaderMailTest {

    @Test fun `each kind of report is read`() {
        assertEquals(ReaderMail.Shown(3), ReaderMail.read("""{"is":"shown","pages":3}"""))
        assertEquals(ReaderMail.Count(98, true), ReaderMail.read("""{"is":"count","pages":98,"all":true}"""))
        val p = ReaderMail.read("""{"is":"place","item":4,"within":0.25,"whole":0.5,"label":"Compost","mark":"epubcfi(/6/4!/4/2)","end":true}""") as ReaderMail.Place
        assertEquals(4, p.item); assertEquals(0.25f, p.within, 0f); assertEquals("epubcfi(/6/4!/4/2)", p.mark); assertTrue(p.end); assertFalse(p.top)
        assertEquals(ReaderMail.Contents(listOf(ReaderMail.Entry("One", 0, "a"), ReaderMail.Entry("Two", 1, "b"))), ReaderMail.read("""{"is":"contents","entries":[{"title":"One","mark":"a"},{"title":"Two","depth":1,"mark":"b"}]}"""))
        assertEquals(ReaderMail.Failed(ReaderMail.Why.WRONG_PASSWORD, "x"), ReaderMail.read("""{"is":"failed","why":"wrong_password","detail":"x"}"""))
    }

    @Test fun `anything else is dropped whole`() {
        for (j in listOf(
            "", "null", "[]", "3", "\"place\"", "{", "{}", """{"is":"open"}""", """{"is":3}""", """{"is":"shown"} {"is":"shown"}""",
            """{"is":"shown","pages":-1}""", """{"is":"shown","pages":1.5}""", """{"is":"shown","pages":"3"}""", """{"is":"shown","pages":1e12}""",
            """{"is":"place","within":2}""", """{"is":"place","within":-0.1}""", """{"is":"place","top":"yes"}""", """{"is":"place","label":7}""",
            """{"is":"contents"}""", """{"is":"contents","entries":[3]}""", """{"is":"found","count":2,"at":3}""", """{"is":"failed","why":"because"}""",
        )) assertNull(j, ReaderMail.read(j))
    }

    @Test fun `a list of contents has a limit`() {
        fun list(n: Int) = """{"is":"contents","entries":[${(1..n).joinToString(",") { """{"title":"t"}""" }}]}"""
        assertNotNull(ReaderMail.read(list(ReaderMail.MOST_ENTRIES)))
        assertNull(ReaderMail.read(list(ReaderMail.MOST_ENTRIES + 1)))
    }

    @Test fun `words are one clean line of a known length`() {
        fun label(s: String) = (ReaderMail.read(org.json.JSONObject().put("is", "place").put("label", s).toString()) as ReaderMail.Place).label
        assertEquals("a b c", label(" a\n\tb   c "))
        // Right-to-left overrides are how a name is made to read as another.
        assertEquals("photo gpj.exe", label("photo \u202egpj.exe\u202c\u0007"))
        assertTrue(label("x".repeat(5_000)).length <= 200)
        assertNull("a mark is whole or nothing", ReaderMail.read(org.json.JSONObject().put("is", "place").put("mark", "m".repeat(2_001)).toString()))
    }

    @Test fun `only a web, mail or phone address can be offered`() {
        fun link(a: String) = ReaderMail.read(org.json.JSONObject().put("is", "link").put("address", a).toString())
        for (a in listOf("https://example.com/a?b=c", "mailto:a@example.com", "tel:123")) assertEquals(ReaderMail.Link(a), link(a))
        for (a in listOf("javascript:alert(1)", "file:///sdcard/a", "content://x", "intent:#Intent;end", "https://a b", "https://a\u0000", "", "example.com", "data:text/html,x")) assertNull(a, link(a))
    }

    @Test fun `a flood is not heard, and the next second is`() {
        val l = MailLimit(perSecond = 5, charsPerSecond = 100)
        repeat(5) { assertTrue(l.take(10, 1_000)) }
        assertFalse(l.take(1, 1_500))
        assertTrue(l.take(90, 2_000))
        assertFalse("too much at once", l.take(11, 2_000))
        assertTrue(l.take(10, 2_001))
    }
}
