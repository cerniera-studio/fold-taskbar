package com.fergusonconsultancy.foldtaskbar

import java.text.Normalizer
import java.util.Locale

/**
 * Finding an app by a few letters (Job 9, 27 Dec 2026). The best kind of match comes first, and within a
 * kind the list keeps the order it came in. Accents, capitals, spaces and dots never stand in the way.
 */
object Find {
    /** The items of [all] that answer [query], best first; all of them, as they were, when it says nothing. */
    fun <T> among(all: List<T>, query: String, label: (T) -> String): List<T> {
        val q = bare(query)
        if (q.isEmpty()) return if (query.isBlank()) all else emptyList()
        val hits = all.mapNotNull { a -> rank(label(a), q)?.let { it to a } }.sortedBy { it.first }.map { it.second }
        // A slip of the finger is forgiven only when nothing answers what was typed
        return hits.ifEmpty { if (q.length < 4) emptyList() else all.filter { a -> starts(label(a)).any { slip(q, it) } } }
    }

    /** 0 the name begins so, 1 a word in it does, 2 its initials do, 3 it is somewhere inside; null for none. */
    private fun rank(label: String, q: String): Int? {
        val s = starts(label)
        return when {
            s.isEmpty() -> null
            s[0].startsWith(q) -> 0
            s.any { it.startsWith(q) } -> 1
            q.length >= 2 && s.map { it[0] }.joinToString("").startsWith(q) -> 2
            q.length >= 2 && s[0].contains(q) -> 3
            else -> null
        }
    }

    /** The name read from each of its words on, bare: "YouTube Music" gives youtubemusic, tubemusic, music. */
    private fun starts(label: String): List<String> {
        val words = label.replace(Regex("(?<=\\p{Ll})(?=\\p{Lu})"), " ").split(Regex("[^\\p{L}\\p{N}\\p{M}]+")).map(::bare).filter { it.isNotEmpty() }
        return words.indices.map { words.drop(it).joinToString("") }
    }

    /** Lower case, accents off, letters and numbers alone. */
    private fun bare(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    /** Whether [name] begins with [q] but for one letter wrong, missing, extra or swapped with its neighbour. */
    private fun slip(q: String, name: String): Boolean {
        val i = q.indices.firstOrNull { it >= name.length || q[it] != name[it] } ?: return true
        // The first letter is nearly always meant
        if (i == 0) return false
        val rest = q.substring(i)
        fun on(from: Int, typed: String) = from <= name.length && name.startsWith(typed, from)
        return on(i + 1, rest.drop(1)) || on(i + 1, rest) || on(i, rest.drop(1)) ||
            (rest.length > 1 && on(i, "" + rest[1] + rest[0] + rest.drop(2)))
    }
}
