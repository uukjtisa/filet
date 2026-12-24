package dev.niccc2007.filet.elevated

import dev.niccc2007.filet.elevated.WifiPlan.Facts
import dev.niccc2007.filet.elevated.WifiPlan.Heard
import dev.niccc2007.filet.elevated.WifiPlan.Next
import dev.niccc2007.filet.elevated.WifiPlan.Why
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiPlanTest {
    /** A start nobody pressed, on a paired phone, on a Wi-Fi it knows. */
    private val again = Facts(asked = false)
    private val pressed = Facts(asked = true)
    private val look = Next.Look(WifiPlan.LOOK_MS)
    private val firstLook = Next.Look(WifiPlan.FIRST_LOOK_MS)
    private fun end(why: Why) = Next.End(why)

    @Test
    fun `each case on the way does what its row says`() {
        val rows = listOf(
            Triple("off: it goes on", again, Next.SwitchOn),
            Triple("on: it is looked for", again.copy(on = true, switches = 1), firstLook),
            Triple("adbd down with the unplug: off and on, five seconds in", again.copy(on = true, switches = 1, heard = Heard.SILENT, looks = 1), Next.SwitchAgain),
            Triple("then looked for again", again.copy(on = true, switches = 2, heard = Heard.SILENT, looks = 1), look),
            Triple("switched twice already: only looks", again.copy(on = true, switches = 2, heard = Heard.SILENT, looks = 2), look),
            Triple("not Filet's to switch off: only looks", again.copy(on = true, ours = false, heard = Heard.SILENT, looks = 1), look),
            Triple("announced but restarting: looked for again, not switched", again.copy(on = true, switches = 1, heard = Heard.NO_ANSWER, looks = 1), look),
            Triple("silent to the end", again.copy(on = true, switches = 2, heard = Heard.SILENT, looks = WifiPlan.LOOKS), end(Why.NOTHING_HEARD)),
            Triple("out of time", again.copy(on = true, switches = 1, heard = Heard.NO_ANSWER, looks = 1, spentMs = WifiPlan.LIMIT_MS), end(Why.NOTHING_HEARD)),

            Triple("no Wi-Fi, a hotspot, airplane mode", again.copy(wifi = false, hadWifi = false), end(Why.NO_WIFI)),
            Triple("the same for a press of Start", pressed.copy(wifi = false, hadWifi = false), end(Why.NO_WIFI)),
            Triple("the Wi-Fi went during the start", again.copy(wifi = false, on = true, switches = 1, looks = 1), end(Why.WIFI_LOST)),

            Triple("one refusal may be a restart", again.copy(on = true, switches = 1, heard = Heard.REFUSED, refusals = 1, looks = 1), look),
            Triple("two mean the key is gone", again.copy(on = true, switches = 1, heard = Heard.REFUSED, refusals = 2, looks = 2), end(Why.PAIR_AGAIN)),
            Triple("with no screen the PC pairs it", again.copy(screens = false, on = true, heard = Heard.REFUSED, refusals = 2, looks = 2), end(Why.PAIR_AGAIN_PC)),
            Triple("a press of Start may ask for a code then", pressed.copy(on = true, heard = Heard.REFUSED, refusals = 2, looks = 2), Next.AskCode),
            Triple("never paired, pressed: a code", pressed.copy(paired = false), Next.AskCode),
            Triple("never paired, by itself", again.copy(paired = false), end(Why.PAIR_AGAIN)),
            Triple("never paired, no screen, pressed", pressed.copy(paired = false, screens = false), end(Why.NOT_SET_UP)),

            Triple("a Wi-Fi never used, by itself: Android would ask on the screen", again.copy(knownWifi = false), end(Why.NEW_WIFI)),
            Triple("the same with it already on: nothing to ask", again.copy(knownWifi = false, on = true, ours = false), firstLook),
            Triple("nothing noted yet: it may try", again.copy(knownWifi = null), Next.SwitchOn),
            Triple("no screen, no question: a new Wi-Fi may be tried", again.copy(knownWifi = false, screens = false), Next.SwitchOn),
            Triple("a new Wi-Fi, pressed: long enough to tap Always allow", pressed.copy(knownWifi = false, on = true, switches = 1), Next.Look(WifiPlan.QUESTION_LOOK_MS)),
            Triple("not allowed in that time", pressed.copy(knownWifi = false, on = true, switches = 1, heard = Heard.SILENT, looks = 1), end(Why.ALLOW_HERE)),

            Triple("switched straight back: once more, adbd may have taken it down", again.copy(screens = false, heard = Heard.SWITCHED_BACK, switches = 1, looks = 1), Next.SwitchOn),
            Triple("switched back twice: this Wi-Fi isn't set up", again.copy(screens = false, heard = Heard.SWITCHED_BACK, switches = 2, looks = 2), end(Why.NOT_SET_UP)),
            Triple("switched back twice with a screen: Android's question", again.copy(heard = Heard.SWITCHED_BACK, switches = 2, looks = 2), end(Why.ALLOW_HERE)),
            Triple("Filet may not switch it", again.copy(mayToggle = false), end(Why.TURN_ON)),
        )
        for ((what, facts, next) in rows) assertEquals(what, next, WifiPlan.next(facts))
    }

    @Test
    fun `a start nobody pressed never asks for anything, nor does a phone without the screens`() {
        for (f in everything()) {
            val next = WifiPlan.next(f)
            if (!f.asked || !f.screens) {
                assertNotEquals("$f", Next.AskCode, next)
                assertNotEquals("$f", Next.Look(WifiPlan.QUESTION_LOOK_MS), next)
            }
        }
    }

    @Test
    fun `every start ends in its time, whatever the phone does`() {
        val answers = listOf(Heard.SILENT, Heard.NO_ANSWER, Heard.REFUSED, Heard.SWITCHED_BACK)
        // Every order of answers, five looks long: more than a start may make.
        fun run(f: Facts, left: Int): Unit = when (val next = WifiPlan.next(f)) {
            is Next.End, Next.AskCode -> Unit
            Next.SwitchOn, Next.SwitchAgain -> run(f.copy(on = true, ours = true, switches = f.switches + 1, spentMs = f.spentMs + 1_100), left)
            is Next.Look -> {
                assertTrue("looks for ever: $f", left > 0)
                for (a in answers) run(
                    f.copy(
                        heard = a, looks = f.looks + 1, on = a != Heard.SWITCHED_BACK,
                        refusals = if (a == Heard.REFUSED) f.refusals + 1 else 0,
                        // The longest a look and the connection after it can take.
                        spentMs = f.spentMs + next.ms + if (a == Heard.SILENT) 0 else 12_600,
                    ),
                    left - 1,
                )
            }
        }
        for (asked in listOf(true, false)) for (screens in listOf(true, false)) for (known in listOf(true, false, null)) {
            run(Facts(asked = asked, screens = screens, knownWifi = known), WifiPlan.LOOKS + 1)
        }
        // A last look may begin just before the limit; with the service's answer it still fits.
        assertTrue(WifiPlan.LIMIT_MS + WifiPlan.LOOK_MS + 12_600 < WifiPlan.START_LIMIT_MS)
    }

    @Test
    fun `a Wi-Fi coming back starts it again only when that was what it lacked`() {
        assertTrue(WifiPlan.startsOnWifi(turnedOn = true, waiting = true, running = false, starting = false, same = false))
        assertFalse("stopped by hand", WifiPlan.startsOnWifi(turnedOn = false, waiting = true, running = false, starting = false, same = false))
        assertFalse("nothing waits", WifiPlan.startsOnWifi(turnedOn = true, waiting = false, running = false, starting = false, same = false))
        assertFalse("the PC was quicker", WifiPlan.startsOnWifi(turnedOn = true, waiting = true, running = true, starting = false, same = false))
        assertFalse("already on it", WifiPlan.startsOnWifi(turnedOn = true, waiting = true, running = false, starting = true, same = false))
        assertFalse("the connection it just failed on", WifiPlan.startsOnWifi(turnedOn = true, waiting = true, running = false, starting = false, same = true))
        // A pairing that is gone isn't helped by any Wi-Fi.
        assertEquals(listOf(Why.OLD_ANDROID, Why.TURN_ON, Why.PAIR_AGAIN, Why.PAIR_AGAIN_PC), Why.entries.filter { !it.onWifi })
    }

    @Test
    fun `an ended start says why and what happens next`() {
        assertEquals("Not on Wi-Fi. It starts again by itself once you're on Wi-Fi.", ElevatedWords.note(Why.NO_WIFI.words, waiting = true))
        assertEquals("It needs pairing again. Pair it once more in Set up.", ElevatedWords.note(Why.PAIR_AGAIN.words, waiting = false))
        assertEquals("It needs pairing again. Plug into your PC to start it again.", ElevatedWords.note(Why.PAIR_AGAIN_PC.words, waiting = false))
        assertEquals("New Wi-Fi. Press Start once on this Wi-Fi.", ElevatedWords.note(Why.NEW_WIFI.words, waiting = false))
        assertEquals("Plug into your PC to start it again.", ElevatedWords.note(Why.OLD_ANDROID.words, waiting = false))
        assertEquals("Stopped · starts again on Wi-Fi", ElevatedWords.state(Elevated.State.Stopped(atRestart = false, waiting = true)))
        assertEquals("Stopped · plug into your PC", ElevatedWords.state(Elevated.State.Stopped(atRestart = false)))
        // The row and the notification give the same way back, whatever stopped it.
        for (why in Why.entries) {
            val row = ElevatedWords.state(Elevated.State.Stopped(atRestart = false, why = why))!!
            val note = ElevatedWords.note(why.words, waiting = false)
            assertEquals("$why: $row / $note", "PC" in row, "PC" in note)
            if (why != Why.TURN_ON) assertEquals("$why: $row / $note", "Start" in row, "Start" in note)
        }
    }

    @Test
    fun `a Wi-Fi is told by its router and range, and the last twenty are kept`() {
        val home = WifiNow.markOf("192.168.1.1", "192.168.1.1", 24, null)!!
        assertEquals(home, WifiNow.markOf("192.168.1.1", "192.168.1.1", 24, null))
        assertNotEquals(home, WifiNow.markOf("192.168.1.1", "192.168.1.1", 24, "cafe.lan"))
        assertNotEquals(home, WifiNow.markOf("192.168.0.1", "192.168.0.1", 24, null))
        assertNull("no address yet", WifiNow.markOf(null, null, null, null))
        assertFalse("the address itself isn't kept", "192" in home)

        assertNull("nothing noted yet", WifiNow.known(null, home))
        assertNull("this one can't be told", WifiNow.known(home, null))
        assertEquals(true, WifiNow.known(WifiNow.remember(null, home), home))
        assertEquals(false, WifiNow.known("other", home))
        var seen: String? = null
        for (i in 1..30) seen = WifiNow.remember(seen, "w$i")
        assertEquals(20, seen!!.split(',').size)
        assertEquals("w30", seen.substringBefore(','))
        assertEquals("used again: to the front, once", 20, WifiNow.remember(seen, "w15").split(',').toSet().size)
    }

    private fun everything(): Sequence<Facts> = sequence {
        val yes = listOf(true, false)
        for (asked in yes) for (wifi in yes) for (known in listOf(true, false, null)) for (screens in yes) for (paired in yes)
            for (may in yes) for (on in yes) for (ours in yes) for (heard in Heard.entries) for (looks in 0..4) for (switches in 0..2)
                for (refusals in 0..2) for (spent in listOf(0L, WifiPlan.LIMIT_MS))
                    yield(Facts(asked, wifi, true, known, screens, paired, may, on, ours, heard, looks, switches, refusals, spent))
    }
}
