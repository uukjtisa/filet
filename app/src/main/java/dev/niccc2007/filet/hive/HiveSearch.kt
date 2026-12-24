package dev.niccc2007.filet.hive

import dev.niccc2007.filet.index.HitState
import dev.niccc2007.filet.index.NodeCandidate
import dev.niccc2007.filet.index.QueryEval
import dev.niccc2007.filet.index.QueryParser
import dev.niccc2007.filet.index.Relevance
import dev.niccc2007.filet.index.SearchHit
import dev.niccc2007.filet.index.SearchRequest
import dev.niccc2007.filet.index.SearchSource
import dev.niccc2007.filet.index.SourceKind
import dev.niccc2007.filet.index.relevanceScore
import dev.niccc2007.filet.index.spansDrives
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

/**
 * The other Filets in a search: from their copies at once, and from a device itself for what its copy leaves
 * out. Judged and ranked as the index's own rows are, so a file isn't found or placed by where it is.
 */
class HiveSearch(private val hub: HiveHub) : SearchSource {
    override val kind = SourceKind.HIVE

    /** Hidden files aren't told of, so a search that wants them is the walk's. */
    override fun handles(req: SearchRequest): Boolean =
        !req.showHidden && spansDrives(req.reach) && hub.covered().isNotEmpty() && !QueryParser.parse(req.query).needsProvenance

    override fun search(req: SearchRequest): Flow<SearchHit> = channelFlow {
        val parsed = QueryParser.parse(req.query)
        val words = Relevance.wordsOf(parsed.free)
        val needles = words.map { it.toCharArray() }
        val roots = req.reach.walkRoots(req.origin, req.roots)
        suspend fun give(files: List<HiveFile>) {
            files.mapNotNull { f ->
                val node = f.node()
                if (!QueryEval.matches(parsed.root, NodeCandidate(node))) return@mapNotNull null
                val verdict = Relevance.judge(words, node.name) ?: return@mapNotNull null
                SearchHit(node, relevanceScore(verdict, needles, node.name, node.extension), node.path.parent?.path ?: "", state = HitState.CONFIRMING, spans = verdict.spans)
            }.sortedByDescending { it.score }.take(MOST).forEach { send(it) }
        }
        for (root in hub.partial(roots)) if (words.isNotEmpty()) launch { give(hub.findOn(root, words)) }
        give(hub.named(roots, words, POOL))
    }.flowOn(Dispatchers.IO)

    private companion object {
        /** The index's own number of rows. */
        const val MOST = 200

        /** Names looked at for them. A search by size or date alone has no word to narrow it. */
        const val POOL = 20_000
    }
}
