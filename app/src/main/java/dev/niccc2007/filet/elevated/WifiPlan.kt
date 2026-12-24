package dev.niccc2007.filet.elevated

/**
 * What a start over Wi-Fi does next, from what is known so far. Pure, so every case is a row in
 * a table test instead of a branch met once on somebody's phone.
 *
 * Bug identified here: the start looked for the phone's own adb once, for eight seconds, and took
 * any miss for "not paired". An unplug restarts adbd, so the one look often came too early, and
 * the start then asked for a pairing code: on a phone already paired, for a start nobody pressed,
 * even on a phone with no screen to read a code from. It waited five minutes for that code, which
 * presented as a start that never finished.
 *
 * The rules that keep it from happening again:
 * - only a press of Start may ask for a code or let Android ask a question ([Facts.asked]);
 * - a miss is looked for again, and only a refusal seen twice means the pairing is gone;
 * - every start ends by [LIMIT_MS], in one of [Why]'s words, and each says whether a Wi-Fi that
 *   comes back is worth another go ([Why.onWifi]).
 */
object WifiPlan {
    /** What the last look at the phone's own adb came to. */
    enum class Heard {
        NOT_YET,
        /** Nothing announced itself in the time given. */
        SILENT,
        /** Announced, but no connection, or no service, came of it: adbd is restarting or slow. */
        NO_ANSWER,
        /** adb turned Filet's key away. */
        REFUSED,
        /** Android switched Wireless debugging off again: it doesn't run on this Wi-Fi yet. */
        SWITCHED_BACK,
    }

    data class Facts(
        /** Somebody pressed Start. False when Filet starts it again by itself. */
        val asked: Boolean,
        /** On a Wi-Fi. A hotspot of the phone's own, mobile data and airplane mode are all "no". */
        val wifi: Boolean = true,
        /** The Wi-Fi was there when this start began. */
        val hadWifi: Boolean = true,
        /** It has started on this Wi-Fi before; null while no Wi-Fi has been noted at all. */
        val knownWifi: Boolean? = true,
        /** The phone has a Wireless debugging screen: codes to read, and Android's question about a new Wi-Fi. */
        val screens: Boolean = true,
        val paired: Boolean = true,
        /** Filet may switch Wireless debugging. */
        val mayToggle: Boolean = true,
        /** Wireless debugging is on now. */
        val on: Boolean = false,
        /** Filet switched it on, or keeps it on for this phone, so it may switch it off and on again. */
        val ours: Boolean = true,
        val heard: Heard = Heard.NOT_YET,
        /** Looks finished on this Wi-Fi. */
        val looks: Int = 0,
        /** Times Filet switched it on for this Wi-Fi. */
        val switches: Int = 0,
        /** Refusals of the key, one after another. */
        val refusals: Int = 0,
        val spentMs: Long = 0,
    )

    sealed interface Next {
        data object SwitchOn : Next
        /** Off, a moment, on: for an adbd that came back from a restart without its Wi-Fi half. */
        data object SwitchAgain : Next
        data class Look(val ms: Long) : Next
        data object AskCode : Next
        data class End(val why: Why) : Next
    }

    /**
     * Why a start over Wi-Fi ended without the service: [words] for Set up and the Activity line,
     * [short] for the folder's note and the notification, [way] back when no Wi-Fi will help, and [row]
     * the same way in the Settings row's few words.
     */
    enum class Why(val words: String, val short: String, val onWifi: Boolean, val way: String = ElevatedWords.PLUG_IN, val row: String = ElevatedWords.PLUG_ROW) {
        OLD_ANDROID("Wireless debugging needs Android 11 or later.", ElevatedWords.PLUG_IN, onWifi = false),
        NO_WIFI("Join a Wi-Fi network first. Android runs Wireless debugging only on Wi-Fi, not on mobile data or the phone's own hotspot.", "Not on Wi-Fi", onWifi = true),
        WIFI_LOST("The Wi-Fi went away while it was starting.", "The Wi-Fi went away", onWifi = true),
        /** Only for a start nobody pressed: switching it on here would put Android's question on the screen. */
        NEW_WIFI("Android asks before Wireless debugging runs on a new Wi-Fi. Press Start once on this one.", "New Wi-Fi", onWifi = true, way = "Press Start once on this Wi-Fi", row = "press Start on this Wi-Fi"),
        ALLOW_HERE("Android asks once for each new Wi-Fi before Wireless debugging runs on it. Tap Always allow, then press Start.", "Android asks to allow this Wi-Fi", onWifi = true, way = "Press Start and tap Always allow", row = "press Start and allow this Wi-Fi"),
        NOT_SET_UP("This Wi-Fi isn't set up yet: start it from Filet Desktop once while on it.", "Wi-Fi isn't set up on this network", onWifi = true),
        TURN_ON("Turn on Wireless debugging in Developer options, then press Start.", "Wireless debugging is off", onWifi = false, way = "Turn it on in Developer options, then press Start", row = "turn on Wireless debugging"),
        PAIR_AGAIN("The phone no longer knows Filet's pairing. Pair it once more in Set up.", "It needs pairing again", onWifi = false, way = "Pair it once more in Set up", row = "pair it again in Set up"),
        PAIR_AGAIN_PC("The phone no longer knows Filet's pairing. Start it from Filet Desktop once to pair again.", "It needs pairing again", onWifi = false),
        NOTHING_HEARD("Wireless debugging didn't answer on this Wi-Fi.", "It couldn't start over Wi-Fi", onWifi = true, way = "Press Start to try again", row = "press Start to try again"),
        ;

        companion object {
            fun of(words: String?): Why? = entries.firstOrNull { it.words == words }
        }
    }

    fun next(f: Facts): Next {
        if (!f.wifi) return Next.End(if (f.hadWifi) Why.WIFI_LOST else Why.NO_WIFI)
        // A phone with no screen has no code to type and no question to answer, whoever started it.
        val mayAsk = f.asked && f.screens
        if (!f.paired) return if (mayAsk) Next.AskCode else Next.End(if (f.screens) Why.PAIR_AGAIN else Why.NOT_SET_UP)
        if (f.refusals >= REFUSALS) return if (mayAsk) Next.AskCode else Next.End(if (f.screens) Why.PAIR_AGAIN else Why.PAIR_AGAIN_PC)
        if (!f.asked && f.screens && f.knownWifi == false && !f.on) return Next.End(Why.NEW_WIFI)
        if (f.spentMs >= LIMIT_MS) return Next.End(gaveUp(f))
        if (!f.on) {
            if (!f.mayToggle) return Next.End(Why.TURN_ON)
            // Twice, since an adbd on its way down can take the first one with it.
            return if (f.switches < 2) Next.SwitchOn else Next.End(gaveUp(f))
        }
        // Android's question about a new Wi-Fi is on the screen: one long look, never off and on under it.
        if (mayAsk && f.knownWifi != true && f.ours) {
            return if (f.looks == 0) Next.Look(QUESTION_LOOK_MS) else if (f.looks < 2 && f.heard != Heard.SILENT) Next.Look(LOOK_MS) else Next.End(gaveUp(f))
        }
        return when {
            f.looks >= LOOKS -> Next.End(gaveUp(f))
            f.looks == 1 && f.heard == Heard.SILENT && f.ours && f.mayToggle && f.switches < 2 -> Next.SwitchAgain
            else -> Next.Look(if (f.looks == 0) FIRST_LOOK_MS else LOOK_MS)
        }
    }

    /** What a start that ran out of tries says. */
    private fun gaveUp(f: Facts): Why = when {
        f.heard == Heard.SWITCHED_BACK || !f.on -> if (f.screens) Why.ALLOW_HERE else Why.NOT_SET_UP
        f.heard == Heard.SILENT && f.asked && f.screens && f.knownWifi != true && f.ours -> Why.ALLOW_HERE
        else -> Why.NOTHING_HEARD
    }

    /** The search ends by this, whatever is still wrong; the whole start by [START_LIMIT_MS]. */
    const val LIMIT_MS = 45_000L

    /** A start nobody pressed is over by now: the search, the service answering, and the look after Wireless debugging goes off. */
    const val START_LIMIT_MS = 70_000L

    /** It usually answers within three seconds; one that hasn't by now is switched off and on. */
    const val FIRST_LOOK_MS = 5_000L
    const val LOOK_MS = 7_000L
    const val QUESTION_LOOK_MS = 25_000L
    const val LOOKS = 4
    const val REFUSALS = 2

    /**
     * Whether a Wi-Fi that turned up starts it again. [waiting] is set by an end that a Wi-Fi can
     * help ([Why.onWifi]); [same] is the very connection the last start failed on, which would only
     * fail the same way, since joining again makes a new one.
     */
    fun startsOnWifi(turnedOn: Boolean, waiting: Boolean, running: Boolean, starting: Boolean, same: Boolean): Boolean =
        turnedOn && waiting && !running && !starting && !same
}
