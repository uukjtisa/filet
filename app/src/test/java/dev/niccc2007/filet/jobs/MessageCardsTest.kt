package dev.niccc2007.filet.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which card a message lands on, how long it stays, and which card makes room. */
class MessageCardsTest {

    private data class C(val name: String, val kind: JobKind?, val running: Boolean = false, val undo: Boolean = false)

    private fun takes(kind: JobKind?, vararg cards: C) = MessageCards.takes(kind, cards.toList(), { it.kind }, { it.running })?.name

    @Test
    fun `the message that ends a job takes that job's card over`() {
        assertEquals("bin", takes(JobKind.DELETE, C("copy", JobKind.COPY), C("bin", JobKind.DELETE)))
    }

    @Test
    fun `of two copies, the one that ended gives its card, not the one still going`() {
        assertEquals("ended", takes(JobKind.COPY, C("going", JobKind.COPY, running = true), C("ended", JobKind.COPY)))
        // Neither known to have ended: a guess could name the wrong one.
        assertNull(takes(JobKind.COPY, C("a", JobKind.COPY, running = true), C("b", JobKind.COPY, running = true)))
    }

    @Test
    fun `a job not marked as ended yet still gives its card when it is the only one`() {
        assertEquals("only", takes(JobKind.COPY, C("only", JobKind.COPY, running = true)))
    }

    @Test
    fun `a message of no job gets a card of its own`() {
        assertNull(takes(null, C("copy", JobKind.COPY), C("odd", null)))
        assertNull(takes(JobKind.DELETE, C("copy", JobKind.COPY)))
    }

    @Test
    fun `an Undo and a long message stay long enough, whatever the setting`() {
        val m = MessageCards()
        assertEquals(2_000L, MessageCards.lifeOf(m.say("Copied"), 2_000L))
        assertEquals(MessageCards.UNDO_MS, MessageCards.lifeOf(m.say("1 moved to the bin", undo = {}), 2_000L))
        assertEquals(MessageCards.UNDO_MS, MessageCards.lifeOf(m.say("x".repeat(90)), 2_000L))
        assertEquals("a longer choice is kept", 8_000L, MessageCards.lifeOf(m.say("1 moved to the bin", undo = {}), 8_000L))
    }

    @Test
    fun `one too many pushes the oldest out, one with Undo last of all`() {
        val cards = listOf(C("new", null), C("mid", null), C("bin", null, undo = true))
        assertEquals(listOf("mid"), MessageCards.pushedOut(cards, 2) { it.undo }.map { it.name })
        assertEquals(listOf("mid", "new"), MessageCards.pushedOut(cards, 1) { it.undo }.map { it.name })
        assertTrue(MessageCards.pushedOut(cards, 3) { it.undo }.isEmpty())
    }

    @Test
    fun `a message dropped is gone, and a burst keeps the newest`() {
        val m = MessageCards()
        val first = m.say("one")
        m.say("two")
        m.drop(first)
        assertEquals(listOf("two"), m.now.value.map { it.text })
        repeat(40) { m.say("n$it") }
        assertEquals("n39", m.now.value.last().text)
        assertTrue(m.now.value.size <= 12)
    }
}
