package dev.niccc2007.filet.desktop.core

import dev.niccc2007.filet.desktop.ui.TrayWords

/** What the tray menu says, apart from how it is drawn ([TrayMenu]), so every state of it is tested. */
internal object TrayItems {

    enum class Section { FOLDERS, CONNECT, QUICK, QUIT }

    enum class Icon { OPEN, STOP, PLAY, FOLDER, DRIVE, PHONE, GEAR, COPY, POWER, NONE }

    data class Folder(val path: String, val name: String, val writable: Boolean)
    data class Drive(val where: String, val name: String)

    /** Everything the menu shows. [speed] and [moving] are null while nothing is being copied. */
    data class Now(
        val sharing: Boolean,
        val address: String?,
        val folders: List<Folder>,
        val drives: List<Drive>,
        val devices: List<String>,
        val speed: Long? = null,
        val moving: String? = null,
        val autostart: Boolean = false,
        val canAutostart: Boolean = true,
        val trayAtStart: Boolean = false,
        /** The share a phone is connected to first: its link for the QR, and its access code. */
        val link: String? = null,
        val linkName: String = "",
    )

    sealed interface Row {
        data class Status(val title: String, val address: String, val line: String, val moving: String?, val speed: String?, val on: Boolean) : Row
        data class Item(
            val id: String,
            val label: String,
            val icon: Icon = Icon.NONE,
            val value: String = "",
            val enabled: Boolean = true,
            /** Null for a plain row; else a switch, on or off. */
            val on: Boolean? = null,
            val section: Section? = null,
            val open: Boolean = false,
            val inner: Boolean = false,
            val danger: Boolean = false,
        ) : Row
        data class Qr(val link: String, val name: String) : Row
        data class Say(val text: String) : Row
        data object Line : Row
    }

    fun rows(n: Now, open: Section?): List<Row> = buildList {
        add(
            Row.Status(
                title = if (n.sharing) "Sharing ${TrayWords.folders(n.folders.size)}" else "Not sharing",
                address = if (n.sharing) n.address.orEmpty() else "",
                line = when {
                    n.devices.isEmpty() -> "No devices on this network"
                    n.devices.size <= 2 -> n.devices.joinToString(", ")
                    else -> "${n.devices[0]}, ${n.devices[1]} and ${n.devices.size - 2} more"
                },
                moving = n.moving, speed = n.speed?.let(::speed), on = n.sharing,
            ),
        )
        add(Row.Item("open", "Open Filet Desktop", Icon.OPEN))
        if (n.sharing) add(Row.Item("stop", "Stop sharing", Icon.STOP))
        else add(Row.Item("start", "Start sharing", Icon.PLAY, enabled = n.folders.isNotEmpty()))
        add(Row.Line)
        fun head(s: Section, label: String, icon: Icon) = add(Row.Item("section:$s", label, icon, section = s, open = open == s))
        head(Section.FOLDERS, "Folders and drives", Icon.FOLDER)
        if (open == Section.FOLDERS) {
            for (f in n.folders) add(Row.Item("folder:${f.path}", f.name, Icon.FOLDER, if (f.writable) "Read+write" else "Read only", inner = true))
            for (d in n.drives) add(Row.Item("drive:${d.where}", d.name, Icon.DRIVE, d.where, inner = true))
            if (n.folders.isEmpty() && n.drives.isEmpty()) add(Row.Say("Nothing shared or mounted yet"))
        }
        head(Section.CONNECT, "Connect a phone", Icon.PHONE)
        if (open == Section.CONNECT) {
            if (n.link == null) {
                add(Row.Say(if (n.folders.isEmpty()) "Share a folder first" else "Start sharing first"))
            } else {
                add(Row.Qr(n.link, n.linkName))
                add(Row.Item("copy:address", "Copy address", Icon.COPY, inner = true))
                add(Row.Item("copy:code", "Copy access code", Icon.COPY, inner = true))
            }
        }
        head(Section.QUICK, "Quick settings", Icon.GEAR)
        if (open == Section.QUICK) {
            add(Row.Item("set:autostart", "Start with this computer", on = n.autostart, enabled = n.canAutostart, inner = true))
            add(Row.Item("set:tray", "Start in the tray", on = n.trayAtStart, enabled = n.canAutostart && n.autostart, inner = true))
            add(Row.Item("page:updates", "Check for updates", inner = true))
            add(Row.Item("page:settings", "All settings", inner = true))
            add(Row.Item("page:about", "About", inner = true))
        }
        add(Row.Line)
        add(Row.Item("section:QUIT", "Shut down", Icon.POWER, danger = true, section = Section.QUIT, open = open == Section.QUIT))
        if (open == Section.QUIT) {
            add(Row.Say("Sharing stops and its drives close."))
            add(Row.Item("quit", "Shut down now", danger = true, inner = true))
            add(Row.Item("cancel", "Cancel", inner = true))
        }
    }

    /** `24.6 MB/s`: one decimal from 1 MB up, whole KB below, so it doesn't flicker between widths. */
    fun speed(bytes: Long): String =
        if (bytes >= 1_000_000) "%.1f MB/s".format(java.util.Locale.ROOT, bytes / 1e6) else "${bytes / 1000} KB/s"
}
