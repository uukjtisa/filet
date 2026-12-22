package dev.niccc2007.filet.readers.page

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import dev.niccc2007.filet.log.FiletLog

/**
 * One reader page made before it is asked for, so that a document finds its engine started.
 *
 * Starting is most of what a short document costs: the page's process, the engine's scripts, its
 * parser built, its first layout run cold. On a middling phone that was seven seconds for a Word file
 * and is under two in a page that has done it once.
 *
 * There is one at most, of the kind last expected, and none beside an open document. It is let go of
 * after [KEPT_MS], when Filet leaves the screen, when Android asks for memory, and it is never made
 * where there is little to begin with. It holds nothing of any document. Main thread only.
 */
internal object ReadyPage {
    /** How long it waits for a document. */
    const val KEPT_MS = 120_000L

    /** Below this much free memory none is made. */
    const val LEAST_FREE_MB = 900L

    private const val SETTLE_MS = 400L

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var page: ReaderPage? = null
    private var file = ""
    private var listening = false
    private var open = 0
    private val old = Runnable { drop() }
    private var making: Runnable? = null

    /** Whether there is room for one. Pure. */
    fun room(small: Boolean, low: Boolean, freeMb: Long): Boolean = !small && !low && freeMb >= LEAST_FREE_MB

    /** The page for [file]: the one that is ready, or a new one. */
    fun of(context: Context, file: String): ReaderPage {
        making?.let(main::removeCallbacks)
        making = null
        val ready = page.takeIf { this.file == file }
        if (ready == null) drop() else { page = null; main.removeCallbacks(old) }
        return ready ?: ReaderPage(context, file)
    }

    /** A document began in a page, or its page was closed. */
    fun began() { open++ }
    fun ended() { open-- }

    /**
     * Has one ready for [file]. A page has to be made on the main thread, so it waits until that has
     * nothing else to do: a list that scrolls or a screen on its way out goes first.
     */
    fun expect(context: Context, file: String, soon: Boolean = false) {
        val app = context.applicationContext
        making?.let(main::removeCallbacks)
        if (page != null && this.file == file) return keep()
        if (soon) return make(app, file)
        making = Runnable {
            Looper.myQueue().addIdleHandler { if (making != null) { making = null; make(app, file) }; false }
        }.also { main.postDelayed(it, SETTLE_MS) }
    }

    private fun make(app: Context, file: String) {
        drop()
        if (open > 0) return
        val am = app.getSystemService(ActivityManager::class.java) ?: return
        val memory = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        if (!room(am.isLowRamDevice, memory.lowMemory, memory.availMem shr 20)) return
        listen(app)
        // A phone whose WebView is being updated, or has none, says so when a document is opened.
        page = runCatching { ReaderPage(app, file, onLost = { page = null }) }.onFailure { FiletLog.d("reader") { "no page could be made ready: ${it.javaClass.simpleName}" } }.getOrNull()?.also { it.warm() }
        this.file = file
        keep()
    }

    private fun keep() {
        main.removeCallbacks(old)
        main.postDelayed(old, KEPT_MS)
    }

    private fun drop() {
        main.removeCallbacks(old)
        page?.close()
        page = null
    }

    private fun listen(app: Context) {
        if (listening) return
        listening = true
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = drop()
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            // Filet is out of sight, or memory runs short while it is on screen.
            override fun onTrimMemory(level: Int) { if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) drop() }
        })
    }
}
