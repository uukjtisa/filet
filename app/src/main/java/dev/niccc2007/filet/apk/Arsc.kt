package dev.niccc2007.filet.apk

/**
 * ARSCLib, one use at a time.
 *
 * Bug identified here: it decodes every string through three `CharsetDecoder`s kept in static
 * fields, and a decoder may serve one thread only. An APK screen reads its app for the icon, the
 * facts and the pieces at once, so two threads met in one decoder; Android's decoder is native, and
 * it did not throw but ended the process, with nothing for Filet to show. Opening a bundle made of
 * many APKs did it nearly every time.
 *
 * So everything that has the library read or write strings (loading an APK, a manifest or a table,
 * encoding one) runs inside [alone]. Reading what was loaded needs nothing: the strings are kept.
 * A manifest's own facts, which lists read many of side by side, don't use the library ([ManifestHead]).
 */
internal object Arsc {
    fun <T> alone(use: () -> T): T = synchronized(this, use)
}
