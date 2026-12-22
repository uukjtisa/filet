package dev.niccc2007.filet.readers.page

import android.content.Context
import dev.niccc2007.filet.readers.DocEngines
import dev.niccc2007.filet.readers.engine.DocEngine
import dev.niccc2007.filet.readers.engine.DocPage
import dev.niccc2007.filet.readers.engine.DocReport
import dev.niccc2007.filet.readers.engine.DocStart

/** What Filet has built in: the bundled engines, each in one locked page. See [ReaderPage]. */
object WebEngine : DocEngine {
    override fun draws(kind: DocEngines.Draw): Boolean = kind != DocEngines.Draw.PLAIN

    override fun open(context: Context, document: DocBytes, start: DocStart, watch: Boolean, tell: (DocReport) -> Unit, gone: () -> Unit): DocPage =
        ReaderPage(context, document, start, watch, tell, gone)
}
