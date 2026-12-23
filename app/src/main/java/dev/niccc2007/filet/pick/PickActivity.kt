package dev.niccc2007.filet.pick

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.browser.BrowserScreen
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletDialogs
import dev.niccc2007.filet.handlers.ANY_TYPE
import dev.niccc2007.filet.handlers.mimeForExtension
import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.ops.FileOperations
import dev.niccc2007.filet.ui.theme.FiletTheme
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Filet answering "choose a file" for another app.
 *
 * The manifest has advertised an `ACTION_GET_CONTENT` filter since the first release, so Filet
 * has been offered in every chooser on the device - and nothing ever called `setResult`. Somebody
 * picked Filet, browsed, tapped a file, and the app that asked got nothing. That is rule R1 in
 * the one place R1 cannot see it: a dead control inside somebody ELSE's app, where the blame
 * lands on them.
 *
 * ## Why this is its own activity
 *
 * `MainActivity` is `launchMode="singleTask"`, and a singleTask activity does not run in the
 * caller's task - so `setResult` has nowhere to go and the caller is handed `RESULT_CANCELED`
 * the moment it starts. Teaching `MainActivity` to return a result would have produced a picker
 * that still returned nothing, with the reason nowhere in the change. This activity is
 * deliberately plain `standard` launch mode, and `tools/check-picker.mjs` fails the build if it
 * ever stops being.
 *
 * ## What it does not claim
 *
 * `ACTION_OPEN_DOCUMENT`, `ACTION_CREATE_DOCUMENT` and `ACTION_OPEN_DOCUMENT_TREE` belong to
 * Android's own picker, which claims them above any app that can be installed. They reach this
 * activity through one alias only, off until [SystemPicker] has switched Android's picker off, and
 * what they are answered with is Filet's `DocumentsProvider` ([FiletDocuments]): an app that asks
 * this way keeps what it is given through a restart, which a one-time file grant can't do.
 */
class PickActivity : ComponentActivity() {

    private lateinit var request: PickRequest

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val place = when (intent?.action) {
            Intent.ACTION_CREATE_DOCUMENT -> PickSpec.Want.SAVE
            Intent.ACTION_OPEN_DOCUMENT_TREE -> PickSpec.Want.FOLDER
            else -> null
        }
        val title = intent?.getStringExtra(Intent.EXTRA_TITLE).orEmpty().replace('/', '_').trim()

        request = PickRequest.of(
            type = intent?.type,
            extraMimeTypes = intent?.getStringArrayExtra(Intent.EXTRA_MIME_TYPES),
            allowMultiple = intent?.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false) == true,
            localOnly = intent?.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false) == true,
            openable = intent?.categories?.contains(Intent.CATEGORY_OPENABLE) == true,
            // Filet's own operations name themselves; an outside app's wording is never shown
            // as if Filet had said it. `callingPackage` is set because the report form starts
            // this for a result, which is the only way anyone gets an answer from it anyway.
            verb = if (fromFilet()) intent?.getStringExtra(PickRequest.EXTRA_VERB).orEmpty() else "",
            subject = if (fromFilet()) intent?.getStringExtra(PickRequest.EXTRA_SUBJECT).orEmpty() else "",
        ).let {
            if (place == null && intent?.action != Intent.ACTION_OPEN_DOCUMENT) return@let it
            it.copy(
                place = place,
                documents = true,
                name = if (place == PickSpec.Want.SAVE) title else "",
                subject = if (place == PickSpec.Want.SAVE) title else it.subject,
                saveExtension = if (place != PickSpec.Want.SAVE) "" else PickRequest.endingFor(
                    title, intent?.type,
                    known = { ext -> mimeForExtension(ext) != ANY_TYPE },
                    ofType = { mime -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) },
                ),
                start = PickStart.of(this, IntentCompat.getParcelableExtra(intent, DocumentsContract.EXTRA_INITIAL_URI, Uri::class.java)),
            )
        }

        // Cancel is the default answer, set before anything else can go wrong. A picker that
        // is killed, backed out of or crashed must look like a cancel to the caller rather
        // than leaving it waiting on a result that never arrives.
        setResult(RESULT_CANCELED)

        val graph = FiletApp.graphOf(this)
        val caller = callerLabel()

        setContent {
            val theme by graph.prefs.theme.collectAsState()
            val accent by graph.prefs.accent.collectAsState()
            FiletTheme(theme = theme, accent = accent) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val browser: BrowserViewModel = viewModel(factory = factoryFor(graph))
                    // Before anything starts it: the browser reads this when it builds its
                    // tabs, and a picker browses in tabs of its own. See `ownTabs`.
                    browser.ownTabs = true
                    browser.pickRequest = request
                    browser.pickCaller = caller
                    browser.onExit = { cancel() }
                    browser.onPickCancel = { cancel() }
                    browser.onPickConfirm = { confirm(browser) }
                    browser.onPickPlace = { at -> confirmPlace(browser, at) }

                    // No bar of its own. The notice and the confirm are drawn by the browser,
                    // below its tabs and among its own actions - a strip laid over the top of
                    // the whole app read as a system dialog wrapping Filet rather than as
                    // Filet doing the job, which is The fault: and is right.
                    Column(
                        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars),
                    ) {
                        BrowserScreen(browser)
                    }
                    FiletDialogs(browser)
                    dev.niccc2007.filet.browser.MessageCardsHost(browser)
                }
            }
        }
    }

    /**
     * Hand the picked files back.
     *
     * Everything that can refuse does so BEFORE the activity closes, because a refusal the
     * caller discovers is indistinguishable from the user changing their mind.
     */
    private fun confirm(browser: BrowserViewModel) {
        lifecycleScope.launch {
            val nodes = browser.pickSelection()
            PickRules.refusal(request, nodes.size, nodes.any { it.isDir })?.let {
                browser.toast(it)
                return@launch
            }

            // A Locker file asks first, as every way out of the Locker does: the app that asked
            // keeps what it is handed.
            val handed = browser.leaving.handOver(dev.niccc2007.filet.locker.LockerLeave.Way.SEND, nodes) ?: return@launch

            if (request.documents) {
                give(handed.map { documentOf(it.path) }, KEEPS)
                return@launch
            }

            // The same route everything leaving the process takes: a FileProvider grant, and a
            // cached copy first for anything with no real path - a member inside an archive,
            // or a file on a network share. That is the part the system picker cannot do.
            val uris = browser.shareUrisFor(handed)
            if (uris.isEmpty()) {
                browser.toast("That file cannot be handed to another app from here.")
                return@launch
            }
            if (uris.size < handed.size) {
                // Honest rather than silently short: a caller that asked for four and gets two
                // has no way to know two were dropped.
                browser.toast("${handed.size - uris.size} of these could not be handed over")
            }

            give(uris, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Hands [uris] over and closes. Without the grant in [flags] the caller holds URIs it is not
     * allowed to open, which fails at `openInputStream` rather than here.
     */
    private fun give(uris: List<Uri>, flags: Int) {
        val answer = PickAnswer.of(uris.map { it.toString() }, request)
        val data = Intent()
        answer.primary?.let { data.data = Uri.parse(it) }
        if (answer.useClipData) {
            val clip = ClipData.newRawUri("files", Uri.parse(answer.uris[0]))
            for (extra in answer.uris.drop(1)) clip.addItem(ClipData.Item(Uri.parse(extra)))
            data.clipData = clip
        }
        data.addFlags(flags)
        setResult(RESULT_OK, data)
        finish()
    }

    /** A folder given for good, or a file made for the app to write into. */
    private fun confirmPlace(browser: BrowserViewModel, at: VPath) {
        lifecycleScope.launch {
            if (request.want == PickSpec.Want.FOLDER) {
                // Given for good, so it would hand over every file put in it afterwards.
                if (LockerPaths.isPrivate(at)) {
                    browser.toast("A Locker's folder is never given to an app.")
                    return@launch
                }
                val tree = DocumentsContract.buildTreeDocumentUri(FiletDocuments.authority(this@PickActivity), DocId.of(at))
                give(listOf(tree), KEEPS or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
                return@launch
            }
            val graph = FiletApp.graphOf(this@PickActivity)
            val refused = withContext(Dispatchers.IO) {
                runCatching {
                    // Made here, empty, as Android's picker does: the app is handed a file to write into.
                    if (graph.vfs.stat(at) == null) {
                        graph.vfs.create(at, isDir = false)
                        graph.wrote(listOf(at))
                    }
                }.exceptionOrNull()
            }
            if (refused != null) browser.toast(FileOperations.readable(refused)) else give(listOf(documentOf(at)), KEEPS)
        }
    }

    /** [path] as the app that asked keeps it. A Locker file's stops opening when the Locker locks. */
    private fun documentOf(path: VPath): Uri {
        val opening = if (path.scheme == LockerPaths.SCHEME) FiletApp.graphOf(this).lockers.of(path)?.opening else null
        return DocumentsContract.buildDocumentUri(FiletDocuments.authority(this), DocId.of(path, opening))
    }

    private fun cancel() {
        setResult(RESULT_CANCELED)
        finish()
    }

    private fun fromFilet(): Boolean = callingPackage == packageName

    private companion object {
        /** What Android's own picker gives with a document: read, write, and kept if the app keeps it. */
        const val KEEPS = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
    }

    /** The asking app's name, for the bar. Its package if it has no readable label. */
    private fun callerLabel(): String? {
        val pkg = callingPackage ?: referrerPackage() ?: return null
        // look up the name of whoever wants the file
        return runCatching {
            val pm = packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
    }

    /**
     * `callingPackage` is null unless the caller used `startActivityForResult`, which the
     * chooser does not always preserve. The referrer is the fallback, and both being absent
     * only costs the bar a name.
     */
    private fun referrerPackage(): String? = runCatching { referrer?.host }.getOrNull()

    private fun factoryFor(graph: dev.niccc2007.filet.FiletGraph) = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = BrowserViewModel(graph) as T
    }
}
