package dev.niccc2007.filet.pick

import android.app.AuthenticationRequiredException
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Point
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.FiletGraph
import dev.niccc2007.filet.R
import dev.niccc2007.filet.handlers.ANY_TYPE
import dev.niccc2007.filet.handlers.mimeForExtension
import dev.niccc2007.filet.icons.AppIconSet
import dev.niccc2007.filet.icons.AppIconSwitch
import dev.niccc2007.filet.index.Reach
import dev.niccc2007.filet.index.SearchRequest
import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.locker.LockerVault
import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.media.Thumbnails
import dev.niccc2007.filet.ops.FileOperations
import dev.niccc2007.filet.ops.uniqueChild
import dev.niccc2007.filet.vfs.Capability
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileNotFoundException

/**
 * Filet's places inside Android's own file picker: the list every app opens for "choose a file",
 * "save as" and "give access to a folder". Each place is a row in that list, and everything under
 * it is read through [dev.niccc2007.filet.vfs.Vfs], so a network drive or a Locker is as good an
 * answer there as a folder on the phone.
 *
 * Only the system may ask (`MANAGE_DOCUMENTS`, in the manifest). Another app reaches exactly what
 * was picked for it, through the grant Android makes at the pick.
 *
 * ## What a Locker does here
 *
 * Its row is always there once it is made, and lists nothing while it is locked: the picker shows
 * its own "sign in" page, whose button opens Filet's password card ([LockerPickActivity]). What is
 * picked out of it is good until it locks ([DocId]), and a whole Locker folder is never handed over.
 *
 * ## Why nothing here may wait
 *
 * Android calls Filet stuck after twenty seconds inside one of these. Listings go through
 * [DocListings]; the list of places never touches a network.
 */
class FiletDocuments : DocumentsProvider() {

    private val app: Context get() = context!!.applicationContext
    private val graph: FiletGraph get() = FiletApp.graphOf(app)

    private val listings by lazy {
        DocListings(graph.scope, System::currentTimeMillis, FileOperations::readable) { graph.vfs.list(it) }
    }
    private val fds by lazy {
        DocFds.sweep(app)
        DocFds(app, graph)
    }

    override fun onCreate(): Boolean = true

    // ── the side list ──

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val out = MatrixCursor(projection ?: ROOT_COLUMNS)
        (app as? FiletApp)?.restoreConnectionsIfLost()
        PickerPlaces.watch(app, graph)
        // The icon Filet wears on the home screen, so the rows look like the app they belong to.
        val icon = AppIconSet.ICON[AppIconSwitch.current(app).key] ?: R.mipmap.ic_launcher
        for (p in places()) {
            out.newRow()
                .add(Root.COLUMN_ROOT_ID, p.id)
                .add(Root.COLUMN_DOCUMENT_ID, p.id)
                .add(Root.COLUMN_TITLE, p.title)
                .add(Root.COLUMN_SUMMARY, SUMMARY)
                .add(Root.COLUMN_FLAGS, p.flags)
                .add(Root.COLUMN_ICON, icon)
                .add(Root.COLUMN_AVAILABLE_BYTES, p.free)
        }
        return out
    }

    private fun places(): List<PickerPlace> =
        runBlocking { withTimeoutOrNull(PLACES_MS) { runCatching { PickerPlaces.of(graph) }.getOrElse { say("places", it); null } } }.orEmpty()

    // ── one file ──

    override fun queryDocument(documentId: String?, projection: Array<out String>?): Cursor {
        val out = MatrixCursor(projection ?: DOC_COLUMNS)
        val named = named(documentId)
        val place = if (named.path.isRoot || named.path.segments.size <= PLACE_DEPTH) {
            places().firstOrNull { it.id == named.path.toString() }
        } else {
            null
        }
        if (place != null) {
            // Answered without a look at the drive, which may be asleep: it is a folder, whatever
            // else it is.
            row(out, VNode(named.path, isDir = true, size = -1, mtime = 0, writable = place.writable), DocId.of(named.path), place.title)
            return out
        }
        val vault = open(named)
        // one second to answer or you're offline
        val node = runBlocking { withTimeoutOrNull(ONE_MS) { runCatching { graph.vfs.stat(named.path) }.getOrNull() } }
            ?: throw FileNotFoundException("${named.path.name} can't be read")
        row(out, node, DocId.of(named.path, vault?.opening))
        return out
    }

    override fun getDocumentType(documentId: String?): String {
        val named = named(documentId)
        val ext = named.path.name.substringAfterLast('.', "")
        // A folder's name says nothing, so a name with no extension is looked at.
        if (ext.isEmpty()) return super.getDocumentType(documentId)
        val node = runBlocking { withTimeoutOrNull(ONE_MS) { runCatching { graph.vfs.stat(named.path) }.getOrNull() } }
        return if (node?.isDir == true) Document.MIME_TYPE_DIR else typeOf(ext)
    }

    // ── a folder ──

    override fun queryChildDocuments(parentDocumentId: String?, projection: Array<out String>?, sortOrder: String?): Cursor {
        val named = named(parentDocumentId)
        val vault = open(named)
        val out = MatrixCursor(projection ?: DOC_COLUMNS)
        val uri = DocumentsContract.buildChildDocumentsUri(authority(app), parentDocumentId)
        out.setNotificationUri(app.contentResolver, uri)
        val answer = runBlocking {
            listings.of(named.path, LIST_MS) { app.contentResolver.notifyChange(uri, null) }
        }
        when (answer) {
            DocListings.Answer.Reading -> out.extras = Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) }
            is DocListings.Answer.Failed -> out.extras = Bundle().apply { putString(DocumentsContract.EXTRA_ERROR, answer.why) }
            is DocListings.Answer.Here -> {
                val hidden = graph.prefs.showHidden.value
                for (n in answer.nodes) if (hidden || !isHidden(n)) row(out, n, DocId.of(n.path, vault?.opening))
            }
        }
        return out
    }

    override fun querySearchDocuments(rootId: String?, query: String?, projection: Array<out String>?): Cursor {
        val out = MatrixCursor(projection ?: DOC_COLUMNS)
        val top = named(rootId).path
        if (query.isNullOrBlank() || top.scheme != "local") return out
        val req = SearchRequest(query.trim(), Reach.Subtree, origin = top, roots = listOf(top), showHidden = graph.prefs.showHidden.value, limit = FOUND_MAX)
        val found = LinkedHashMap<VPath, VNode>()
        runBlocking {
            withTimeoutOrNull(SEARCH_MS) {
                runCatching {
                    graph.searchSources.firstOrNull { it.handles(req) }?.search(req)?.take(FOUND_MAX)?.collect { found[it.node.path] = it.node }
                }.onFailure { say("search", it) }
            }
        }
        for (n in found.values) row(out, n, DocId.of(n.path))
        return out
    }

    override fun isChildDocument(parentDocumentId: String?, documentId: String?): Boolean =
        parentDocumentId != null && documentId != null && DocId.within(parentDocumentId, documentId)

    override fun findDocumentPath(parentDocumentId: String?, childDocumentId: String?): DocumentsContract.Path {
        val child = named(childDocumentId)
        val place = if (parentDocumentId == null) {
            places().filter { p -> DocId.read(p.id)?.path?.let { it == child.path || it.contains(child.path) } == true }
                .maxByOrNull { it.id.length } ?: throw FileNotFoundException("$childDocumentId is in none of Filet's places")
        } else {
            null
        }
        val top = place?.let { DocId.read(it.id)!!.path } ?: named(parentDocumentId).path
        val walk = DocId.walk(top, child.path)
        if (walk.isEmpty()) throw FileNotFoundException("$childDocumentId is not in $parentDocumentId")
        return DocumentsContract.Path(place?.id, walk.map { DocId.of(it, if (LockerPaths.isTop(it)) null else child.opening) })
    }

    // ── bytes ──

    override fun openDocument(documentId: String?, mode: String?, signal: CancellationSignal?): ParcelFileDescriptor {
        val named = named(documentId)
        open(named)
        return refused("open") {
            fds.open(named.path, mode ?: "r") { saved -> saved.parent?.let { changed(it, named.opening) } }
        }
    }

    override fun openDocumentThumbnail(documentId: String?, sizeHint: Point?, signal: CancellationSignal?): AssetFileDescriptor? {
        val path = named(documentId).path
        if (LockerPaths.isPrivate(path) || graph.vfs.isRemote(path)) return null
        val px = maxOf(sizeHint?.x ?: 0, sizeHint?.y ?: 0).coerceIn(96, 512)
        val picture = runBlocking {
            withTimeoutOrNull(ONE_MS) {
                runCatching {
                    val n = graph.vfs.stat(path) ?: return@runCatching null
                    Thumbnails.load(app, graph.vfs, path, n.size, n.mtime, px)
                }.getOrNull()
            }
        } ?: return null
        val (from, to) = ParcelFileDescriptor.createReliablePipe()
        graph.scope.launch(Dispatchers.IO) {
            runCatching { ParcelFileDescriptor.AutoCloseOutputStream(to).use { picture.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
        }
        return AssetFileDescriptor(from, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
    }

    // ── changes ──

    override fun createDocument(parentDocumentId: String?, mimeType: String?, displayName: String?): String {
        val named = named(parentDocumentId)
        val vault = open(named)
        val isDir = mimeType == Document.MIME_TYPE_DIR
        val wanted = displayName.orEmpty()
        val typed = wanted.substringAfterLast('.', "")
        val ext = if (isDir || mimeType == null || mimeType == ANY_TYPE || mimeType == PLAIN_BYTES) null
        else MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
        val saysIt = typed.takeIf { it.isNotEmpty() && mimeForExtension(it).equals(mimeType, ignoreCase = true) }
        val name = DocFlags.nameFor(wanted, ext, saysIt)
        return refused("create") {
            val made = runBlocking {
                val at = graph.vfs.uniqueChild(named.path, name)
                graph.vfs.create(at, isDir)
                at
            }
            graph.wrote(listOf(made))
            changed(named.path, named.opening)
            DocId.of(made, vault?.opening)
        }
    }

    override fun renameDocument(documentId: String?, displayName: String?): String {
        val named = named(documentId)
        open(named)
        return refused("rename") {
            val name = DocFlags.nameFor(displayName.orEmpty(), null, null)
            val now = runBlocking { graph.vfs.rename(named.path, name) }
            graph.wrote(listOf(named.path, now.path))
            named.path.parent?.let { changed(it, named.opening) }
            DocId.of(now.path, named.opening)
        }
    }

    override fun deleteDocument(documentId: String?) {
        val named = named(documentId)
        open(named)
        refused("delete") {
            runBlocking { graph.vfs.delete(named.path, recursive = true) }
            graph.wrote(listOf(named.path))
            named.path.parent?.let { changed(it, named.opening) }
        }
        // Whoever was given it holds a name that opens nothing now.
        runCatching { revokeDocumentPermission(documentId) }
    }

    // ── shared by all of them ──

    private fun named(id: String?): DocId.Named = DocId.read(id) ?: throw FileNotFoundException("$id is not one of Filet's")

    /**
     * The Locker [named] is in, open and allowed to answer; null for a file anywhere else.
     *
     * The system's picker is asked to unlock it, and may walk on with a name from an earlier
     * opening: it only shows what it lists. An app holding a picked file may not.
     */
    private fun open(named: DocId.Named): LockerVault? {
        if (named.path.scheme != LockerPaths.SCHEME) return null
        val id = LockerPaths.idOf(named.path) ?: throw FileNotFoundException(DocFds.LOCKED)
        val vault = graph.lockers.of(id) ?: throw FileNotFoundException(DocFds.LOCKED)
        val now = vault.opening
        val picker = app.checkCallingPermission(android.Manifest.permission.MANAGE_DOCUMENTS) == PackageManager.PERMISSION_GRANTED
        if (picker) {
            if (now == null) throw AuthenticationRequiredException(FileNotFoundException(DocFds.LOCKED), unlocks(id))
        } else if (now == null || named.opening != now) {
            throw FileNotFoundException(DocFds.LOCKED)
        }
        return vault
    }

    private fun unlocks(id: String): PendingIntent = PendingIntent.getActivity(
        app,
        id.hashCode(),
        Intent(app, LockerPickActivity::class.java).putExtra(LockerPickActivity.EXTRA_LOCKER, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun row(out: MatrixCursor, n: VNode, id: String, title: String = n.name) {
        val can = graph.vfs.capabilities(n.path)
        val write = n.writable && Capability.WRITE in can
        val top = id == n.path.toString() && title != n.name
        out.newRow()
            .add(Document.COLUMN_DOCUMENT_ID, id)
            .add(Document.COLUMN_DISPLAY_NAME, title)
            .add(Document.COLUMN_MIME_TYPE, if (n.isDir) Document.MIME_TYPE_DIR else typeOf(n.extension))
            .add(Document.COLUMN_SIZE, n.size.takeIf { !n.isDir && it >= 0 })
            .add(Document.COLUMN_LAST_MODIFIED, n.mtime.takeIf { it > 0 })
            .add(
                Document.COLUMN_FLAGS,
                DocFlags.of(
                    isDir = n.isDir,
                    write = write,
                    rename = write && !top && Capability.RENAME in can,
                    delete = write && !top && Capability.DELETE in can,
                    createDir = Capability.CREATE_DIR in can,
                    picture = !n.isDir && !graph.vfs.isRemote(n.path) && !LockerPaths.isPrivate(n.path) && Thumbnails.canPreview(n),
                ),
            )
    }

    private fun isHidden(n: VNode): Boolean = n.hidden || n.name.startsWith('.')

    /** Never the wildcard: a file in the picker has to be of some type, and this one means "bytes". */
    private fun typeOf(extension: String): String = mimeForExtension(extension).takeIf { it != ANY_TYPE } ?: PLAIN_BYTES

    private fun changed(folder: VPath, opening: String?) {
        app.contentResolver.notifyChange(DocumentsContract.buildChildDocumentsUri(authority(app), DocId.of(folder, opening)), null)
        if (LockerPaths.isTop(folder)) {
            app.contentResolver.notifyChange(DocumentsContract.buildChildDocumentsUri(authority(app), DocId.of(folder)), null)
        }
    }

    /** Runs [block], and turns whatever it throws into the one refusal that crosses to another app. */
    private inline fun <T> refused(what: String, block: () -> T): T = try {
        block()
    } catch (e: FileNotFoundException) {
        throw e
    } catch (e: Exception) {
        say(what, e)
        throw FileNotFoundException(FileOperations.readable(e))
    }

    private fun say(what: String, e: Throwable) = FiletLog.w("picker", "$what: ${LockerPaths.redact(e.toString())}")

    companion object {
        fun authority(context: Context): String = context.packageName + ".documents"

        /** The folder [tree] is, when it was chosen from Filet's own rows; null when it is another app's. */
        fun own(context: Context, tree: android.net.Uri): VPath? =
            if (tree.authority != authority(context)) null
            else runCatching { DocId.read(DocumentsContract.getTreeDocumentId(tree))?.path }.getOrNull()

        /** Under each place's name, so an internal storage of Filet's is told from Android's own row. */
        private const val SUMMARY = "Filet"
        private const val PLAIN_BYTES = "application/octet-stream"

        /** A place is at most `/storage/emulated/0` deep; anything longer is looked at, not looked up. */
        private const val PLACE_DEPTH = 3
        // drives get five seconds to exist
        private const val PLACES_MS = 5_000L
        private const val LIST_MS = 6_000L
        private const val ONE_MS = 10_000L
        private const val SEARCH_MS = 8_000L
        private const val FOUND_MAX = 200

        private val ROOT_COLUMNS = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY,
            Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_AVAILABLE_BYTES,
        )
        private val DOC_COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS,
        )
    }
}
