package dev.niccc2007.filet.locker

import kotlin.math.ln
import kotlin.math.pow

/**
 * How long a password would hold against guessing, in words, for the meter beside a password
 * field. It never blocks a password: the only rule enforced is the six-character minimum.
 *
 * The estimate is deliberately plain - the characters it draws from, its length, and a heavy
 * discount for the patterns guessers try first (one character repeated, a run like `123456` or
 * `abcdef`, a word followed by digits) - because the meter's job is to tell `password1` from a
 * sentence, not to price a password to the hour.
 *
 * Decision: the time is quoted for a PC with one strong graphics card working on a copy of the
 * Locker, about 20,000 guesses a second at 600,000 PBKDF2 rounds. That is the one attack the
 * password alone stands against: on the phone itself the waits and the secure chip set the pace.
 */
object LockerStrength {
    enum class Level { WEAK, FAIR, GOOD, STRONG }

    data class Estimate(val bits: Double, val level: Level, val pcTime: String)

    /** Guesses a second against a copy, on a PC. See the class comment. */
    const val PC_RATE = 20_000.0

    fun estimate(password: CharArray): Estimate {
        val bits = bits(password)
        val seconds = 2.0.pow(bits - 1) / PC_RATE
        val level = when {
            seconds < 3600.0 * 24 -> Level.WEAK
            seconds < 3600.0 * 24 * 365 -> Level.FAIR
            seconds < 3600.0 * 24 * 365 * 1000 -> Level.GOOD
            else -> Level.STRONG
        }
        return Estimate(bits, level, duration(seconds))
    }

    fun bits(password: CharArray): Double {
        if (password.isEmpty()) return 0.0
        var pool = 0
        if (password.any { it in 'a'..'z' }) pool += 26
        if (password.any { it in 'A'..'Z' }) pool += 26
        if (password.any { it in '0'..'9' }) pool += 10
        if (password.any { !it.isLetterOrDigit() && it != ' ' }) pool += 33
        if (password.any { it == ' ' }) pool += 1
        // you used an emoji. bonus points
        if (password.any { it.code > 127 }) pool += 100
        // Each character after the first that only repeats or continues the one before adds a
        // fraction of a character's worth.
        var effective = 1.0
        for (i in 1 until password.size) {
            val step = password[i].code - password[i - 1].code
            effective += if (step == 0 || step == 1 || step == -1) 0.25 else 1.0
        }
        // entropy. the only math i trust
        val bits = effective * ln(pool.coerceAtLeast(2).toDouble()) / ln(2.0)
        // A word then digits ("summer2024") is priced as a guesser prices it: one word from a list
        // of about 100,000 (17 bits), a bit for a capital, and the digits.
        val trailing = password.reversed().takeWhile { it.isDigit() }.size
        val word = password.size - trailing
        if (trailing > 0 && word >= 3 && password.take(word).all { it.isLetter() }) {
            return minOf(bits, 17.0 + 1.0 + trailing * ln(10.0) / ln(2.0))
        }
        return bits
    }

    /** "under a second", "about 3 days", "longer than a lifetime". */
    fun duration(seconds: Double): String {
        fun about(n: Double, unit: String): String {
            val r = n.toLong().coerceAtLeast(1)
            return "about $r $unit${if (r == 1L) "" else "s"}"
        }
        return when {
            seconds < 1 -> "under a second"
            seconds < 60 -> about(seconds, "second")
            seconds < 3600 -> about(seconds / 60, "minute")
            seconds < 86_400 -> about(seconds / 3600, "hour")
            seconds < 86_400 * 365.0 -> about(seconds / 86_400, "day")
            seconds < 86_400 * 365.0 * 100 -> about(seconds / (86_400 * 365.0), "year")
            else -> "longer than a lifetime"
        }
    }
}
