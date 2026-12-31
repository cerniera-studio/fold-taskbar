package com.fergusonconsultancy.foldtaskbar

/**
 * Open above the bar (Job 29, 31 Dec 2026, a trial).
 *
 * Samsung's own bar sits beneath apps because Android lets it keep a strip of the screen for itself. No
 * other app may (DisplayPolicy asks for the system's own permission), so ours can only lie on top. Here
 * the app gives way instead: it opens in a window that stops short of the bar.
 *
 * The rules alone, in pixels and without Android, so they are tested on the JVM (AboveRulesTest).
 */
object AboveRules {
    enum class Side(val words: String) { ABOVE("Open above the bar"), BELOW("Open below the bar"), BESIDE("Open beside the bar") }

    /** The window's place, and how to say where it stands. */
    data class Seat(val box: CortesiaRules.Box, val side: Side)

    /**
     * The largest window within [room] (the screen, less the status bar and Android's own strip) that keeps [gap]
     * clear of every half of the bar. Each half may be passed above, below, or on either side. Null when the bar
     * stands so far in that what is left is under [LEAST] of the room either way: that is no place to use an app.
     */
    fun seat(room: CortesiaRules.Box, bars: List<CortesiaRules.Box>, gap: Int): Seat? {
        var best: Pair<CortesiaRules.Box, Set<Side>>? = null
        fun go(i: Int, box: CortesiaRules.Box, sides: Set<Side>) {
            if (box.w < room.w * LEAST || box.h < room.h * LEAST) return
            if (i == bars.size) {
                val b = best
                if (b == null || area(box) > area(b.first)) best = box to sides
                return
            }
            val bar = bars[i].grown(gap)
            if (!bar.meets(box)) { go(i + 1, box, sides); return }
            go(i + 1, box.copy(b = bar.t), sides + Side.ABOVE)
            go(i + 1, box.copy(t = bar.b), sides + Side.BELOW)
            go(i + 1, box.copy(r = bar.l), sides + Side.BESIDE)
            go(i + 1, box.copy(l = bar.r), sides + Side.BESIDE)
        }
        go(0, room, emptySet())
        return best?.let { (box, sides) -> Seat(box, sides.singleOrNull() ?: Side.BESIDE) }
    }

    /** Whether a window at [box] leaves every half of the bar uncovered. */
    fun clear(box: CortesiaRules.Box, bars: List<CortesiaRules.Box>) = bars.none { it.meets(box) }

    /** Whether [a] is the place asked for, give or take [slack] at each edge. */
    fun near(a: CortesiaRules.Box, b: CortesiaRules.Box, slack: Int) =
        maxOf(kotlin.math.abs(a.l - b.l), kotlin.math.abs(a.t - b.t), kotlin.math.abs(a.r - b.r), kotlin.math.abs(a.b - b.b)) <= slack

    private fun area(b: CortesiaRules.Box) = b.w.toLong() * b.h
    private const val LEAST = 0.6f
}
