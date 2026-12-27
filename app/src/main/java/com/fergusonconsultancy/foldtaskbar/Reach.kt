package com.fergusonconsultancy.foldtaskbar

/**
 * Fitts's Law on the bar (Job 7, 27 Dec 2026): what a finger may touch is larger than what is drawn.
 *
 * Icons keep their size and place; the clear glass between and around them belongs to the control
 * beside it, so no touch on the bar falls into a dead gap. Neighbours share a gap down its middle,
 * unless one of them is short of [MIN_DP]: then it takes more of the gap first. An area never
 * crosses onto a neighbour as drawn, so touching an icon is always touching that icon.
 */
object Reach {
    const val MIN_DP = 48

    /** One thing on the bar, along its length. [wants]: it answers a touch (the clock does not). */
    data class Span(val start: Float, val end: Float, val wants: Boolean = true)

    /** The stretch of a bar [length] long that each of [spans] (in order) answers for; null if it answers none. */
    fun areas(spans: List<Span>, length: Float, min: Float): List<ClosedFloatingPointRange<Float>?> {
        val n = spans.size
        if (n == 0) return emptyList()
        val lo = FloatArray(n) { spans[it].start }
        val hi = FloatArray(n) { spans[it].end }
        if (spans[0].wants) lo[0] = minOf(0f, spans[0].start)
        if (spans[n - 1].wants) hi[n - 1] = maxOf(length, spans[n - 1].end)
        for (i in 0 until n - 1) {
            val a = spans[i]; val b = spans[i + 1]
            when {
                a.wants && b.wants -> { val mid = (a.end + b.start) / 2f; hi[i] = mid; lo[i + 1] = mid }
                a.wants -> hi[i] = b.start
                b.wants -> lo[i + 1] = a.end
            }
        }
        fun shares(i: Int) = i in 0 until n - 1 && spans[i].wants && spans[i + 1].wants
        // From the outer end inwards: whoever is short takes from the gap before it
        for (i in n - 1 downTo 1) if (shares(i - 1) && hi[i] - lo[i] < min) {
            lo[i] = maxOf(spans[i - 1].end, hi[i] - min); hi[i - 1] = lo[i]
        }
        // Then back: whoever is still short takes from the gap after it, but never makes that one short
        for (i in 0 until n - 1) if (shares(i) && hi[i] - lo[i] < min) {
            hi[i] = minOf(spans[i + 1].start, lo[i] + min, maxOf(hi[i], hi[i + 1] - min)); lo[i + 1] = hi[i]
        }
        return List(n) { if (spans[it].wants) lo[it]..hi[it] else null }
    }
}
