package dev.niccc2007.filet.remotes

import dev.niccc2007.filet.vfs.provider.net.NetConnection
import dev.niccc2007.filet.vfs.provider.net.NetProtocol

/**
 * What you are connecting to, and what that implies.
 *
 * ## Why this exists
 *
 * The add-a-remote form asked for a protocol, a host, a port, a "share", a user and a password,
 * in that order, with nothing on it explaining any of them. That is a form only somebody who
 * already knows the answer can fill in - and the report that started this was exactly that: *"i
 * literally have no idea how to add a network location of my pc"*.
 *
 * The fix is not visual. It is that the **first question should be the one the person can
 * answer**: what is the thing at the other end? A Windows PC, a NAS, another phone. Everything
 * else - which protocol, which port, what the middle part of the path is called and whether it is
 * even needed - follows from that and should be filled in rather than asked for.
 *
 * ## Why a kind is not just a protocol
 *
 * SMB, SFTP, FTP and WebDAV are four protocols, but they are not four ANSWERS to "what are you
 * connecting to". A Windows PC and a NAS both speak SMB and need completely different explanation:
 * on Windows the share name is a folder you right-clicked and chose Share on; on a NAS it is
 * usually a fixed name the box was set up with. Another phone running Filet speaks WebDAV, but so
 * does a Nextcloud server, and the thing to tell somebody differs entirely.
 *
 * So a kind carries the protocol AND the words. The mapping is here, with tests, because getting
 * it wrong produces a form that is confidently mislabelled - worse than the unlabelled one it
 * replaced.
 */
enum class RemoteKind(
    val title: String,
    /** One line, on the chooser, saying how to recognise this is the right one. */
    val blurb: String,
) {
    WINDOWS_PC(
        "A Windows PC",
        "A folder you shared from a Windows computer",
    ),
    FILET_DESKTOP(
        "A computer running Filet Desktop Network Tool",
        "The Filet share tool, running on a PC or laptop",
    ),
    FILET_PHONE(
        "Another phone running Filet",
        "A phone with hosting turned on in Remotes",
    ),
    NAS(
        "A NAS or home server",
        "Synology, QNAP, TrueNAS, a Raspberry Pi",
    ),
    MAC_OR_LINUX(
        "A Mac or Linux computer",
        "File sharing turned on in system settings",
    ),
    /** Its own kind: under Something else, a router's FTP drive meant knowing the protocol's name. */
    FTP_SERVER(
        "An FTP server",
        "A router's USB drive, a web host, an FTP app",
    ),
    OTHER(
        "Something else",
        "Pick the protocol yourself",
    ),
    ;
}

/**
 * Everything the form should know once a kind is chosen.
 *
 * @param middleLabel what the middle part of the address is called for this kind, or null when
 *   this kind does not use one. It is the single most confusing field on the old form: it is the
 *   "share" on SMB, the "base path" on WebDAV, and nothing at all on SFTP.
 */
data class KindSpec(
    val protocol: NetProtocol,
    val defaultPort: Int,
    val hostLabel: String,
    val hostHint: String,
    val middleLabel: String?,
    val middleHint: String,
    val middleHelp: String,
    val needsCredentials: Boolean,
    /** Shown once, under the fields. The thing somebody has to go and do on the other machine. */
    val setupHint: String,
) {
    val usesMiddle: Boolean get() = middleLabel != null
}

object RemoteKinds {

    // every kind of drive wants different things
    fun specFor(kind: RemoteKind): KindSpec = when (kind) {
        RemoteKind.WINDOWS_PC -> KindSpec(
            protocol = NetProtocol.SMB,
            defaultPort = 445,
            hostLabel = "PC name or address",
            hostHint = "PC name or IP, like DESKTOP-PC or 192.168.1.5",
            middleLabel = "Shared folder",
            middleHint = "Users",
            middleHelp = "Optional: leave it empty to see every shared folder on the PC.",
            needsCredentials = true,
            setupHint = "The folder has to be shared on the PC first: right-click it, " +
                "Properties, Sharing, Share.",
        )

        RemoteKind.FILET_DESKTOP -> KindSpec(
            protocol = NetProtocol.WEBDAV,
            defaultPort = 8322,
            hostLabel = "Computer's address",
            hostHint = "192.168.1.5",
            // The phone's shape: the code in a box of its own, and a sign-in only where a share
            // asks for one. The account switch this kind had was a sign-in nothing served.
            middleLabel = "Access code",
            middleHint = "4 characters",
            middleHelp = "In Filet Desktop Network Tool, under the shared folder.",
            needsCredentials = false,
            setupHint = "",
        )

        RemoteKind.FILET_PHONE -> KindSpec(
            protocol = NetProtocol.WEBDAV,
            defaultPort = 8321,
            hostLabel = "Other phone's address",
            hostHint = "Its IP, like 192.168.1.20",
            middleLabel = "Access code",
            middleHint = "4 characters",
            middleHelp = "On the other phone: Remotes, Host a network drive. The code is on that card.",
            needsCredentials = false,
            setupHint = "On the other phone: Remotes, Network and root, start a share. It " +
                "shows an address and a code. Phones on the same Wi-Fi appear by themselves " +
                "under Phones on this network.",
        )

        RemoteKind.NAS -> KindSpec(
            protocol = NetProtocol.SMB,
            defaultPort = 445,
            hostLabel = "NAS name or address",
            hostHint = "NAS name or IP, like DS220 or 192.168.1.12",
            middleLabel = "Shared folder",
            middleHint = "home",
            middleHelp = "Optional: leave it empty to see every shared folder on the NAS.",
            needsCredentials = true,
            setupHint = "Use the same account you sign in to the NAS web page with.",
        )

        RemoteKind.MAC_OR_LINUX -> KindSpec(
            protocol = NetProtocol.SFTP,
            defaultPort = 22,
            hostLabel = "Computer's address",
            hostHint = "Computer name or IP, like 192.168.1.7",
            // SFTP has no share concept at all. Asking for one was pure noise.
            middleLabel = null,
            middleHint = "",
            middleHelp = "",
            needsCredentials = true,
            setupHint = "Needs Remote Login on a Mac, or an SSH server on Linux. The account " +
                "is the one you log in to that computer with.",
        )

        RemoteKind.FTP_SERVER -> KindSpec(
            protocol = NetProtocol.FTP,
            defaultPort = 21,
            hostLabel = "Server",
            hostHint = "Server, like ftp.example.com or 192.168.1.1",
            // A folder to open at is Advanced's "Open at", as for every kind.
            middleLabel = null,
            middleHint = "",
            middleHelp = "",
            needsCredentials = true,
            setupHint = "",
        )

        RemoteKind.OTHER -> KindSpec(
            protocol = NetProtocol.WEBDAV,
            defaultPort = 80,
            hostLabel = "Address",
            hostHint = "192.168.1.5",
            middleLabel = "Path",
            middleHint = "",
            middleHelp = "The part of the address after the host and port, if there is one.",
            needsCredentials = true,
            setupHint = "",
        )
    }

    /**
     * The spec for a kind, with the protocol overridden.
     *
     * Only [RemoteKind.OTHER] offers a protocol picker, and when the protocol moves, so do the
     * port and whether a middle part exists - otherwise picking SFTP leaves an SMB share-name box
     * on screen asking for something SFTP has no concept of.
     */
    fun specFor(kind: RemoteKind, protocol: NetProtocol): KindSpec {
        val base = specFor(kind)
        if (base.protocol == protocol) return base
        return base.copy(
            protocol = protocol,
            defaultPort = defaultPortFor(protocol),
            middleLabel = when (protocol) {
                NetProtocol.SMB -> "Share name"
                NetProtocol.WEBDAV -> "Path"
                // Neither has one.
                NetProtocol.SFTP, NetProtocol.FTP -> null
            },
        )
    }

    // the numbers nobody remembers
    fun defaultPortFor(protocol: NetProtocol): Int = when (protocol) {
        NetProtocol.SMB -> 445
        NetProtocol.SFTP -> 22
        NetProtocol.FTP -> 21
        NetProtocol.WEBDAV -> 80
    }

    /**
     * The kind an existing connection most likely came from, for the edit form.
     *
     * A guess, and it only decides which words are shown - never what is sent. A WebDAV connection
     * on the hosting port is almost certainly another phone; on the desktop tool's port, the
     * desktop tool; otherwise something else.
     */
    fun kindFor(c: NetConnection): RemoteKind = when (c.protocol) {
        NetProtocol.SMB -> RemoteKind.WINDOWS_PC
        NetProtocol.SFTP -> RemoteKind.MAC_OR_LINUX
        NetProtocol.FTP -> RemoteKind.FTP_SERVER
        NetProtocol.WEBDAV -> when (c.port) {
            8321 -> RemoteKind.FILET_PHONE
            8322 -> RemoteKind.FILET_DESKTOP
            else -> RemoteKind.OTHER
        }
    }

    /**
     * A blank connection for a kind, with everything the kind already implies filled in.
     *
     * The point of the whole exercise: by the time the fields appear, the protocol and port are
     * decided and the person is only asked what they actually know.
     */
    fun blank(kind: RemoteKind, id: String): NetConnection {
        val spec = specFor(kind)
        return NetConnection(
            id = id,
            protocol = spec.protocol,
            label = "",
            host = "",
            port = spec.defaultPort,
            user = "",
            password = "",
            share = "",
            anonymous = !spec.needsCredentials,
        )
    }

    /**
     * A name to save under when none was typed.
     *
     * Never blank: a row with no name is indistinguishable from the next one, and the host is the
     * thing a person recognises.
     */
    fun nameFor(typed: String, host: String, kind: RemoteKind): String {
        val t = typed.trim()
        if (t.isNotEmpty()) return t
        val h = host.trim()
        if (h.isNotEmpty()) return h
        return specFor(kind).let { kind.title }
    }

    /**
     * The base path a Filet phone share actually lives at, built from the access code.
     *
     * A hosting phone serves at `/a/<code>`, and the code is deliberately NOT broadcast - a
     * password travelling beside the address is not a password. So discovery fills in the host,
     * the port and the `a/` prefix, and the one field left is the code.
     *
     * The form therefore shows the CODE, not the path. Showing the raw base path meant a
     * discovered phone arrived with `a` in a box labelled "Access code", which is neither the
     * code nor anything a person could correct without knowing the URL shape.
     */
    fun shareFromCode(kind: RemoteKind, typed: String): String {
        val code = typed.trim().trim('/')
        if (kind != RemoteKind.FILET_PHONE && kind != RemoteKind.FILET_DESKTOP) return code
        if (code.isEmpty()) return ""
        // Already a full path - somebody pasted `a/KTR9` rather than typing `KTR9`.
        if (code.startsWith("a/")) return code
        return "a/" + code
    }

    /** The code to show in the form for a stored share path. The inverse of [shareFromCode]. */
    fun codeFromShare(kind: RemoteKind, share: String): String {
        val s = share.trim().trim('/')
        if (kind != RemoteKind.FILET_PHONE && kind != RemoteKind.FILET_DESKTOP) return s
        // `a` alone is the prefix with no code yet, which is what discovery supplies.
        if (s == "a") return ""
        return s.removePrefix("a/")
    }

    /**
     * Whether the form has enough to save. Host is the only thing with no sensible default.
     *
     * An SMB place needs no shared folder any more: left empty, it is the whole server and its
     * top lists the shares (`SmbPlace`). It was required because an empty one failed with an
     * unhelpful access-denied; that failure is gone with the server mode.
     */
    fun canSave(host: String, middle: String, spec: KindSpec): Boolean = host.isNotBlank()

    /**
     * Whether a Filet share's User and Password boxes show when the form opens: for a place that
     * already signs in (it has a user), or a found share that said it asks ([prefilled] from the
     * found list, with [anonymous] false only when it asked). Never for a place typed in from blank.
     *
     * Bug identified here: the rule was "not anonymous, and a user or a new place". A place typed
     * in from blank is new and, by the connection's default, not anonymous, so every Filet phone
     * or Filet Desktop place added by hand opened with the two boxes showing, and Save stayed off
     * until both were filled, for shares that ask for no sign-in at all. A share that does ask is
     * still found out: Test says so and shows the boxes.
     */
    fun signInAtStart(phone: Boolean, anonymous: Boolean, user: String, isNew: Boolean, prefilled: Boolean): Boolean =
        phone && !anonymous && (user.isNotBlank() || (isNew && prefilled))

    /**
     * Why Save is off, in one line under the form, or null when it is on.
     *
     * A Save that is simply grey asks the reader to work out what is missing. Pure, with its test,
     * because the words follow the kind.
     *
     * @param typed what is in the address box.
     * @param understood whether that reads as an address (`RemoteAddress.parse` with bare names).
     * @param codeMissing a Filet phone with no access code yet.
     */
    fun whySaveOff(
        kind: RemoteKind,
        typed: String,
        understood: Boolean,
        codeMissing: Boolean,
        signInMissing: Boolean = false,
    ): String? = when {
        typed.isBlank() -> when (kind) {
            RemoteKind.WINDOWS_PC -> "Tap a PC above, or type its name or IP, to save."
            RemoteKind.NAS -> "Tap a NAS above, or type its name or IP, to save."
            RemoteKind.FILET_PHONE -> "Tap a phone above, or type its IP, to save."
            RemoteKind.FTP_SERVER -> "Tap a server above, or type its address, to save."
            RemoteKind.FILET_DESKTOP, RemoteKind.MAC_OR_LINUX -> "Tap a computer above, or type its name or IP, to save."
            RemoteKind.OTHER -> "Tap one above, or type its address, to save."
        }
        !understood -> "That is not an address yet."
        codeMissing -> "Type the access code to save."
        signInMissing -> "Type the user name and password to save."
        else -> null
    }

    /**
     * Which things found on the network a kind's form lists.
     *
     * By what they speak, and for Filet by who announced it: a Filet phone's shares carry the
     * announcing install's id and the `/a/` path its codes live under. Filet Desktop's tool is on
     * its own port. Something else lists everything, since its protocol is the reader's choice.
     */
    fun lists(kind: RemoteKind, f: ServerScan.Found): Boolean = when (kind) {
        RemoteKind.WINDOWS_PC, RemoteKind.NAS -> f.protocol == NetProtocol.SMB
        RemoteKind.MAC_OR_LINUX -> f.protocol == NetProtocol.SFTP
        RemoteKind.FTP_SERVER -> f.protocol == NetProtocol.FTP
        RemoteKind.FILET_PHONE -> f.protocol == NetProtocol.WEBDAV && f.port != 8322 &&
            (f.deviceId.isNotBlank() || f.path?.trim('/')?.let { it == "a" || it.startsWith("a/") } == true)
        RemoteKind.FILET_DESKTOP -> f.protocol == NetProtocol.WEBDAV && f.port == 8322
        RemoteKind.OTHER -> true
    }
}
