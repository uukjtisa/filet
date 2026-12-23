package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.vfs.VPath

/**
 * The size store in memory: the tests' store, and the only store for the schemes whose names must
 * never reach a database on disk (the Locker, root).
 *
 * A tree of nodes per scheme from `/` down. A folder recorded before its parent was listed hangs
 * from unlisted ancestors, which is honest: each of them counts as open, so nothing above an
 * unread folder claims a complete total.
 */
class MemorySizeStore : SizeStore {

    private class Node(var name: String, var parent: Node?) {
        var state = DirState.UNLISTED
        var facts = DirFacts.EMPTY
        var listedAt = 0L
        var checked = true
        var sub = SubTotals.self(DirState.UNLISTED, DirFacts.EMPTY)
        val kids = HashMap<String, Node>()
    }

    private val roots = HashMap<String, Node>()

    @Synchronized
    override fun put(dir: VPath, facts: DirFacts, folders: Collection<String>, at: Long) {
        val node = make(dir)
        set(node, DirState.LISTED, facts, at, checked = true)
        val want = folders.toHashSet()
        for (gone in node.kids.keys.filter { it !in want }) detach(node.kids.getValue(gone))
        for (name in want) if (name !in node.kids) attach(node, Node(name, node))
    }

    @Synchronized
    override fun block(dir: VPath, at: Long) {
        val node = make(dir)
        for (kid in node.kids.values.toList()) detach(kid)
        set(node, DirState.BLOCKED, DirFacts.EMPTY, at, checked = true)
    }

    @Synchronized
    override fun uncheck(under: VPath) {
        walk(find(under) ?: return, under) { node, _ ->
            if (node.state != DirState.UNLISTED && node.checked) set(node, node.state, node.facts, node.listedAt, checked = false)
        }
    }

    @Synchronized
    override fun remove(dir: VPath) {
        val node = find(dir) ?: return
        val parent = node.parent
        if (parent == null) {
            roots.remove(dir.scheme)
            return
        }
        detach(node)
    }

    @Synchronized
    override fun move(from: VPath, to: VPath): Boolean {
        if (!LoopRule.canMove(from, to)) return false
        if (from == to) return true
        val node = find(from) ?: return true
        val toParent = to.parent
        if (node.parent == null || toParent == null) return false
        // Whatever stood at the destination is replaced, as the move on disk replaced it.
        remove(to)
        detach(node)
        val newParent = make(toParent)
        node.name = to.name
        node.parent = newParent
        attach(newParent, node)
        return true
    }

    @Synchronized
    override fun confirm(dir: VPath) {
        val node = find(dir) ?: return
        if (!node.checked) set(node, node.state, node.facts, node.listedAt, checked = true)
    }

    /** A record read back from a file: as it was kept, and unchecked until checked again. */
    @Synchronized
    fun restore(dir: VPath, state: DirState, facts: DirFacts, listedAt: Long) {
        set(make(dir), state, facts, listedAt, checked = false)
    }

    /** Every folder at or under [under]. */
    @Synchronized
    fun paths(under: VPath): List<VPath> {
        val out = ArrayList<VPath>()
        walk(find(under) ?: return out, under) { _, p -> out += p }
        return out
    }

    /** The top of each scheme held. */
    @Synchronized
    fun tops(): List<VPath> = roots.keys.map { VPath(it, "/") }

    @Synchronized
    override fun get(dir: VPath): SizeRecord? = find(dir)?.let { SizeRecord(dir, it.state, it.facts, it.listedAt, it.sub, it.checked) }

    @Synchronized
    override fun children(dir: VPath): List<String> = find(dir)?.kids?.keys?.sorted() ?: emptyList()

    @Synchronized
    override fun due(under: VPath, limit: Int): List<VPath> {
        val top = find(under) ?: return emptyList()
        val out = ArrayList<VPath>()
        val queue = ArrayDeque(listOf(top to under))
        // only the biggest offenders
        while (queue.isNotEmpty() && out.size < limit) {
            val (node, path) = queue.removeFirst()
            if (node.state == DirState.UNLISTED || !node.checked) out += path
            for (kid in node.kids.values.sortedBy { it.name }) {
                // The running counts say where nothing is due, so a measured drive is not walked
                // to find the one folder left: the search goes only down branches that have one.
                if (kid.sub.open > 0 || kid.sub.unchecked > 0) queue.addLast(kid to path.child(kid.name))
            }
        }
        return out
    }

    @Synchronized
    override fun exts(under: VPath): Map<String, ExtTally> {
        val out = HashMap<String, ExtTally>()
        walk(find(under) ?: return out, under) { node, _ ->
            for ((ext, t) in node.facts.exts) out.merge(ext, t, ExtTally::plus)
        }
        return out
    }

    @Synchronized
    override fun large(under: VPath, ext: String?, limit: Int): List<Pair<VPath, LargeFile>> {
        val out = ArrayList<Pair<VPath, LargeFile>>()
        walk(find(under) ?: return out, under) { node, path ->
            for (f in node.facts.large) if (ext == null || f.ext == ext) out += path to f
        }
        out.sortWith(compareByDescending<Pair<VPath, LargeFile>> { it.second.bytes }.thenBy { it.first.path }.thenBy { it.second.name })
        return if (out.size > limit) out.subList(0, limit).toList() else out
    }

    /**
     * Every subtree recounted from scratch, compared with what the arithmetic kept. For the
     * contract test only: a store whose bubbling ever drifts is caught here, not on screen.
     */
    @Synchronized
    fun drift(): List<String> {
        val out = ArrayList<String>()
        fun recount(node: Node, path: String): SubTotals {
            var total = SubTotals.self(node.state, node.facts, node.checked)
            // add up the kids, then their kids
            for (kid in node.kids.values) total += recount(kid, "$path/${kid.name}") + SubTotals.ONE_FOLDER
            if (total != node.sub) out += "$path: kept ${node.sub}, recounted $total"
            return total
        }
        for ((scheme, root) in roots) recount(root, "$scheme:")
        return out
    }

    // ── the arithmetic ──

    /** Replaces [node]'s own record and adds the difference to it and every folder above. */
    private fun set(node: Node, state: DirState, facts: DirFacts, at: Long, checked: Boolean) {
        val delta = SubTotals.self(state, facts, checked) - SubTotals.self(node.state, node.facts, node.checked)
        node.state = state
        node.facts = facts
        node.listedAt = at
        node.checked = checked
        bubble(node, delta)
    }

    private fun attach(parent: Node, kid: Node) {
        parent.kids[kid.name] = kid
        kid.parent = parent
        bubble(parent, kid.sub + SubTotals.ONE_FOLDER)
    }

    private fun detach(kid: Node) {
        val parent = kid.parent ?: return
        parent.kids.remove(kid.name)
        bubble(parent, -(kid.sub + SubTotals.ONE_FOLDER))
        // Cut the link both ways. Bug identified here: a removed folder kept pointing at its old
        // parent, so a later change inside it - a move whose destination was its own ancestor
        // removes the tree the moving folder sits in - bubbled into the live tree a second time
        // and left every folder above it short. Caught by the recount in SizeStoreContractTest.
        kid.parent = null
    }

    private fun bubble(from: Node, delta: SubTotals) {
        if (delta == SubTotals.ZERO) return
        var at: Node? = from
        while (at != null) {
            at.sub += delta
            at = at.parent
        }
    }

    private fun find(dir: VPath): Node? {
        var node = roots[dir.scheme] ?: return null
        for (seg in dir.segments) node = node.kids[seg] ?: return null
        return node
    }

    /** [dir]'s node, made with unlisted ancestors where they are missing. */
    private fun make(dir: VPath): Node {
        var node = roots.getOrPut(dir.scheme) { Node("", null) }
        for (seg in dir.segments) {
            node = node.kids[seg] ?: Node(seg, node).also { attach(node, it) }
        }
        return node
    }

    private fun walk(top: Node, path: VPath, each: (Node, VPath) -> Unit) {
        val stack = ArrayDeque(listOf(top to path))
        while (stack.isNotEmpty()) {
            val (node, p) = stack.removeLast()
            each(node, p)
            for (kid in node.kids.values) stack.addLast(kid to p.child(kid.name))
        }
    }
}
