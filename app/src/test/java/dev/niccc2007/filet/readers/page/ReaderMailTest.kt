package dev.niccc2007.filet.readers.page

import dev.niccc2007.filet.readers.engine.DocReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reports are read as if the document had written them, because its words and numbers are in them. */
class ReaderMailTest {

    @Test fun `each kind of report is read`() {
        assertEquals(DocReport.Shown(3), ReaderMail.read("""{"is":"shown","pages":3}"""))
        assertEquals(DocReport.Count(98, true), ReaderMail.read("""{"is":"count","pages":98,"all":true}"""))
        val p = ReaderMail.read("""{"is":"place","item":4,"within":0.25,"whole":0.5,"label":"Compost","mark":"epubcfi(/6/4!/4/2)","end":true}""") as DocReport.Place
        assertEquals(4, p.item); assertEquals(0.25f, p.within, 0f); assertEquals("epubcfi(/6/4!/4/2)", p.mark); assertTrue(p.end); assertFalse(p.top)
        assertEquals(DocReport.Contents(listOf(DocReport.Entry("One", 0, "a", 0f), DocReport.Entry("Two", 1, "b", 0.5f)), false), ReaderMail.read("""{"is":"contents","entries":[{"title":"One","mark":"a"},{"title":"Two","depth":1,"mark":"b","at":0.5}],"more":false}"""))
        assertEquals(DocReport.Book("Alice", "L. Carroll", false, true, true), ReaderMail.read("""{"is":"book","title":"Alice","by":"L. Carroll","fixed":false,"backwards":true,"single":true}"""))
        assertEquals(DocReport.Ask, ReaderMail.read("""{"is":"ask"}"""))
        assertEquals(DocReport.Peek("down the hole"), ReaderMail.read("""{"is":"peek","text":" down\nthe hole"}"""))
        assertEquals(DocReport.Turned(7), ReaderMail.read("""{"is":"turned","id":7}"""))
        assertEquals(DocReport.Jumped("epubcfi(/6/4)"), ReaderMail.read("""{"is":"jumped","mark":"epubcfi(/6/4)"}"""))
        assertEquals(DocReport.Failed(DocReport.Why.WRONG_PASSWORD, "x"), ReaderMail.read("""{"is":"failed","why":"wrong_password","detail":"x"}"""))
    }

    @Test fun `a document that fails halfway is not left half open`() {
        val whole = ReaderMail.read("""{"is":"failed","why":"engine","whole":true}""") as DocReport.Failed
        val part = ReaderMail.read("""{"is":"failed","why":"engine"}""") as DocReport.Failed
        assertTrue(ReaderState.ends(whole, shown = true))
        assertFalse("one page of many", ReaderState.ends(part, shown = true))
        assertTrue("nothing on screen yet", ReaderState.ends(part, shown = false))
        assertTrue(ReaderState.ends(DocReport.Failed(DocReport.Why.DAMAGED, ""), shown = true))
    }

    @Test fun `times, and a step not reached`() {
        assertEquals(DocReport.Took(5, 6, 7, 8, 9, -1), ReaderMail.read("""{"is":"took","ready":5,"read":6,"parsed":7,"shown":8,"drawn":9}"""))
        assertEquals(DocReport.Pan(900, 50, 3, 40), ReaderMail.read("""{"is":"pan","ms":900,"frames":50,"missed":3,"worst":40}"""))
        assertNull(ReaderMail.read("""{"is":"took","ready":"a word"}"""))
        assertNull(ReaderMail.read("""{"is":"pan","ms":-1}"""))
    }

    @Test fun `where a selection is`() {
        val p = ReaderMail.read("""{"is":"picked","kind":"cells","a":true,"ax":0.1,"ay":0.2,"ah":0,"b":false,"left":0.1,"top":0.2,"right":1,"bottom":0.5,"r0":4,"c0":1,"r1":9,"c1":4,"swapped":true}""") as DocReport.Picked
        assertEquals(DocReport.Picked.Kind.CELLS, p.kind)
        assertEquals(DocReport.Picked.End(.1f, .2f, 0f), p.start)
        assertNull("out of sight", p.end)
        assertEquals(DocReport.Picked.Cells(4, 1, 9, 4), p.cells)
        assertEquals(DocReport.Unpicked, ReaderMail.read("""{"is":"picked","kind":"none"}"""))
        for (bad in listOf("\"kind\":\"words\"", "\"kind\":\"text\",\"a\":true,\"ax\":1.5", "\"kind\":\"cells\",\"r0\":-1", "\"kind\":\"text\",\"swapped\":1")) assertNull(bad, ReaderMail.read("{\"is\":\"picked\",$bad}"))
    }

    @Test fun `why a page stood still, and what a page without words is`() {
        assertEquals(DocReport.Stopped(3400, 9000, DocReport.Stopped.Work.FONTS), ReaderMail.read("""{"is":"stopped","ms":3400,"at":9000,"doing":"fonts"}"""))
        assertNull("only work it knows", ReaderMail.read("""{"is":"stopped","ms":3400,"at":9000,"doing":"Letter to Ann.docx"}"""))
        assertEquals(DocReport.Wordless(2, scan = true), ReaderMail.read("""{"is":"spots","what":"none","page":2,"scan":true}"""))
        assertEquals("ar", (ReaderMail.read("""{"is":"book","title":"","by":"","fixed":false,"backwards":true,"language":"ar"}""") as DocReport.Book).language)
    }

    @Test fun `where words are on a page the app draws`() {
        val s = ReaderMail.read("""{"is":"spots","what":"pick","rects":[[2,0.1,0.2,0.5,0.25],[3,0,0,1,1]],"a":[2,0.1,0.25,0.02],"b":[3,1,1,0.02],"back":true}""") as DocReport.Spots
        assertEquals(listOf(DocReport.Spots.Box(2, .1f, .2f, .5f, .25f), DocReport.Spots.Box(3, 0f, 0f, 1f, 1f)), s.boxes)
        assertEquals(DocReport.Spots.Spot(2, .1f, .25f, .02f), s.start)
        assertTrue(s.back && !s.found)
        assertTrue("let go of", (ReaderMail.read("""{"is":"spots","what":"find"}""") as DocReport.Spots).run { found && boxes.isEmpty() && start == null })
        assertEquals(DocReport.Wordless(7, read = false), ReaderMail.read("""{"is":"spots","what":"none","page":7,"unread":true}"""))
        assertEquals(DocReport.Wordless(7), ReaderMail.read("""{"is":"spots","what":"none","page":7}"""))
        for (bad in listOf("\"what\":\"all\"", "\"what\":\"pick\",\"rects\":[[0,0,0,2,1]]", "\"what\":\"pick\",\"rects\":[[0,0,0,1]]", "\"what\":\"pick\",\"rects\":[\"a\"]", "\"what\":\"pick\",\"a\":[-1,0,0,0]", "\"what\":\"find\",\"rects\":[${List(1001) { "[0,0,0,1,1]" }.joinToString(",")}]")) assertNull(bad.take(60), ReaderMail.read("{\"is\":\"spots\",$bad}"))
    }

    @Test fun `what is copied is text and never too much of it`() {
        assertEquals("a\tb\n\"c\"", ReaderMail.text("\"a\\tb\\n\\\"c\\\"\""))
        for (no in listOf(null, "null", "", "12", "{}", "[\"a\"]", "\"half")) assertEquals("$no", "", ReaderMail.text(no))
        assertEquals(ReaderMail.MOST_PICKED, ReaderMail.text("\"" + "a".repeat(ReaderMail.MOST_PICKED + 9) + "\"").length)
    }

    @Test fun `anything else is dropped whole`() {
        for (j in listOf(
            "", "null", "[]", "3", "\"place\"", "{", "{}", """{"is":"open"}""", """{"is":3}""", """{"is":"shown"} {"is":"shown"}""",
            """{"is":"shown","pages":-1}""", """{"is":"shown","pages":1.5}""", """{"is":"shown","pages":"3"}""", """{"is":"shown","pages":1e12}""",
            """{"is":"place","within":2}""", """{"is":"place","within":-0.1}""", """{"is":"place","top":"yes"}""", """{"is":"place","label":7}""",
            """{"is":"contents"}""", """{"is":"contents","entries":[{"at":1.5}]}""", """{"is":"book","fixed":"no"}""", """{"is":"turned","id":-1}""", """{"is":"jumped","mark":"a\u0000b"}""", """{"is":"contents","entries":[3]}""", """{"is":"found","count":2,"at":3}""", """{"is":"failed","why":"because"}""",
        )) assertNull(j, ReaderMail.read(j))
    }

    @Test fun `a list of contents has a limit`() {
        fun list(n: Int) = """{"is":"contents","entries":[${(1..n).joinToString(",") { """{"title":"t"}""" }}]}"""
        assertNotNull(ReaderMail.read(list(ReaderMail.MOST_ENTRIES)))
        assertNull(ReaderMail.read(list(ReaderMail.MOST_ENTRIES + 1)))
    }

    @Test fun `words are one clean line of a known length`() {
        fun label(s: String) = (ReaderMail.read(org.json.JSONObject().put("is", "place").put("label", s).toString()) as DocReport.Place).label
        assertEquals("a b c", label(" a\n\tb   c "))
        // Right-to-left overrides are how a name is made to read as another.
        assertEquals("photo gpj.exe", label("photo \u202egpj.exe\u202c\u0007"))
        assertTrue(label("x".repeat(5_000)).length <= 200)
        assertNull("a mark is whole or nothing", ReaderMail.read(org.json.JSONObject().put("is", "place").put("mark", "m".repeat(2_001)).toString()))
    }

    @Test fun `only a web, mail or phone address can be offered`() {
        fun link(a: String) = ReaderMail.read(org.json.JSONObject().put("is", "link").put("address", a).toString())
        for (a in listOf("https://example.com/a?b=c", "mailto:a@example.com", "tel:123")) assertEquals(DocReport.Link(a), link(a))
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
