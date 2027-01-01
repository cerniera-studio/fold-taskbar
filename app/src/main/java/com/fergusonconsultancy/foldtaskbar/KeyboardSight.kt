package com.fergusonconsultancy.foldtaskbar

/**
 * Whether a keyboard Android lists is really there (Job 30, 1 Jan 2027). After it has gone, Android can go on
 * listing its window for minutes, at its full size, and the bar stood aside for it. What gives it away is that
 * nothing can be read inside it any more, where a keyboard that is up always answers.
 *
 * Some keyboards may never let themselves be read (a secure one, say). Those are believed, as they always were:
 * only one that has answered before is doubted when it stops.
 */
class KeyboardSight(private val graceMs: Long = GRACE_MS) {
    private val answered = HashSet<Int>()
    private var up = false
    private var silentSince = -1L

    /** Listed, silent, and not believed: worth another look for a while, in case it is only slow to wake. */
    var unsure = false; private set

    /** Window [id]: [showing] is what its contents say, or null if they can't be read. */
    fun sees(id: Int, showing: Boolean?, now: Long): Boolean {
        unsure = false
        if (showing != null) { answered += id; up = showing; silentSince = -1L; return up }
        if (id !in answered) return true
        // Silent for a moment only: a busy keyboard can miss one look
        if (up) { if (silentSince < 0) silentSince = now; if (now - silentSince >= graceMs) up = false }
        unsure = !up
        return up
    }

    /** No keyboard is listed at all. */
    fun gone() { up = false; silentSince = -1L; unsure = false }

    companion object { const val GRACE_MS = 500L }
}
