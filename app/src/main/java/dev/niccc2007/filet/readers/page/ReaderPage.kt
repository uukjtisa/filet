package dev.niccc2007.filet.readers.page

import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.readers.engine.DocOrder
import dev.niccc2007.filet.readers.engine.DocPage
import dev.niccc2007.filet.readers.engine.DocReport
import dev.niccc2007.filet.readers.engine.DocStart
import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.niccc2007.filet.docs.PageChrome
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

/**
 * The one locked page every reader engine draws in: Word, slides, sheets and books.
 *
 * What it may ask for is [ReaderOrigin], and it is answered here from the app's own assets and from
 * [bytes], so nothing in it reaches the network or another file. What it may say is [ReaderMail],
 * at the rate of [MailLimit]. The app talks to it through [call] only.
 *
 * It keeps nothing: no storage, no database, no cookies of its own, no cache. What a Locker
 * document leaves behind is what a closed page leaves, which is nothing.
 *
 * Not the page local HTML files are shown in (docs/HtmlView.kt), which runs a page's own scripts and
 * gives it the folder it lies in. This one runs none and gives it one file.
 *
 * @param start which of Filet's own pages opens, and what it is handed: see [WebTalk].
 * @param onMail on the main thread.
 * @param onGone the page's process died, or its engine can't start: show the document another way.
 */
@SuppressLint("SetJavaScriptEnabled")
class ReaderPage(
    context: Context,
    private val bytes: DocBytes,
    start: DocStart,
    watch: Boolean,
    private val onMail: (DocReport) -> Unit,
    private val onGone: () -> Unit,
) : DocPage {
    private val options = WebTalk.options(start).put("watch", watch)
    private val origin = ReaderOrigin()
    private val assets = context.applicationContext.assets
    private val files = EngineFiles.of(context)
    private val limit = MailLimit()
    private var closed = false
    private var dead = false

    override val view: WebView = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = false
        @Suppress("DEPRECATION")
        settings.databaseEnabled = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setGeolocationEnabled(false)
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.cacheMode = WebSettings.LOAD_NO_CACHE
        settings.blockNetworkLoads = false
        // The engines zoom by drawing again, sharp; the page's own zoom would only enlarge pixels.
        settings.setSupportZoom(false)
        settings.textZoom = 100
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        webViewClient = Client()
        webChromeClient = PageChrome()
    }

    init {
        view.loadUrl(origin.engineUrl(WebTalk.page(start)))
    }

    override fun ask(order: DocOrder) = WebTalk.call(order).let { call(it.name, *it.args) }

    /** Calls [name] of the page's own `filet` object. Arguments travel as JSON, never as script. */
    private fun call(name: String, vararg args: Any?) {
        require(NAME.matches(name)) { name }
        if (closed) return
        val list = JSONArray().apply { args.forEach { put(it ?: JSONObject.NULL) } }
        view.evaluateJavascript("window.filet&&window.filet.$name(...$list)", null)
    }

    /** Lets go of the engine and everything it holds. The page's process goes with its last view. */
    override fun close() {
        if (closed) return
        // What it holds is let go of by its own script first, while there is one.
        if (!dead) call("close")
        closed = true
        view.webViewClient = WebViewClient()
        view.stopLoading()
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        view.destroy()
    }

    private inner class Client : WebViewClient() {
        private var started = false

        override fun onPageFinished(v: WebView, url: String?) {
            if (started || closed) return
            started = true
            v.evaluateJavascript(
                "typeof filetStart==='function'&&(filetStart(${JSONObject.quote(origin.key)},${JSONObject.quote(ReaderOrigin.KEY_HEADER)},$options),true)",
            ) { ok -> if (ok != "true") gone() }
        }

        /** On a thread of the WebView's own, so reading the document here holds up nothing on screen. */
        override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            // Made in the page and never leaving it. Answered by the page itself.
            if (url.startsWith("blob:") || url.startsWith("data:")) return null
            return when (val ask = origin.ask(request.method, url, request.requestHeaders.orEmpty(), files)) {
                is ReaderOrigin.Ask.Engine -> runCatching { answer(200, "OK", ReaderOrigin.mimeOf(ask.file), assets.open(EngineFiles.FOLDER + ask.file)) }.getOrElse { refuse(404) }
                is ReaderOrigin.Ask.Document -> runCatching {
                    bytes.serve(ask.from, ask.to).let { answer(it.status, it.reason, "application/octet-stream", Heard(it.body), it.headers) }
                }.getOrElse {
                    if (!closed) FiletLog.w(TAG, "the document could not be opened from ${ask.from ?: 0}", it)
                    refuse(404)
                }
                is ReaderOrigin.Ask.Say -> {
                    if (limit.take(ask.json.length, SystemClock.elapsedRealtime())) {
                        ReaderMail.read(ask.json)?.let { mail -> v.post { if (!closed) onMail(mail) } }
                    }
                    answer(200, "OK", "text/plain", ByteArrayInputStream(ByteArray(0)))
                }
                ReaderOrigin.Ask.No -> refuse(403)
            }
        }

        /** The page never goes anywhere. A link is reported and offered, never followed. */
        override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean = true

        override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
            // Unanswered, Android ends the whole app with it.
            gone()
            return true
        }

        private fun gone() {
            if (closed) return
            dead = true
            close()
            onGone()
        }
    }

    private fun answer(status: Int, reason: String, mime: String, body: java.io.InputStream, more: Map<String, String> = emptyMap()) =
        WebResourceResponse(mime, if (mime.startsWith("text/")) "utf-8" else null, status, reason, ReaderOrigin.headers() + more, body)

    private fun refuse(status: Int) = answer(status, "No", "text/plain", ByteArrayInputStream(ByteArray(0)))

    /** The document on its way to the page. What goes wrong while it is read is otherwise only the page's to know. */
    private inner class Heard(from: java.io.InputStream) : java.io.FilterInputStream(from) {
        override fun read(b: ByteArray, off: Int, len: Int): Int = try {
            super.read(b, off, len)
        } catch (e: Exception) {
            if (!closed) FiletLog.w(TAG, "the document stopped while it was read", e)
            throw e
        }
    }

    private companion object {
        const val TAG = "reader"
        val NAME = Regex("[a-z][A-Za-z]{0,30}")
    }
}

/** The engine files in the app, by name: the pinned ones and Filet's own pages. Read once. */
internal object EngineFiles {
    const val FOLDER = "readers/"

    @Volatile
    private var known: Set<String>? = null

    fun of(context: Context): Set<String> = known ?: run {
        val assets = context.applicationContext.assets
        val pins = JSONObject(assets.open(FOLDER + "PINS.json").use { it.readBytes().toString(Charsets.UTF_8) })
        val own = assets.list("readers").orEmpty().filter { it.startsWith("filet-") }
        (pins.keys().asSequence().toSet() + own).also { known = it }
    }
}
