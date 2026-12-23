package dev.niccc2007.filet.netcheck

/**
 * What Network check concludes from what it measured. Pure, so every finding is tested.
 *
 * The page exists to answer one question - "is it Filet or the network?" - so every finding
 * names [Who] is at fault, and carries a [Fix] only where Filet can actually do something. The
 * inputs are measurements taken on this phone ([Inputs]); nothing here touches the network.
 */
object NetVerdict {

    enum class Level { BAD, WARN, GOOD }

    /** Whose fault a finding is. Drawn as the tag in front of it. */
    enum class Who(val label: String) {
        FILET("Filet"), PHONE("This phone"), NETWORK("Network"), DEVICE("The other device")
    }

    /** What the finding's button does. [NONE] when there is nothing Filet can do. */
    enum class Fix(val button: String) {
        NONE(""),
        USE_ADDRESS("Use the new address"),
        OPEN_CLOSED_SETTING("Open the setting"),
        OPEN_BATTERY("Allow in the background"),
        OPEN_AUTOSTART("Allow starting"),
        GRANT_LOCAL_NETWORK("Allow"),
        OPEN_WIFI("Open Wi-Fi settings"),
    }

    /**
     * One finding. [subject] is the device or remote it is about, [arg] what its fix needs (the
     * new address, the saved remote's id).
     */
    data class Finding(
        val level: Level,
        val who: Who,
        val text: String,
        val fix: Fix = Fix.NONE,
        val subject: String? = null,
        val arg: String? = null,
    )

    /** A Filet device heard announcing. [answered] null: not probed yet. */
    data class Heard(
        val name: String,
        val address: String,
        val port: Int,
        val answered: Boolean?,
        val ms: Long? = null,
        /** Two-way: the device tried to reach this phone back. Null: not asked or it can't say. */
        val reachesBack: Boolean? = null,
    )

    /** A saved remote and what dialling it found. */
    data class Saved(
        val id: String,
        val label: String,
        val tried: List<String>,
        val answered: Boolean?,
        /** An address its device was heard at that the remote doesn't have, if any. */
        val heardAt: String? = null,
    )

    data class Inputs(
        val ipv4: String?,
        val localNetworkAllowed: Boolean,
        val vpn: Boolean,
        /** Settings > Network > Receiving > "Also while Filet is closed". */
        val closedTick: Boolean,
        val batteryFree: Boolean,
        val bootStart: Boolean,
        /** The phone maker's auto-start gate, by label, or null when it has none. */
        val makerGate: String?,
        /** Whether the boot start ran after the latest restart; null when it can't be known yet. */
        val startedThisBoot: Boolean?,
        val isolationSuspected: Boolean,
        val heard: List<Heard>,
        val saved: List<Saved>,
    )

    fun of(i: Inputs): List<Finding> {
        val out = ArrayList<Finding>()

        // This phone first: with no network, or no right to use it, nothing below means anything.
        if (i.ipv4 == null) {
            out += Finding(Level.BAD, Who.PHONE, "This phone isn't on a Wi-Fi or wired network.", Fix.OPEN_WIFI)
            return out
        }
        if (!i.localNetworkAllowed) {
            out += Finding(
                Level.BAD, Who.PHONE,
                "Android hasn't let Filet use the local network, so it can't hear or be heard.",
                Fix.GRANT_LOCAL_NETWORK,
            )
        }
        if (i.vpn) {
            out += Finding(Level.WARN, Who.PHONE, "A VPN is on. Many VPNs hide the devices on this network.")
        }
        if (i.isolationSuspected) {
            out += Finding(
                Level.BAD, Who.NETWORK,
                "The router is keeping devices apart (client isolation). Turn it off in the router, " +
                    "or join a network without it, such as the main one rather than a guest one.",
            )
        }

        // check everything you ever saved
        for (s in i.saved) {
            if (s.answered != false) continue
            val at = s.tried.joinToString(", ").ifEmpty { "its address" }
            out += if (s.heardAt != null) {
                Finding(
                    Level.BAD, Who.FILET,
                    "${s.label} is saved at $at, which no longer answers. Its device is answering at ${s.heardAt}.",
                    Fix.USE_ADDRESS, subject = s.label, arg = s.id + "\n" + s.heardAt,
                )
            } else {
                Finding(
                    Level.WARN, Who.DEVICE,
                    "${s.label} didn't answer at $at, and its device isn't announcing here: it may be " +
                        "off, asleep, or on another network.",
                    subject = s.label,
                )
            }
        }

        // these ones actually answered
        for (h in i.heard) {
            when {
                h.answered == false -> out += Finding(
                    Level.BAD, Who.DEVICE,
                    "${h.name} is announcing but doesn't answer at ${h.address}:${h.port}. Its firewall " +
                        "or its Filet is refusing the connection.",
                    subject = h.name,
                )
                h.answered == true && h.reachesBack == false -> out += Finding(
                    Level.BAD, Who.NETWORK,
                    "This phone reaches ${h.name}, but ${h.name} can't reach this phone back. The " +
                        "network lets traffic through one way only.",
                    subject = h.name,
                )
            }
        }

        // Being seen by others while Filet is closed: one setting, two doors (Activity's tick).
        when {
            !i.closedTick -> out += Finding(
                Level.WARN, Who.FILET,
                "Other phones can't see this one while Filet is closed: “Also while Filet is closed” is off.",
                Fix.OPEN_CLOSED_SETTING,
            )
            !i.batteryFree -> out += Finding(
                Level.WARN, Who.PHONE,
                "The battery saver can pause Filet in the background, and other phones then can't see this one.",
                Fix.OPEN_BATTERY,
            )
            i.bootStart && i.makerGate != null && i.startedThisBoot == false -> out += Finding(
                Level.BAD, Who.PHONE,
                "${i.makerGate} stopped Filet from starting after the last restart, so other phones " +
                    "couldn't see this one until it was opened.",
                Fix.OPEN_AUTOSTART,
            )
        }

        if (out.none { it.level != Level.GOOD } && i.heard.any { it.answered == true }) {
            out += Finding(Level.GOOD, Who.NETWORK, "Devices on this network can reach each other.")
        }
        return out
    }

    /** The verdict card's first line. */
    fun headline(findings: List<Finding>): String {
        val problems = findings.filter { it.level != Level.GOOD }
        if (problems.isEmpty()) return "Nothing wrong found"
        val fixable = problems.count { it.fix != Fix.NONE }
        val noun = if (problems.size == 1) "problem" else "problems"
        return when (fixable) {
            problems.size -> if (problems.size == 1) "1 problem, fixable here" else "${problems.size} problems, all fixable here"
            0 -> "${problems.size} $noun"
            else -> "${problems.size} $noun, $fixable fixable here"
        }
    }
}
