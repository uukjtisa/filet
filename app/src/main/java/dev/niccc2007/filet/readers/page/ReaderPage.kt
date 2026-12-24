package dev.niccc2007.filet.readers.page

import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.readers.engine.DocMarking
import dev.niccc2007.filet.readers.engine.DocOrder
import dev.niccc2007.filet.readers.engine.DocPage
import dev.niccc2007.filet.readers.engine.DocReport
import dev.niccc2007.filet.readers.engine.DocStart
import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.os.Handler
import android.os.Looper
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
 * It can be there before anybody has asked for a document ([ReadyPage]): it starts its engine, holds
 * nothing of anyone's, and is refused the document until [begin].
 *
 * @param file which of Filet's own pages it is: see [WebTalk].
 * @param onLost its process died before [begin].
 */
@SuppressLint("SetJavaScriptEnabled")
class ReaderPage(
    context: Context,
    file: String,
    private val onLost: () -> Unit = {},
) : DocPage {
    private class Job(val bytes: DocBytes, val options: JSONObject, val onMail: (DocReport) -> Unit, val onGone: () -> Unit)

    // Read on the WebView's own threads too.
    @Volatile private var job: Job? = null
    private val made = SystemClock.elapsedRealtime()
    private var loaded = false
    private var warming = false
    private val origin = ReaderOrigin()
    private val assets = context.applicationContext.assets
    private val files = EngineFiles.of(context)
    private val limit = MailLimit()
    private var closed = false
    private var dead = false

    // Not the view's own post: that keeps everything back until the view is on a screen, and the page that
    // reads a PDF's words never is. All it said was lost, and the first long press waited for good.
    private val main = Handler(Looper.getMainLooper())

    // A page made early belongs to no screen yet: the one it is shown on is put in here.
    private val holder = MutableContextWrapper(context)

    override val view: WebView = WebView(holder).apply {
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
        view.loadUrl(origin.engineUrl(file))
    }

    /**
     * Opens [bytes] in it, once.
     *
     * @param onMail on the main thread.
     * @param onGone the page's process died, or its engine can't start: show the document another way.
     */
    fun begin(context: Context, bytes: DocBytes, start: DocStart, watch: Boolean, onMail: (DocReport) -> Unit, onGone: () -> Unit) {
        check(job == null && !closed)
        ReadyPage.began()
        holder.baseContext = context
        job = Job(bytes, WebTalk.options(start).put("watch", watch).put("early", SystemClock.elapsedRealtime() - made), onMail, onGone)
        if (loaded) hand()
    }

    /** Has it start its engine on something of its own, for as long as nothing is asked of it. */
    fun warm() {
        warming = true
        if (loaded && job == null && !closed) view.evaluateJavascript("window.filetWarm&&window.filetWarm()", null)
    }

    private fun hand() {
        val options = job?.options ?: return
        view.evaluateJavascript(
            "typeof filetStart==='function'&&(filetStart(${JSONObject.quote(origin.key)},${JSONObject.quote(ReaderOrigin.KEY_HEADER)},$options),true)",
        ) { ok -> if (ok != "true") gone() }
    }

    // android just never told anyone. cool
    private fun gone() {
        if (closed) return
        dead = true
        close()
        job?.onGone?.invoke() ?: onLost()
    }

    override fun ask(order: DocOrder) = WebTalk.call(order).let { call(it.name, *it.args) }

    override fun picked(then: (String) -> Unit) {
        if (closed) return then("")
        view.evaluateJavascript("window.filet&&window.filet.taken?window.filet.taken():''") { then(ReaderMail.text(it)) }
    }

    override fun marking(then: (DocMarking?) -> Unit) {
        if (closed) return then(null)
        // One of them has to look something up first, and a promise is nothing to hand over: it is waited for.
        view.evaluateJavascript("window.filet&&window.filet.marking?window.filet.marking():null") { now ->
            if (now != "{}") return@evaluateJavascript then(ReaderMail.marking(now))
            view.evaluateJavascript("(window.filetMarking=null,window.filet.marking().then(m=>window.filetMarking=m??0),true)") { }
            fun look(left: Int) {
                view.postDelayed({
                    if (closed || left == 0) then(null)
                    else view.evaluateJavascript("window.filetMarking") { m -> if (m == null || m == "null") look(left - 1) else then(ReaderMail.marking(m)) }
                }, 40)
            }
            look(40)
        }
    }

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
        if (job != null) ReadyPage.ended()
        view.webViewClient = WebViewClient()
        view.stopLoading()
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        view.destroy()
    }

    private inner class Client : WebViewClient() {
        override fun onPageFinished(v: WebView, url: String?) {
            if (loaded || closed) return
            loaded = true
            if (job != null) hand() else if (warming) warm()
        }

        /** On a thread of the WebView's own, so reading the document here holds up nothing on screen. */
        override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            // Made in the page and never leaving it. Answered by the page itself.
            if (url.startsWith("blob:") || url.startsWith("data:")) return null
            return when (val ask = origin.ask(request.method, url, request.requestHeaders.orEmpty(), files)) {
                is ReaderOrigin.Ask.Engine -> runCatching { answer(200, "OK", ReaderOrigin.mimeOf(ask.file), assets.open(EngineFiles.FOLDER + ask.file)) }.getOrElse { refuse(404) }
                is ReaderOrigin.Ask.Document -> runCatching {
                    // no job, no document. 404 yourself
                    val bytes = job?.bytes ?: return refuse(404)
                    bytes.serve(ask.from, ask.to).let { answer(it.status, it.reason, "application/octet-stream", Heard(it.body), it.headers) }
                }.getOrElse {
                    if (!closed) FiletLog.w(TAG, "the document could not be opened from ${ask.from ?: 0}", it)
                    refuse(404)
                }
                is ReaderOrigin.Ask.Say -> {
                    if (limit.take(ask.json.length, SystemClock.elapsedRealtime())) {
                        // don't use the other one. it eats messages
                        ReaderMail.read(ask.json)?.let { mail -> main.post { if (!closed) job?.onMail?.invoke(mail) } }
                    }
                    answer(200, "OK", "text/plain", ByteArrayInputStream(ByteArray(0)))
                }
                ReaderOrigin.Ask.No -> refuse(403)
            }
        }

        override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean =
            !origin.mayOpen(request.url.toString(), request.isForMainFrame)

        override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
            // Unanswered, Android ends the whole app with it.
            gone()
            return true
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
