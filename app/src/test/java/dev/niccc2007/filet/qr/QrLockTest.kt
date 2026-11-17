package dev.niccc2007.filet.qr

import dev.niccc2007.filet.link.MessageLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A message locked with a passphrase. See [QrLock]. Few rounds here: the cost is not what is tested. */
class QrLockTest {

    private val rounds = 1_000

    @Test fun the_right_passphrase_opens_it() {
        val m = QrLock.lock("Meet at the north gate, 6pm.", "tide-lamp", rounds)
        assertEquals("Meet at the north gate, 6pm.", QrLock.unlock(m, "tide-lamp"))
    }

    @Test fun any_text_comes_back_whole() {
        val text = "Salamat po! 🎉\nLine two, with ; : , \" \\ and ñ"
        assertEquals(text, QrLock.unlock(QrLock.lock(text, "p", rounds), "p"))
    }

    @Test fun a_wrong_passphrase_opens_nothing() {
        val m = QrLock.lock("secret", "right", rounds)
        assertNull(QrLock.unlock(m, "wrong"))
        assertNull(QrLock.unlock(m, ""))
    }

    @Test fun a_damaged_code_opens_nothing_rather_than_nonsense() {
        val m = QrLock.lock("secret", "pass", rounds)
        val flipped = m.sealed.toCharArray().also { it[0] = if (it[0] == 'A') 'B' else 'A' }.concatToString()
        assertNull(QrLock.unlock(m.copy(sealed = flipped), "pass"))
        assertNull(QrLock.unlock(m.copy(sealed = "not base64 !"), "pass"))
        assertNull(QrLock.unlock(m.copy(rounds = rounds + 1), "pass"))
    }

    @Test fun a_code_asking_for_too_many_rounds_is_refused_not_attempted() {
        val m = QrLock.lock("secret", "pass", rounds)
        val started = System.nanoTime()
        assertNull(QrLock.unlock(m.copy(rounds = QrLock.MAX_ROUNDS + 1), "pass"))
        assertTrue("it tried", System.nanoTime() - started < 1_000_000_000L)
    }

    @Test fun the_same_message_locks_differently_each_time() {
        val a = QrLock.lock("same", "same", rounds)
        val b = QrLock.lock("same", "same", rounds)
        assertNotEquals(a.salt, b.salt)
        assertNotEquals(a.sealed, b.sealed)
    }

    @Test fun a_generated_passphrase_is_four_groups_without_lookalikes() {
        repeat(50) {
            val p = QrLock.passphrase()
            assertTrue(p, Regex("^[a-z2-9]{4}(-[a-z2-9]{4}){3}$").matches(p))
            assertTrue(p, p.none { it in "01oli" })
        }
        assertNotEquals(QrLock.passphrase(), QrLock.passphrase())
    }

    @Test fun a_locked_code_reads_back_as_a_locked_message() {
        val m = QrLock.lock("hello", "pw", rounds)
        val raw = m.link().web()
        val read = QrParse.parse(raw)
        assertTrue("$read", read is QrContent.Locked)
        assertEquals(m, (read as QrContent.Locked).message)
        assertEquals("hello", QrLock.unlock(read.message, "pw"))
    }

    @Test fun a_locked_link_missing_a_part_is_not_a_message() {
        val m = QrLock.lock("hello", "pw", rounds)
        assertNull(MessageLink.of(m.link().copy(fields = m.link().fields - "c")))
        assertNull(MessageLink.of(m.link().copy(fields = m.link().fields + ("r" to "0"))))
    }
}
