package dev.niccc2007.filet.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.desktop.usb.PluggedController
import dev.niccc2007.filet.desktop.usb.PluggedController.State

/**
 * "Plugged in" (mock P1): heads the phones' column while a phone is on USB, and is gone otherwise.
 * One card per phone, built as the network's cards are: who it is, its state, its one action, ⋯.
 */
@Composable
fun PluggedSection(ctl: PluggedController) {
    val phones by ctl.phones.collectAsState()
    if (phones.isEmpty()) return
    SectionHead("PLUGGED IN")
    for (p in phones) key(p.id) { PluggedTile(p, ctl) }
    Spacer(Modifier.size(6.dp))
}

@Composable
private fun PluggedTile(p: PluggedController.Phone, ctl: PluggedController) {
    val menu = rememberMenu()
    val adbReachable = p.state !in setOf(State.DEBUG_OFF, State.NO_DRIVER, State.ALLOW)
    val entries = buildList {
        if (adbReachable) {
            add(MenuEntry.Item((if (p.auto) "✓ " else "") + "Start by itself when plugged in") { ctl.setAuto(p.id, !p.auto) })
            add(MenuEntry.Sep)
        }
        add(MenuEntry.Item("Help") { browse("https://uukjtisa.github.io/filet/pc") })
    }
    Box(Modifier.fillMaxWidth().rightClickMenu(menu)) {
        Panel(border = if (p.state == State.NO_DRIVER) Ink.warnEdge else Ink.line) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier.size(40.dp).background(Ink.tile, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) { Txt(if (p.state == State.NO_DRIVER) "⚠" else "USB", 11, if (p.state == State.NO_DRIVER) Ink.warn else Ink.accent, bold = true) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Txt(p.name, 15, bold = true, oneLine = true)
                    Txt(
                        when (p.state) {
                            State.DEBUG_OFF -> "Plugged in for files only"
                            State.NO_DRIVER -> "Windows has no driver for it, so Filet can't reach it."
                            State.ALLOW -> listOfNotNull(p.model.ifBlank { null }, "USB").joinToString(" · ")
                            else -> p.line
                        },
                        12.5, Ink.muted, oneLine = true,
                    )
                }
                when (p.state) {
                    State.OFF -> Pill("Elevated access off", PillKind.IDLE)
                    State.STARTING -> Pill("Starting…", PillKind.IDLE)
                    State.ON -> Pill("Elevated access on", PillKind.ON)
                    State.ALLOW -> Pill("Allow on the phone", PillKind.WARN)
                    State.DEBUG_OFF -> Pill("USB debugging is off", PillKind.WARN)
                    State.NO_FILET -> Pill("Filet isn't on this phone", PillKind.WARN)
                    State.OLD -> Pill("Update Filet first", PillKind.WARN)
                    State.NO_DRIVER -> Pill("No USB debugging driver", PillKind.WARN)
                    State.FAILED -> Pill("Didn't start", PillKind.WARN)
                }
            }
            Column(Modifier.padding(start = 52.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (p.state) {
                    State.ON -> Txt(
                        (p.since?.let { "On since $it. " } ?: "") + "It keeps running when you unplug, until the phone restarts or you stop it.",
                        12.5, Ink.muted,
                    )
                    State.ALLOW -> Txt("The phone is asking whether to trust this PC. Tap Allow on it.", 12.5, Ink.muted)
                    State.DEBUG_OFF -> Txt("On the phone, open Filet: Settings › Permissions › Elevated access › Set up. It walks you through it.", 12.5, Ink.muted)
                    State.NO_FILET -> Txt("Install Filet on it, then plug it in again.", 12.5, Ink.muted)
                    State.OLD -> Txt((p.note?.let { "Filet $it" } ?: "The Filet") + " on this phone has no elevated access yet.", 12.5, Ink.muted)
                    State.NO_DRIVER -> Txt("Install ${p.name.removeSuffix(" phone")}'s USB driver, then plug the phone in again.", 12.5, Ink.muted)
                    State.FAILED -> p.note?.let { Txt(it, 12.5, Ink.warn) }
                    else -> Unit
                }
                // A phone Filet Desktop can't talk to yet has nothing to start, so no actions and no ⋯;
                // a missing driver has its one way out.
                if (p.state != State.ALLOW && p.state != State.DEBUG_OFF) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        when (p.state) {
                            State.OFF, State.FAILED -> Btn("Start elevated access", primary = true) { ctl.start(p.id) }
                            State.STARTING -> Btn("Starting…", enabled = false) {}
                            State.ON -> Btn("Stop") { ctl.stop(p.id) }
                            State.NO_FILET, State.OLD -> Btn("Get Filet", primary = true) { browse("https://github.com/uukjtisa/filet/releases/latest") }
                            State.NO_DRIVER -> Btn("How to fix", primary = true) { browse("https://developer.android.com/studio/run/oem-usb") }
                            else -> Unit
                        }
                        Spacer(Modifier.weight(1f))
                        if (adbReachable) MoreButton(menu, entries)
                    }
                }
            }
        }
        PointerMenu(menu, entries)
    }
}

private fun browse(url: String) {
    Thread { runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) } }.apply { isDaemon = true }.start()
}
