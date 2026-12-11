package dev.niccc2007.filet.nearby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The receiving phone's side: closing an ask without answering, and sends left waiting by a restart. */
class PushDismissTest {

    private fun offer(from: String, key: String, files: Int = 1) = PushOffer(
        from, "Phone $from", "http://192.168.1.$from:8320", key,
        List(files) { PushFile("f$it.jpg", 10, false) }, at = 0, paired = false,
    )

    @Test fun `closing a waiting ask any way declines it`() {
        val o = offer("4", "k1")
        assertEquals(Dismiss.DECLINE, PushRules.dismiss(listOf(o), o.id, choosing = null))
        assertEquals(Dismiss.DECLINE, PushRules.dismiss(listOf(o, offer("5", "k2")), o.id, choosing = "5|k2"))
    }

    @Test fun `the dialog opened from a card's Choose goes back to the card`() {
        val o = offer("4", "k1")
        assertEquals(Dismiss.BACK_TO_CARD, PushRules.dismiss(listOf(o), o.id, choosing = o.id))
    }

    @Test fun `a send already answered or withdrawn closes nothing`() {
        assertEquals(Dismiss.NOTHING, PushRules.dismiss(listOf(offer("5", "k2")), "4|k1", choosing = null))
        assertEquals(Dismiss.NOTHING, PushRules.dismiss(emptyList(), "4|k1", choosing = "4|k1"))
    }

    @Test fun `a waiting push ends by itself after ten minutes or when its sender goes`() {
        assertNull(PushRules.ended(at = 0, now = PushRules.STALE_MS, misses = 0))
        assertEquals(OfferEnd.EXPIRED, PushRules.ended(at = 0, now = PushRules.STALE_MS + 1, misses = 0))
        assertEquals(OfferEnd.GONE, PushRules.ended(at = 0, now = 0, misses = PushRules.MISSES))
    }

    @Test fun `every ending but the sender's own is told back`() {
        for (e in OfferEnd.entries) assertEquals(e != OfferEnd.WITHDRAWN, e.told)
    }

    @Test fun `sends left waiting are written down and read back at the next start`() {
        val list = listOf(offer("4", "k1", files = 3), offer("5", "k2"))
        val back = PushRules.leftWaiting(PushRules.remembered(list))
        assertEquals(listOf(Triple("http://192.168.1.4:8320", "k1", 3), Triple("http://192.168.1.5:8320", "k2", 1)), back)
    }

    @Test fun `an empty list writes nothing and a damaged file reads as none`() {
        assertNull(PushRules.remembered(emptyList()))
        assertEquals(emptyList<Triple<String, String, Int>>(), PushRules.leftWaiting(null))
        assertEquals(emptyList<Triple<String, String, Int>>(), PushRules.leftWaiting("not json"))
        assertEquals(
            listOf(Triple("http://a:1", "k", 2)),
            PushRules.leftWaiting("""[{"base":"ftp://x","key":"k","of":1},{"base":"http://a:1","key":"","of":1},{"base":"http://a:1","key":"k","of":2}]"""),
        )
    }
}
