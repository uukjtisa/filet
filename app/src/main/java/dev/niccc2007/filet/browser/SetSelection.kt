package dev.niccc2007.filet.browser

/**
 * A selection that is the parts of one split archive, standing for that archive (pipe
 * `archive-parts`).
 *
 * Bug identified here: Merge parts, Split and Check were offered for one selected file only, so
 * selecting every part of a set, `sound.z01` to `sound.zip`, which is the most natural way to
 * point at the set, took the tools away. Parts of one set selected together are that set, as one
 * part of it already is; the tools act on the whole set either way (its parts are counted again
 * when a sheet opens), so which part stands in does not matter.
 */
internal object SetSelection {

    /**
     * One selected file: [set] is the split set it is a part of, by its part verdict or its name
     * (null when neither says), and [zipVolumes] whether that set is zip volumes, whose last part
     * is a plain `<set>.zip` that a name alone does not mark as a part.
     */
    data class Part(val name: String, val set: String?, val zipVolumes: Boolean = false)

    /**
     * Which of [parts] stands for them all, when two or more are selected and every one is a part
     * of one set; null otherwise. The caller has already required them to be files in one folder.
     */
    fun standIn(parts: List<Part>): Int? {
        // half a set is no set
        if (parts.size < 2) return null
        val named = parts.filter { it.set != null }
        val set = named.firstOrNull()?.set ?: return null
        if (named.any { it.set != set }) return null
        val volumes = named.any { it.zipVolumes }
        if (parts.any { it.set == null && !(volumes && it.name == "$set.zip") }) return null
        return parts.indexOfFirst { it.set != null }
    }
}
