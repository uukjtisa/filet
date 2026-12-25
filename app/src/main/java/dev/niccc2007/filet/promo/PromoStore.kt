package dev.niccc2007.filet.promo

import dev.niccc2007.filet.data.Prefs

/**
 * What the card remembers about itself on this phone, and nothing about the phone's owner.
 *
 * These keys describe this install's own history, so another phone starts its own: they are
 * left out of a settings backup (`ConfigKeys.EXCLUDED`).
 */
class PromoStore(private val prefs: Prefs) {
    /** When the app was first used with the card in it; 0 until then. */
    val since: Long get() = prefs.getLong(SINCE, 0L)

    /** Not before this time, after a card was left; 0 when none was. */
    val next: Long get() = prefs.getLong(NEXT, 0L)

    val never: Boolean get() = prefs.getBool(NEVER, false)

    /** Peek's See button was tapped: a phone can't tell whether a PC has it, so this is all there is to know. */
    val peekSeen: Boolean get() = prefs.getBool(PEEK_SEEN, false)

    /**
     * Starts the three days, once. Also puts right a wait written while the clock was ahead: see
     * [PromoTimes.repairedNext].
     */
    fun begin(now: Long) {
        val was = since
        if (was <= 0L) prefs.putLong(SINCE, now)
        else if (PromoTimes.repairedSince(was, now) != was) prefs.putLong(SINCE, now)
        val wait = next
        if (PromoTimes.repairedNext(wait, now) != wait) prefs.putLong(NEXT, PromoTimes.repairedNext(wait, now))
    }

    fun left(how: Leave, now: Long) {
        PromoTimes.nextAfter(how, now)?.let { prefs.putLong(NEXT, it) } ?: prefs.putBool(NEVER, true)
    }

    fun sawSee(p: Product) {
        if (p == Product.PEEK) prefs.putBool(PEEK_SEEN, true)
    }

    companion object {
        const val SINCE = "promo.since"
        const val NEXT = "promo.next"
        const val NEVER = "promo.never"
        const val PEEK_SEEN = "promo.peekSeen"
    }
}
