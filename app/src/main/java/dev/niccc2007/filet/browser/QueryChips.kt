package dev.niccc2007.filet.browser

import dev.niccc2007.filet.index.Glob
import dev.niccc2007.filet.index.QField

/**
 * The search bar's filters as chips: `ext:pdf type:image holiday` is drawn as two chips,
 * "ext: pdf" and "type: image", at the start of the bar, then the words being typed. Pure, so
 * what becomes a chip, and what a tap does to the query, are tests.
 *
 * The query string stays the one source of truth (`PaneState.search.query`): the chips are a
 * reading of it, never a second copy that could drift from what was searched. A chip forms when
 * a field and its value are finished, which is when a space follows them, so typing `ext:pd`
 * is still typing. A query with `OR` or brackets is shown as typed: moving its fields to the
 * front would change what it means.
 *
 * Under the bar, [suggest] teaches the language. While nothing is being typed into a field it
 * offers the fields; while a field's value is being typed, the values it knows (`type:` the
 * kinds, `ext:` the common extensions, `size:` and `modified:` a few cut-offs).
 */
object QueryChips {

    /**
     * One finished filter, as it is written in the query: a field (`ext:pdf`, `-in:Android`) or a
     * wildcard over the whole name (`*.md`, `cache_*`).
     */
    data class Chip(val text: String) {
        val negated: Boolean get() = text.startsWith("-")

        /** A wildcard rather than a field: it has no field name and no value to split. */
        val pattern: Boolean get() = fieldOf(text) == null
        val field: String get() = if (pattern) "" else text.removePrefix("-").substringBefore(':').lowercase()
        val value: String get() = if (pattern) text.removePrefix("-") else text.substringAfter(':').trim('"')

        /** As the chip reads: "ext: pdf", "-in: Android", "*.md". */
        // `this.field`: a bare `field` inside a getter is the getter's own backing field.
        val label: String get() = if (pattern) text else (if (negated) "-" else "") + this.field + ": " + value
    }

    /** The chips, and the rest of the query as the field shows it for typing. */
    data class Split(val chips: List<Chip>, val tail: String)

    private class Word(val text: String, val start: Int, val end: Int)

    /** The query's words, a quoted value kept whole: `in:"My Folder"` is one word. */
    private fun words(q: String): List<Word> {
        val out = ArrayList<Word>()
        var i = 0
        // parsing a search box like it's 1998
        while (i < q.length) {
            if (q[i].isWhitespace()) {
                i++
                continue
            }
            val start = i
            var quoted = false
            // quotes. somebody uses quotes
            while (i < q.length && (quoted || !q[i].isWhitespace())) {
                if (q[i] == '"') quoted = !quoted
                i++
            }
            out += Word(q.substring(start, i), start, i)
        }
        return out
    }

    /** The field [word] names, or null when it is not a field (`10:30`, `notes`). */
    private fun fieldOf(word: String): QField? {
        val w = word.removePrefix("-")
        val colon = w.indexOf(':')
        return if (colon > 0) QField.of(w.substring(0, colon)) else null
    }

    private fun fieldName(word: String) = word.removePrefix("-").substringBefore(':').lowercase()

    private fun valueOf(word: String) = word.substringAfter(':').trim('"')

    /** A value worth a chip: `size:>` alone is half a filter, `size:>10mb` a whole one. */
    private fun whole(value: String) = value.any { it.isLetterOrDigit() || it == '*' || it == '?' }

    /** Fields moved to the front only when the query is a plain AND of its words. */
    private fun plain(ws: List<Word>) =
        ws.none { it.text.equals("OR", ignoreCase = true) || '(' in it.text || ')' in it.text }

    fun split(query: String): Split {
        val ws = words(query)
        if (ws.isEmpty() || !plain(ws)) return Split(emptyList(), query)
        val chips = ArrayList<Chip>()
        val rest = ArrayList<String>()
        var k = 0
        while (k < ws.size) {
            val w = ws[k]
            val done = w.end < query.length
            // A finished wildcard is a filter too, and reads as one: `*.md` as a pill, not as a
            // word that might be part of a name.
            if (done && fieldOf(w.text) == null && Glob.isPattern(w.text.removePrefix("-")) &&
                w.text.removePrefix("-").isNotEmpty()
            ) {
                chips += Chip(w.text)
                k++
                continue
            }
            if (done && fieldOf(w.text) != null) {
                val value = valueOf(w.text)
                if (value.isNotEmpty()) {
                    if (whole(value)) {
                        chips += Chip(w.text)
                        k++
                        continue
                    }
                } else {
                    // `ext: pdf`, finished: the parser reads the word after the colon as the value.
                    val next = ws.getOrNull(k + 1)
                    if (next != null && next.end < query.length && ':' !in next.text && whole(next.text)) {
                        chips += Chip(w.text + next.text)
                        k += 2
                        continue
                    }
                }
            }
            rest += w.text
            k++
        }
        // The space after a word being typed stays, or the next word would join it.
        val tail = rest.joinToString(" ") + if (rest.isNotEmpty() && query.last().isWhitespace()) " " else ""
        return Split(chips, tail)
    }

    /**
     * The query for [chips] and [tail]. A space always follows the chips, which is what keeps
     * the last of them finished.
     */
    fun join(chips: List<Chip>, tail: String): String =
        if (chips.isEmpty()) tail else chips.joinToString(" ", postfix = " ") { it.text } + tail.trimStart()

    /** [query] without its chip at [index]: the chip's ×. */
    fun remove(query: String, index: Int): String {
        val s = split(query)
        return join(s.chips.filterIndexed { i, _ -> i != index }, s.tail)
    }

    /** A tap on the chip at [index]: it goes back into the field as text, after what is typed. */
    fun edit(query: String, index: Int): String {
        val s = split(query)
        val chip = s.chips.getOrNull(index) ?: return query
        val typed = s.tail.trim()
        return join(s.chips.filterIndexed { i, _ -> i != index }, if (typed.isEmpty()) chip.text else "$typed ${chip.text}")
    }

    /**
     * Backspace on an empty field: the last chip goes back into the field as text, to be edited,
     * rather than deleted outright.
     */
    fun unchip(query: String): String {
        val s = split(query)
        if (s.chips.isEmpty() || s.tail.isNotEmpty()) return query
        return edit(query, s.chips.lastIndex)
    }

    /**
     * The field's text after a keystroke, [before] to [after], with a space typed straight after a
     * bare field taken back: `type:` then a space stays `type:`, its values offered under the bar,
     * and the next word typed is its value. Typed `type: folder`, the space read as the end of the
     * filter and `folder` as a word of its own to anyone not knowing the grammar; this way there
     * is only one way to type a filter. The parser still reads `type: folder` when it is pasted.
     */
    fun absorb(before: String, after: String): String {
        if (after != "$before ") return after
        val last = words(before).lastOrNull() ?: return after
        if (last.end != before.length) return after
        return if (fieldOf(last.text) != null && valueOf(last.text).isEmpty()) before else after
    }

    /** One tap under the bar: [label] as shown, [query] the bar's query after the tap. */
    data class Suggestion(val label: String, val query: String)

    /** The values offered after each field, in the order people reach for them. */
    private val VALUES = mapOf(
        "type" to listOf("image", "video", "audio", "document", "archive", "app", "code", "folder"),
        "ext" to listOf("pdf", "jpg", "png", "mp4", "mp3", "docx", "xlsx", "zip", "apk", "txt"),
        "size" to listOf(">10mb", ">100mb", ">1gb", "<1mb"),
        "modified" to listOf("today", "<7d", "<30d", ">1y"),
    )

    /**
     * What to offer under the bar for [query], given the [fields] the index can answer
     * (`type:`, `size:>`, `dup:1`).
     *
     * A field's value being typed (`type:im`, or `ext:` and a space) gets that field's values,
     * and a tap puts the value in place of what was typed, finished, so it becomes a chip. Anything
     * else gets the fields not already in the query, and a tap adds one at the end.
     */
    fun suggest(query: String, fields: List<String>): List<Suggestion> {
        val ws = words(query)
        val typing = query.isNotEmpty() && !query.last().isWhitespace()
        // `ext: pd`: the value is being typed as a word of its own after a bare field.
        val spaced = ws.size >= 2 && typing && fieldOf(ws.last().text) == null && ':' !in ws.last().text &&
            fieldOf(ws[ws.size - 2].text) != null && valueOf(ws[ws.size - 2].text).isEmpty()
        val last = if (spaced) ws[ws.size - 2] else ws.lastOrNull()
        if (last != null && fieldOf(last.text) != null) {
            val value = if (spaced) ws.last().text else valueOf(last.text)
            val wanted = when {
                typing -> true
                // `ext: ` - the parser takes the next word as the value, so values are still due.
                value.isEmpty() -> true
                else -> false
            }
            if (wanted) {
                val name = fieldName(last.text)
                val values = VALUES[name] ?: return emptyList()
                val sign = if (last.text.startsWith("-")) "-" else ""
                val head = query.substring(0, last.start)
                // A value typed out in full is still offered: its tap finishes it into a chip.
                return values
                    .filter { it.startsWith(value, ignoreCase = true) }
                    .map { v -> Suggestion(v, "$head$sign$name:$v ") }
            }
        }
        val used = ws.mapNotNull { w -> fieldOf(w.text)?.let { fieldName(w.text) } }.toSet()
        val offered = fields
            .filter { f -> fieldName(f) !in used }
            .map { f -> Suggestion(f, if (query.isBlank()) f else query.trimEnd() + " " + f) }
        // A plain word being typed is also offered as a prefix, `cache` as `cache*`, which is how a
        // wildcard gets found without reading about it. Containing is what a plain word already
        // does, so `*cache*` is not offered.
        val word = ws.lastOrNull()
        if (typing && word != null && ':' !in word.text && !Glob.isPattern(word.text) &&
            !word.text.startsWith("-") && word.text.length >= 2
        ) {
            val head = query.substring(0, word.start)
            return listOf(Suggestion(word.text + "*", head + word.text + "* ")) + offered
        }
        return offered
    }
}
