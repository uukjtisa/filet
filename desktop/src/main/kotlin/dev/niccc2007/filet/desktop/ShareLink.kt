package dev.niccc2007.filet.desktop

import dev.niccc2007.filet.link.DriveLink

/** A share as the link its QR holds. Apart from the picture, so the tray can make one without the window's toolkit. */
object ShareLink {

    /** The https form: a camera app opens it too, and the fragment keeps the code off any server. */
    fun of(pcName: String, deviceId: String, e: Endpoint): String = DriveLink(
        name = "$pcName · ${e.name}",
        deviceId = deviceId,
        hosts = e.hosts,
        port = e.port,
        share = "a/${e.code}",
        tls = false,
    ).link().web()
}
