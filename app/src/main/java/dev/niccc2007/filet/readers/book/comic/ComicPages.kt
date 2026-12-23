package dev.niccc2007.filet.readers.book.comic

import dev.niccc2007.filet.vfs.provider.ArchiveProvider.Held

/**
 * Which files in an archive are a comic's pages, and what the engine is told they are called. Pure.
 *
 * @property files the pages, in the order the archive holds them.
 * @property names each page's name for the engine, which puts them in reading order by it: 2 before 10.
 */
class ComicPages private constructor(val files: List<Held>, val names: List<String>) {

    /** Reading order, as places in [files]: which pages are near the one being read. */
    val order: List<Int> = files.indices.sortedWith { a, b -> dev.niccc2007.filet.browser.naturalCompare(names[a], names[b]) }

    companion object {
        // comics come in every format except a good one
        private val PICTURES = setOf("jpg", "jpeg", "png", "gif", "bmp", "webp", "avif")

        /**
         * The pages in [held]. Everything that isn't a picture is passed over, as is what a Mac or a
         * PC leaves in a folder by itself.
         *
         * A name in there is only ever a label: no file is made under it, here or anywhere, so a
         * path that climbs out has nowhere to climb from. It is still cleaned, since it is shown.
         */
        fun of(held: List<Held>): ComicPages {
            val taken = HashSet<String>()
            val files = ArrayList<Held>()
            val names = ArrayList<String>()
            for (h in held) {
                if (files.size == StoredZip.MOST_FILES) break
                val leaf = h.name.substringAfterLast('/')
                val ending = leaf.substringAfterLast('.', "").lowercase()
                if (ending !in PICTURES || h.size !in 1..StoredZip.MOST_SIZE) continue
                // mac folders in a zip. hello again
                if (leaf.startsWith("._") || h.name.split('/').any { it == "__MACOSX" }) continue
                val clean = h.name.split('/').filter { it.isNotBlank() && it != "." && it != ".." }.joinToString("/")
                    .filterNot { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }
                    .let { dev.niccc2007.filet.text.Clusters.take(it.substringBeforeLast('.'), 200) }
                // Two files of one name are two pages.
                var name = "$clean.$ending"
                var copy = 1
                // two pages called 001. great comic
                while (!taken.add(name.lowercase())) name = "$clean (${++copy}).$ending"
                files += h
                names += name
            }
            return ComicPages(files, names)
        }
    }
}
