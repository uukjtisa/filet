package dev.niccc2007.filet.pick

import android.content.Context
import android.provider.DocumentsContract
import dev.niccc2007.filet.FiletGraph
import dev.niccc2007.filet.data.DriveNames
import dev.niccc2007.filet.home.PlaceNames
import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.vfs.provider.net.NetProtocol
import dev.niccc2007.filet.vfs.provider.net.PeerProvider
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The places Filet shows in Android's file picker, named as Home names them: this phone's drives,
 * the saved network drives, the paired phones heard now and the Lockers that have been made.
 *
 * Folders borrowed from other apps are left out: those apps have rows of their own there.
 */
internal object PickerPlaces {

    private val NETWORK = NetProtocol.entries.map { it.scheme }.toSet()

    suspend fun of(graph: FiletGraph): List<PickerPlace> {
        val names = graph.prefs.driveNames.value
        val drives = graph.vfs.roots().mapNotNull { node ->
            val scheme = node.path.scheme
            val kind = when {
                scheme == "local" -> PickerPlace.Kind.STORAGE
                scheme in NETWORK -> PickerPlace.Kind.NETWORK
                scheme == PeerProvider.SCHEME -> PickerPlace.Kind.PHONE
                else -> return@mapNotNull null
            }
            // A phone that was only heard, and never paired, refuses every listing.
            if (kind == PickerPlace.Kind.PHONE && !paired(graph, node.path.segments.firstOrNull())) return@mapNotNull null
            val id = node.path.toString()
            PickerPlace(
                id = id,
                title = DriveNames.resolve(names, id, PlaceNames.system(graph, node)),
                kind = kind,
                writable = kind != PickerPlace.Kind.PHONE && node.writable && graph.vfs.canWrite(node.path),
                free = if (kind == PickerPlace.Kind.STORAGE) graph.vfs.freeSpace(node.path) else null,
            )
        }
        val lockers = graph.lockers.roster.value.entries.filter { graph.lockers.of(it.id)?.made == true }.map {
            PickerPlace(LockerPaths.rootOf(it.id).toString(), it.name, PickerPlace.Kind.LOCKER, writable = true)
        }
        return drives.sortedBy { it.kind } + lockers
    }

    private fun paired(graph: FiletGraph, uuid: String?): Boolean =
        graph.nearby.endpoints().any { it.uuid == uuid && it.token != null }

    private val watching = AtomicBoolean(false)

    /**
     * Tells Android's picker its list is out of date whenever a drive, a connection, a paired
     * phone or a Locker comes, goes or is renamed. Once for the life of the process, and only
     * from the first time the picker asked.
     */
    @OptIn(FlowPreview::class)
    fun watch(context: Context, graph: FiletGraph) {
        if (!watching.compareAndSet(false, true)) return
        val app = context.applicationContext
        val tell = { app.contentResolver.notifyChange(DocumentsContract.buildRootsUri(FiletDocuments.authority(app)), null) }
        graph.connections.whenChanged { tell() }
        merge(
            graph.drives.plugged.drop(1).map { },
            graph.prefs.driveNames.drop(1).map { },
            graph.lockers.roster.drop(1).map { },
            graph.lockers.opens.drop(1).map { },
            graph.nearby.discovery.state.map { s -> s.peers.map { it.uuid to it.paired } }.drop(1).map { },
        ).debounce(400).onEach { tell() }.launchIn(graph.scope)
    }
}
