package dev.niccc2007.filet.desktop.ui

import dev.niccc2007.filet.desktop.Peers
import dev.niccc2007.filet.desktop.KnownPhone
import dev.niccc2007.filet.desktop.Peer
import dev.niccc2007.filet.desktop.mount.Attached
import dev.niccc2007.filet.desktop.mount.DavTarget
import dev.niccc2007.filet.desktop.mount.DriveLetters
import dev.niccc2007.filet.desktop.mount.ProbeResult

/**
 * The decisions behind the On This Network section, as pure functions.
 *
 * Each is something the window can get wrong while looking fine, so none of them lives in a
 * Composable: which drive belongs to which row, whether a Mount button is enabled, which letters
 * a mount may take, and what address a code turns a phone into.
 */
object MountModel {

    /** The address [peer] plus a typed [code] mounts, or null when the code cannot be one. */
    fun targetOf(peer: Peer, code: String): DavTarget? =
        DavTarget.cleanCode(code)?.let { DavTarget(peer.host, peer.port, peer.secure, peer.base.ifBlank { "/a/" }, it) }

    /**
     * Why the mount dialog's Mount cannot be pressed, or null when it can.
     *
     * The first rule is R1. Rows are rebuilt from the live list, so a phone that leaves the
     * network turns its row offline - and a dialog still open under it must stop offering a Mount
     * that will run for twenty seconds against an address nothing answers on.
     */
    /** Why an edit of a saved share cannot be saved yet, or null. */
    fun editBlocker(label: String, host: String, port: String, code: String, signIn: Boolean, user: String, password: String, moves: Boolean): String? = when {
        label.isBlank() -> "Type a name."
        host.isBlank() -> "Type the address."
        port.toIntOrNull()?.takeIf { it in 1..65535 } == null -> "Type a port from 1 to 65535."
        DavTarget.cleanCode(code) == null -> "Type the access code shown on the device."
        signIn && user.isBlank() -> "Type the user name."
        // The password is never kept, so a move that signs in needs it typed again.
        signIn && moves && password.isEmpty() -> "Type the password."
        else -> null
    }

    /** Whether an edit points the share somewhere else, so a mounted drive must be mounted again. */
    fun moves(phone: KnownPhone, host: String, port: Int, code: String, user: String, password: String): Boolean =
        !host.trim().equals(phone.host, ignoreCase = true) || port != phone.port || code != phone.code ||
            user.trim() != phone.user || password.isNotEmpty()

    fun mountBlocker(
        online: Boolean,
        code: String,
        platformProblem: String?,
        letterFree: Boolean,
        busy: Boolean,
        /** The share asks for a sign-in and its user or password is still empty. */
        signInMissing: Boolean = false,
    ): String? = when {
        !online -> "This device has left the network."
        platformProblem != null -> platformProblem
        !letterFree -> "Every drive letter from D: to Z: is in use. Disconnect one first."
        busy -> "Mounting..."
        DavTarget.cleanCode(code) == null -> "Type the access code shown on the device."
        signInMissing -> "Type the user name and password."
        else -> null
    }

    // ── rows ──

    enum class State { MOUNTED, NOT_MOUNTED, OFFLINE }

    /**
     * One line of the Phones list.
     *
     * [phone] is null for a share on the network that this PC has never mounted, [peer] is null
     * for a saved one that is not on the network now, and [drive] is the OS's own report of it.
     */
    data class PhoneRow(val id: String, val phone: KnownPhone?, val peer: Peer?, val drive: Attached?) : java.io.Serializable {
        val state: State
            get() = when {
                drive != null -> State.MOUNTED
                peer != null -> State.NOT_MOUNTED
                else -> State.OFFLINE
            }
        val online: Boolean get() = peer != null
        val label: String get() = phone?.label ?: peer?.name.orEmpty()
    }

    fun stateLine(row: PhoneRow): String = when (row.state) {
        State.MOUNTED -> "Mounted on ${row.drive!!.where}"
        State.NOT_MOUNTED -> "Not mounted"
        State.OFFLINE -> "Offline"
    }

    /**
     * The live phone [row]'s drive should be on, when the phone now answers at another address
     * than the one its drive was mapped to. Null otherwise.
     */
    fun movedTo(row: PhoneRow): Peer? {
        val d = row.drive?.target ?: return null
        val p = row.peer ?: return null
        return p.takeUnless { it.host.equals(d.host, ignoreCase = true) && it.port == d.port }
    }

    /**
     * The address line under a row.
     *
     * A drive is never hidden for being somewhere the phone is not: it is still mapped, still
     * holds a letter, and still needs Unmount. It says where it points.
     */
    fun addressLine(row: PhoneRow): String {
        val d = row.drive?.target
        val p = row.peer
        return when {
            // No claim about the device here: whether the drive works is the tile's to say, from
            // the drive itself answering, and a device that is not announcing can still serve.
            d != null && p == null -> "Filet drive at ${d.host}:${d.port}"
            d != null && movedTo(row) != null -> "Drive at ${d.host}:${d.port}; the device is now at ${p!!.host}:${p.port}"
            p != null -> "${p.host}:${p.port}"
            else -> row.phone?.let { "${it.host}:${it.port}" }.orEmpty()
        }
    }

    /**
     * The peers to build rows from: mDNS's, with the sweep's merged in.
     *
     * The sweep's sighting wins for a share both saw, because it is the fresher of the two: mDNS
     * can still hold a phone's old address from a record that has not expired.
     */
    fun seen(mdns: List<Peer>, swept: List<Peer>): List<Peer> = swept.fold(mdns) { list, p -> Peers.merge(list, p) }

    /**
     * Whether [row]'s drive is moved to its phone's new address without asking.
     *
     * Only when all three hold: the drive has stopped answering, the phone is seen by its device id
     * at another address, and this exact move has not been tried before - so a move that fails is
     * reported once and not retried every few seconds. A drive that still answers is left alone,
     * even if the phone is also heard elsewhere: two addresses can both be right.
     */
    fun shouldAutoRemount(row: PhoneRow, answering: Boolean?, tried: Set<String>): Boolean {
        val to = movedTo(row) ?: return false
        if (answering != false) return false
        if (row.phone?.deviceId.isNullOrBlank()) return false
        return attemptKey(row, to) !in tried
    }

    fun attemptKey(row: PhoneRow, to: Peer): String = "${row.id}@${to.host}:${to.port}"

    /** What the window says after a move it made on its own. */
    fun movedNotice(label: String, to: Peer, where: String): String =
        "$label moved to ${to.host}:${to.port}. $where reconnected."

    fun codeChangedNotice(label: String, to: Peer): String =
        "$label is now at ${to.host}:${to.port}, but its code changed. Unmount it and mount it again with the new code."

    /** A live share's row identity: its device's id and share name, or its address when it sent no id. */
    fun idOf(peer: Peer): String = if (peer.deviceId.isNotBlank()) "${peer.deviceId}/${peer.name}" else peer.key

    /** Whether [peer] is the share [phone] was saved from. */
    fun isPeer(phone: KnownPhone, peer: Peer): Boolean = phone.id == idOf(peer) ||
        (phone.name == peer.name && phone.host.equals(peer.host, ignoreCase = true) && phone.port == peer.port)

    /** The same share; see [DavTarget.sameShare]. */
    fun sameShare(a: DavTarget, b: DavTarget): Boolean = a.sameShare(b)

    /**
     * The drive the OS reports for [phone], if it has one.
     *
     * Bug identified here: after a mount succeeded, the row offered Mount again. A row found its
     * drive only through a map that lived for one run, keyed by the peer's `host:port/name`, and
     * compared whole targets including the base path. A restart, the phone resolving to another
     * of its addresses, or a base spelled differently from the one read back out of the UNC path
     * each broke that link while the drive itself stayed mounted. The row now owns a saved target
     * and is matched on what the OS reports. The letter it was mounted on is the fallback, for a
     * host the OS spells differently.
     */
    fun driveOf(phone: KnownPhone, attached: List<Attached>): Attached? =
        attached.firstOrNull { sameShare(phone.target, it.target) }
            ?: phone.letter?.let { l -> attached.firstOrNull { DriveLetters.letterOf(it.where) == l && it.target.code == phone.code } }

    /**
     * Every saved phone in saved order, then every share on the network that none of them is.
     *
     * Saved phones stay listed while offline, so a stale one can be forgotten and a mounted one
     * whose phone has gone can still be unmounted.
     */
    fun rows(known: List<KnownPhone>, live: List<Peer>, attached: List<Attached>): List<PhoneRow> {
        val claimed = HashSet<String>()
        val saved = known.map { k ->
            val p = live.firstOrNull { it.key !in claimed && isPeer(k, it) }?.also { claimed += it.key }
            PhoneRow(k.id, k, p, driveOf(k, attached))
        }
        return saved + live.filter { it.key !in claimed }.map { PhoneRow(idOf(it), null, it, null) }
    }

    /**
     * [known] plus a saved entry for every Filet drive the OS has that no entry claims.
     *
     * Those are drives mapped before this list was saved, or by `--mount` from a terminal, and
     * Windows reattaches them at every login; without this they would be mounted with no row to
     * unmount them from. The name comes from the one live share on that host and port. With
     * several, or none, the drive's letter stands in: shares on one port differ only by their
     * code, which is never announced, so picking one would show a name that may be wrong. Not the
     * address, which the line under the row already says - the row read it twice.
     */
    fun adopt(known: List<KnownPhone>, attached: List<Attached>, live: List<Peer>): List<KnownPhone> {
        var out = known
        for (a in attached) {
            if (out.any { driveOf(it, listOf(a)) != null }) continue
            val t = a.target
            val peer = live.singleOrNull { it.host.equals(t.host, ignoreCase = true) && it.port == t.port }
            val name = peer?.name ?: DriveLetters.letterOf(a.where)?.let { "Drive $it:" } ?: "${t.host}:${t.port}"
            val id = peer?.let(::idOf)?.takeIf { w -> out.none { it.id == w } } ?: "${t.host}:${t.port}/${t.code}"
            out = out + KnownPhone(id, name, name, t.host, t.port, t.code, t.secure, t.base, peer?.deviceId.orEmpty(), DriveLetters.letterOf(a.where))
        }
        return bindLate(out, attached, live)
    }

    /**
     * Entries saved before discovery heard their device, tied to it once it is heard.
     *
     * Bug identified here: a drive adopted in the first seconds after launch, before discovery had
     * heard anything, was saved under its letter with no device id. A row finds its share by id or
     * by name, and neither could ever match, so the row said the device was not there while the
     * device answered at that very address and the drive worked. The rule [adopt] names a drive
     * by is now applied again later: an entry with a drive here, no device id and no share of its
     * own takes the name and id of the one share heard on its host and port. With several there,
     * it stays as it is, for the reason [adopt] gives. A label the user chose is kept.
     */
    private fun bindLate(known: List<KnownPhone>, attached: List<Attached>, live: List<Peer>): List<KnownPhone> {
        var out = known
        for (i in out.indices) {
            val k = out[i]
            if (k.deviceId.isNotBlank() || driveOf(k, attached) == null || live.any { isPeer(k, it) }) continue
            val peer = live.singleOrNull { p ->
                p.port == k.port && (p.host.equals(k.host, ignoreCase = true) || p.addresses.any { it.equals(k.host, ignoreCase = true) })
            } ?: continue
            if (out.indices.any { j -> j != i && isPeer(out[j], peer) }) continue
            val id = idOf(peer).takeIf { w -> out.none { it.id == w } } ?: k.id
            val label = if (k.label == k.name) peer.name else k.label
            out = out.toMutableList().also { it[i] = k.copy(id = id, name = peer.name, label = label, deviceId = peer.deviceId) }
        }
        return out
    }

    /** [known] with [phone] saved, in place of its own entry and of any other entry for the same share. */
    fun upsert(known: List<KnownPhone>, phone: KnownPhone): List<KnownPhone> {
        fun mine(k: KnownPhone) = k.id == phone.id || sameShare(k.target, phone.target)
        val at = known.indexOfFirst(::mine)
        if (at < 0) return known + phone
        return known.mapIndexedNotNull { i, k -> if (i == at) phone else k.takeUnless(::mine) }
    }

    // ── drive letters ──

    /** One choice in the letter picker. [replaces] names the Filet drive that is unmounted first. */
    data class LetterChoice(val letter: Char, val replaces: String? = null) : java.io.Serializable {
        val text: String get() = if (replaces == null) "$letter:" else "replace $letter: ($replaces)"
    }

    /**
     * The letters a mount may take, from `Z:` down: every free one, and every one a Filet drive
     * holds, which is unmounted first. A letter any other drive holds is never offered - a USB
     * stick, an office share, a remembered drive whose server is away. [own] is the letter the
     * drive being moved is on, and is left out.
     *
     * [taken] is every letter in use, Filet's included; [filet] is Filet's own, with their names.
     */
    fun letterChoices(taken: Set<Char>, filet: Map<Char, String>, own: Char? = null): List<LetterChoice> =
        DriveLetters.CANDIDATES.mapNotNull { l ->
            when {
                l == own -> null
                l in filet -> LetterChoice(l, filet.getValue(l))
                l in taken -> null
                else -> LetterChoice(l)
            }
        }

    /**
     * Whether a mount can get a letter at all: one is free, or one of Filet's own drives ([filet])
     * holds one it may replace. Every letter being in use is only a dead end when none of them is
     * Filet's - the picker offers to replace those.
     */
    fun canTakeLetter(taken: Set<Char>, filet: Set<Char>): Boolean =
        letterChoices(taken, filet.associateWith { "" }).isNotEmpty()

    /**
     * The choice a picker starts on: [preferred] when it is free, else the first free letter.
     * Only when nothing is free does it start on a replacement, which its text spells out.
     */
    /**
     * The letter a drive is to move to now that it answers, or null: one was chosen while it did
     * not ([KnownPhone.moveTo]), it is mounted and answering, it is not on it already, and no
     * other drive holds it.
     */
    fun pendingMove(row: PhoneRow, answering: Boolean?, taken: Set<Char>): Char? {
        val to = row.phone?.moveTo ?: return null
        val drive = row.drive ?: return null
        if (answering != true) return null
        val on = DriveLetters.letterOf(drive.where)
        if (on == to) return null
        return to.takeIf { it !in taken }
    }

    fun firstChoice(choices: List<LetterChoice>, preferred: Char?): LetterChoice? =
        choices.firstOrNull { it.letter == preferred && it.replaces == null }
            ?: choices.firstOrNull { it.replaces == null }
            ?: choices.firstOrNull()

    // ── health ──

    /**
     * A mounted share's state, carried from one probe to the next.
     *
     * Bug identified here: one failed probe marked a working host "Not answering". A phone's
     * Wi-Fi sleeps between packets and a PROPFIND can miss its window, so a single timeout said
     * nothing about the host and condemned it for the next thirty seconds. Silence now has to
     * repeat [MISSES_TO_CONDEMN] times in a row. An HTTP refusal is different: the share answered,
     * so it is reported at once, with its own reason, and never as silence.
     */
    data class Health(val answering: Boolean?, val misses: Int = 0, val note: String? = null)

    // one miss is wifi. two misses is dead
    const val MISSES_TO_CONDEMN = 2

    fun nextHealth(prev: Health?, r: ProbeResult): Health = when (r) {
        is ProbeResult.Ok -> Health(true)
        // It answered. A 403 on a drive that worked means the device restarted sharing with a
        // new code, which is worth saying in those words.
        // A share with a sign-in asks the probe to sign in. The drive holds its own, so the share
        // is up: asking is an answer. Bug identified here: this read as refused, so every drive
        // mounted with a sign-in turned amber on the first re-check.
        is ProbeResult.Refused -> if (r.status == 401) Health(true) else Health(
            false, 0,
            if (r.status == 403) "The device no longer accepts this drive's code. It was probably restarted with a new one; unmount and mount again." else r.message,
        )
        ProbeResult.Unreachable -> {
            val misses = (prev?.misses ?: 0) + 1
            if (misses >= MISSES_TO_CONDEMN) Health(false, misses)
            else Health(prev?.answering, misses, prev?.note)
        }
    }
}
