package dev.niccc2007.filet.elevated

import dev.niccc2007.filet.vfs.elevated.ElevatedStart

/** The Settings row's words for each state (mock P2), pure so the test reads them. */
object ElevatedWords {
    enum class Button { SET_UP, START, STOP, WATCH }

    /** The one short state under the name, or none while it is simply off. */
    fun state(s: Elevated.State): String? = when (s) {
        Elevated.State.Off -> null
        is Elevated.State.Starting -> "Starting…"
        is Elevated.State.On -> "On · " + when (s.source) {
            ElevatedStart.Source.USB -> "Filet Desktop"
            ElevatedStart.Source.WIRELESS -> "Wireless debugging"
            ElevatedStart.Source.ROOT -> "root"
        }
        is Elevated.State.Stopped -> if (s.atRestart) "Stopped at restart" else "Stopped"
    }

    /** Its one button: Set up while never on, Start once stopped, Stop while on. */
    fun button(s: Elevated.State): Button = when (s) {
        Elevated.State.Off -> Button.SET_UP
        is Elevated.State.Starting -> Button.WATCH
        is Elevated.State.On -> Button.STOP
        is Elevated.State.Stopped -> Button.START
    }
}
