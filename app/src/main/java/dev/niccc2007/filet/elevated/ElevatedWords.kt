package dev.niccc2007.filet.elevated

import dev.niccc2007.filet.vfs.elevated.ElevatedStart

/** The Settings row's words for each state (mock P2, and the start-again cue's P4), pure so the test reads them. */
object ElevatedWords {
    enum class Button { SET_UP, START, STOP, WATCH, CANCEL }

    /** What to do when it stopped and Filet can't start it again by itself. */
    const val PLUG_IN = "Plug into your PC to start it again"

    /** The same in the Settings row, after "Stopped". */
    const val PLUG_ROW = "plug into your PC"

    /** When only a Wi-Fi is missing: nothing to do. */
    const val ON_WIFI = "It starts again by itself once you're on Wi-Fi"

    /** A failed start's note: why in a few words, then what happens next or what to do. */
    fun note(why: String, waiting: Boolean): String {
        val said = short(why)
        val way = if (waiting) ON_WIFI else WifiPlan.Why.of(why)?.way ?: PLUG_IN
        return if (said == way) "$way." else "$said. $way."
    }

    /** The one short state under the name, or none while it is simply off. */
    fun state(s: Elevated.State): String? = when (s) {
        Elevated.State.Off -> null
        is Elevated.State.Starting -> if (s.again) "Starting again " + over(s.route) + "…" else "Starting…"
        is Elevated.State.On -> "On · " + when (s.source) {
            ElevatedStart.Source.USB -> "Filet Desktop"
            ElevatedStart.Source.WIRELESS -> "Wireless debugging"
            ElevatedStart.Source.ROOT -> "root"
        }
        is Elevated.State.Stopped -> when {
            s.waiting -> "Stopped · starts again on Wi-Fi"
            s.atRestart -> "Stopped at restart"
            else -> "Stopped · " + (s.why?.row ?: PLUG_ROW)
        }
    }

    /** Its one button: Set up while never on, Start once stopped, Stop while on, Cancel while starting again. */
    fun button(s: Elevated.State): Button = when (s) {
        Elevated.State.Off -> Button.SET_UP
        is Elevated.State.Starting -> if (s.again && s.route == Elevated.Route.WIRELESS) Button.CANCEL else Button.WATCH
        is Elevated.State.On -> Button.STOP
        is Elevated.State.Stopped -> Button.START
    }

    /** "over Wi-Fi", "with root": how a start again goes, for the row, the folder and the notification. */
    fun over(route: Elevated.Route): String = when (route) {
        Elevated.Route.ROOT -> "with root"
        Elevated.Route.WIRELESS -> "over Wi-Fi"
        Elevated.Route.DESKTOP -> "from your PC"
    }

    /** The step shown the moment a gone service is seen, before the start's own first step. */
    const val FIRST_STEP = "Starting"

    /**
     * The Activity line's detail when Filet starts it again by itself.
     *
     * Bug identified here: it read "It stopped (stopped); starting it again", the code's own word
     * for the cause in brackets. It says what took it down, when that was an unplug, and how.
     */
    fun again(route: Elevated.Route, afterUnplug: Boolean): String =
        (if (afterUnplug) "USB was unplugged; starting it again " else "Starting it again ") + over(route)

    /** A start's failure in a few words, for the folder's note and the notification. */
    fun short(why: String): String = WifiPlan.Why.of(why)?.short ?: when {
        // new wifi, who dis
        why.startsWith("This Wi-Fi isn't set up") -> "Wi-Fi isn't set up on this network"
        why.startsWith("Join a Wi-Fi network") -> "Not on Wi-Fi"
        why.startsWith("Root was not given") -> "Root was not given"
        why.startsWith("Android asks once") -> "Android asks to allow this Wi-Fi"
        why.startsWith("Wireless debugging needs Android 11") -> PLUG_IN
        else -> "It couldn't start over Wi-Fi"
    }
}
