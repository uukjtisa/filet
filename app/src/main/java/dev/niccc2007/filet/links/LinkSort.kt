package dev.niccc2007.filet.links

import dev.niccc2007.filet.vfs.VNode

/**
 * Where a link file sorts: as what it opens.
 *
 * Bug identified here: a link is a file on disk, so with folders first a link to a folder sat
 * among the files - while its row looks and behaves like the folder (its icon, its item count,
 * opening it in place). The sort now asks the same question the row does.
 *
 * Decision: only a link whose target was found counts as a folder. A blank link, a broken one
 * and one on a drive that cannot be reached sort as files, because what they open is not known,
 * and a row that changed group once its drive came back is better than a folder that is not one.
 */
object LinkSort {
    fun isLinkFile(node: VNode): Boolean = !node.isDir && node.name.endsWith(LinkFormat.SUFFIX, ignoreCase = true)

    fun sortsAsFolder(view: LinkView?): Boolean = view is LinkView.Ok && view.target.isDir
}
