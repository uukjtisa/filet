package dev.niccc2007.filet.jobs

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

/**
 * Every short message Filet shows, with or without Undo, on its way to the cards ([CardStack]).
 *
 * Bug identified here: messages had a bar of their own at the foot of the screen, where the thumb
 * works, so "3 moved to the bin" sat over the rows being tapped for as long as its Undo lasted. A
 * job then spoke twice, once on its card as it started and once on the bar as it ended. Now there is
 * one place, and a job's card becomes its message.
 */
class MessageCards {

    /**
     * One message. [kind] is the job it ends, so it can take that job's card over; [undo] makes it a
     * card with the button.
     */
    class Message(
        val id: Long,
        val text: String,
        val detail: String? = null,
        val kind: JobKind? = null,
        val undo: (() -> Unit)? = null,
        val gone: () -> Unit = {},
    )

    private val ids = AtomicLong()
    private val _waiting = MutableStateFlow<List<Message>>(emptyList())

    /** The messages not taken off yet, oldest first. */
    val now: StateFlow<List<Message>> = _waiting.asStateFlow()

    fun say(text: String, kind: JobKind? = null, detail: String? = null, undo: (() -> Unit)? = null, gone: () -> Unit = {}): Message {
        val m = Message(ids.incrementAndGet(), text, detail, kind, undo, gone)
        _waiting.update { (it + m).takeLast(KEEP) }
        return m
    }

    /** Off the screen: its time is up, it was closed, or what raised it is gone. */
    fun drop(m: Message) = _waiting.update { all -> all.filterNot { it.id == m.id } }

    companion object {
        /** More than any stack shows; a burst past it loses its oldest. */
        private const val KEEP = 12

        /** Undo stays at least this long: long enough to read it and reach the button. */
        const val UNDO_MS = 5_000L

        /** A message past this many letters is two lines or more, and stays as long as an Undo. */
        private const val LONG = 60

        /** How long [m]'s card stays, over the chosen [lifeMs]. */
        fun lifeOf(m: Message, lifeMs: Long): Long =
            if (m.undo != null || m.text.length + (m.detail?.length ?: 0) > LONG) maxOf(UNDO_MS, lifeMs) else lifeMs

        /**
         * Which card [kind]'s message takes over, newest card first in [cards]: that kind's newest
         * card still on its job, one whose job has ended before one that runs. Null for a message of
         * its own. Two copies at once, one ending, leave the other's card alone.
         */
        fun <C> takes(kind: JobKind?, cards: List<C>, kindOf: (C) -> JobKind?, running: (C) -> Boolean): C? {
            // same news twice. update the first one
            val same = if (kind == null) return null else cards.filter { kindOf(it) == kind }
            return same.firstOrNull { !running(it) } ?: same.singleOrNull()
        }

        /** The cards past [most], newest first in [cards]: the oldest go, one with Undo last of all. */
        fun <C> pushedOut(cards: List<C>, most: Int, undo: (C) -> Boolean): List<C> {
            val over = cards.size - most
            if (over <= 0) return emptyList()
            // too many cards. oldest one walks the plank
            val oldest = cards.asReversed()
            return (oldest.filterNot(undo) + oldest.filter(undo)).take(over)
        }
    }
}
