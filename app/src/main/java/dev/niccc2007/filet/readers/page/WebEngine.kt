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
        ReadyPage.of(context, WebTalk.page(start)).also { it.begin(context, document, start, watch, tell, gone) }

    override fun expect(context: Context, kind: DocEngines.Draw, soon: Boolean) { WebTalk.page(kind)?.let { ReadyPage.expect(context, it, soon) } }
}
