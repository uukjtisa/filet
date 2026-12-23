package dev.niccc2007.filet.playback

import android.content.Context

/**
 * The last queue the music player played, kept across the app being closed, so a headset or
 * Bluetooth play press can start it again with nothing of Filet's open.
 *
 * Bug identified here: a play press with nothing playing did nothing. Android sends such a press to
 * the media-button receiver of the last session that played, and the session never named one; and
 * had it named one, there was nothing to resume, because the queue died with the process. The
 * receiver is [MediaButtonDoor]; this is what it resumes. Each track's place is already kept by
 * [ResumeStore], so the queue only has to say which tracks, in what order, and which one.
 *
 * Its own small file, for the reason [ResumeStore] has its own: it turns over with every new
 * queue, and a torn write must not take the settings with it. Written to a temporary file and
 * renamed, so a write cut short leaves the last good queue in place.
 */
class LastQueue private constructor(private val files: dev.niccc2007.filet.data.AppFiles) {

    /** What was playing. [index] is the track it was on; [from] where the queue came from, [fromId] its playlist. */
    data class Saved(val tracks: List<Track>, val index: Int, val asAudio: Boolean, val from: String, val fromId: String? = null)

    @Synchronized
    fun save(saved: Saved) {
        if (saved.tracks.isEmpty()) return
        runCatching { files.writeState(NAME, encode(saved)) }
    }

    @Synchronized
    fun load(): Saved? = runCatching { files.readState(NAME)?.let(::decode) }.getOrNull()

    companion object {
        /** A queue longer than this keeps the stretch around the track it was on. */
        const val KEEP = 2000

        /** The state file, under the app's own files. */
        private const val NAME = "last-queue.v1"

        @Volatile
        private var shared: LastQueue? = null

        fun of(context: Context): LastQueue =
            shared ?: synchronized(this) {
                shared ?: LastQueue(dev.niccc2007.filet.data.AppFiles(context.applicationContext)).also { shared = it }
            }

        /**
         * One header line (version, index, audio, source, the source playlist's id), then one line
         * per track, fields split by tabs. The id is a fifth field, so a file written before it
         * still reads, as a queue from no playlist. Tabs, newlines and backslashes inside a field are escaped. A long queue keeps
         * [KEEP] tracks around the current one, so the index stays on the same track.
         */
        fun encode(saved: Saved): String {
            val all = saved.tracks
            val start = (saved.index - KEEP / 2).coerceIn(0, (all.size - KEEP).coerceAtLeast(0))
            val kept = all.subList(start, minOf(all.size, start + KEEP))
            val sb = StringBuilder()
            sb.append("v1\t").append(saved.index - start).append('\t').append(if (saved.asAudio) 1 else 0)
                .append('\t').append(esc(saved.from)).append('\t').append(esc(saved.fromId ?: "")).append('\n')
            for (t in kept) {
                sb.append(esc(t.id)).append('\t').append(esc(t.name)).append('\t').append(t.medium.name)
                    .append('\t').append(esc(t.title)).append('\t').append(esc(t.artist ?: ""))
                    .append('\t').append(esc(t.album ?: "")).append('\n')
            }
            return sb.toString()
        }

        /** The queue [raw] holds, or null when it is empty, from another version, or damaged. */
        fun decode(raw: String): Saved? {
            val lines = raw.split('\n').filter { it.isNotEmpty() }
            val head = lines.firstOrNull()?.split('\t') ?: return null
            if (head.size < 4 || head[0] != "v1") return null
            val tracks = lines.drop(1).mapNotNull { line ->
                val f = line.split('\t').map(::unesc)
                if (f.size < 6 || f[0].isEmpty()) return@mapNotNull null
                val medium = Medium.entries.firstOrNull { it.name == f[2] } ?: Medium.AUDIO
                Track(f[0], f[1], medium, f[3], f[4].ifEmpty { null }, f[5].ifEmpty { null })
            }
            if (tracks.isEmpty()) return null
            val index = (head[1].toIntOrNull() ?: 0).coerceIn(0, tracks.lastIndex)
            return Saved(tracks, index, head[2] == "1", unesc(head[3]), head.getOrNull(4)?.let(::unesc)?.ifEmpty { null })
        }

        private fun esc(s: String): String = buildString(s.length) {
            // escaping again. third one this week
            for (c in s) when (c) {
                '\\' -> append("\\\\")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(c)
            }
        }

        private fun unesc(s: String): String = buildString(s.length) {
            var i = 0
            // and unescaping. fourth
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        't' -> append('\t')
                        'n' -> append('\n')
                        'r' -> append('\r')
                        else -> append(s[i + 1])
                    }
                    i += 2
                } else {
                    append(c)
                    i++
                }
            }
        }
    }
}
