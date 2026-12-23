package dev.niccc2007.filet.home

import dev.niccc2007.filet.FiletGraph
import dev.niccc2007.filet.data.DriveRegistry
import dev.niccc2007.filet.storage.Drives
import dev.niccc2007.filet.vfs.VNode

/**
 * What a place is called before anyone renames it: its card on Home and its row in Android's file
 * picker read the same name from here.
 */
object PlaceNames {

    // /storage/emulated/0 is not a name. fix that
    fun system(graph: FiletGraph, node: VNode): String {
        val drive = if (node.path.scheme == "local") graph.drives.at(node.path.path) else null
        return drive?.let { DriveRegistry.displayName(Drives.kindOf(it.kind), it.description) } ?: of(graph, node)
    }

    /** The name of a place that is not a card or a USB drive. */
    fun of(graph: FiletGraph, node: VNode): String = when {
        node.path.path.contains("emulated") -> "Internal storage"
        node.path.scheme == "saf" -> node.name.ifEmpty { "Granted folder" }

        // A mounted remote is named by the REMOTE, not by its path.
        //
        // A share's node name is its share segment, which for a Filet host is the access code -
        // so the card read "SARAH8" and the name set on the connection was never used anywhere
        // it could be seen. A code is an implementation detail of the address; it is not what
        // the device is called.
        // Asked of the provider, not of the scheme. The test here was `scheme != "local"`,
        // which made every superuser volume fall through to the literal words "Network drive"
        // when its node had no name - so `/system` and `/data` were captioned as network
        // drives on a phone with nothing mounted at all.
        graph.vfs.isRemote(node.path) ->
            connectionIdOf(node)?.let { connection(graph, node.path.scheme, it) }
                ?: node.name.ifEmpty { "Network drive" }

        else -> node.name.ifEmpty { "Storage" }
    }

    /** The saved remote's name, or its address when it has none; null when [id] is not one of [scheme]'s. */
    fun connection(graph: FiletGraph, scheme: String, id: String): String? {
        val c = graph.connections.byId(id) ?: return null
        if (c.protocol.scheme != scheme) return null
        return c.label.ifBlank { c.host }
    }

    /**
     * The saved-remote id out of a `scheme:/<id>/<remote>` path.
     *
     * The first segment, by the addressing every net provider shares - see `netPath`. Null for
     * anything that is not shaped like one rather than guessing at a substring.
     */
    private fun connectionIdOf(node: VNode): String? =
        node.path.path.trim('/').substringBefore('/').takeIf { it.isNotEmpty() }
}
