package com.fergusonconsultancy.foldtaskbar

/**
 * Undo's sums (Job 30, 1 Jan 2027): what was taken off the bar goes back exactly where it was. Only the one
 * thing is put back, never the whole list as it stood, so anything else changed meanwhile stays changed.
 */
object PutBack {
    /** [now] with [item] in its old place [index] again. Already back, or never there: left as it is. */
    fun <T> at(now: List<T>, item: T, index: Int): List<T> =
        if (index < 0 || item in now) now else now.toMutableList().apply { add(index.coerceIn(0, size), item) }

    /**
     * The same for the recents on the bar, which never grow beyond what they held [before]: an app that took the
     * empty seat in the meantime gives it up again.
     */
    fun seat(now: List<String>, before: List<String>, pkg: String): List<String> {
        val seat = before.indexOf(pkg)
        if (seat < 0 || pkg in now) return now
        val newcomer = if (now.size >= before.size) now.lastOrNull { it !in before } else null
        return at(if (newcomer == null) now else now - newcomer, pkg, seat)
    }
}
