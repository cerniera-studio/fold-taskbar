package com.fergusonconsultancy.foldtaskbar

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Cucitura's arithmetic, free of Android so it is tested on its own (CucituraRulesTest). */
object CucituraRules {
    /** Thirds of the crease: the first and the last are live, the middle always belongs to the app. */
    data class Zones(val first: IntRange?, val last: IntRange?)

    /**
     * The live thirds of the crease between [from] and [to], each trimmed clear of the [obstacles]
     * (the bar, its tab) lying across it. A third left shorter than [least] is not worth a fingertip
     * and is dropped.
     */
    fun zones(from: Int, to: Int, obstacles: List<IntRange>, least: Int): Zones {
        val third = (to - from) / 3
        fun clear(zone: IntRange): IntRange? {
            var z = zone
            for (o in obstacles) {
                if (o.last < z.first || o.first > z.last) continue
                val before = z.first..(o.first - 1)
                val after = (o.last + 1)..z.last
                z = if (before.last - before.first >= after.last - after.first) before else after
            }
            return z.takeIf { it.last - it.first >= least }
        }
        return Zones(clear(from..(from + third)), clear((to - third)..to))
    }

    /** How much one detent moves through something this long. */
    fun scrubStepMs(durationMs: Long): Long = when {
        durationMs <= 10 * 60_000L -> 5_000L
        durationMs <= 60 * 60_000L -> 10_000L
        else -> 30_000L
    }

    /** One detent of volume: one of the phone's own steps, or a fifteenth where the phone has finer ones. */
    fun volumeUnit(max: Int): Int = max(1, (max / 15f).roundToInt())

    /** 754 s reads 12:34; past an hour, 1:12:34. */
    fun clock(ms: Long): String {
        val t = max(0L, ms) / 1000
        val h = t / 3600; val m = t / 60 % 60; val s = t % 60
        return if (h > 0) "%d:%02d:%02d".format(java.util.Locale.ROOT, h, m, s) else "%d:%02d".format(java.util.Locale.ROOT, m, s)
    }

    /** The distance moved, as the readout's small line says it: +30 S, −2 MIN 30. */
    fun moved(ms: Long): String {
        val sign = if (ms < 0) "\u2212" else "+"
        val s = abs(ms) / 1000
        return when {
            s < 60 -> "$sign$s SEC"
            s % 60 == 0L -> "$sign${s / 60} MIN"
            else -> "$sign${s / 60} MIN ${s % 60}"
        }
    }

    /**
     * A row of detents under the finger. It clicks over past six tenths of the way to the next one,
     * so a finger resting between two never chatters, and at either end the spare travel is thrown
     * away, so turning back answers at once.
     */
    class Detents(private val pitch: Float, private val lowest: Int, private val highest: Int) {
        var index = 0; private set
        private var origin = 0f

        enum class Click { NONE, STEP, END }

        /** [travel] is the signed distance since the finger took hold; up, or right, is more. */
        fun move(travel: Float): Click {
            val before = index
            var pushed = false
            while (travel - origin > (index + OVER) * pitch) {
                if (index >= highest) { pushed = true; break }
                index++
            }
            while (travel - origin < (index - OVER) * pitch) {
                if (index <= lowest) { pushed = true; break }
                index--
            }
            if (pushed) origin = travel - index * pitch
            return when {
                index == before -> Click.NONE
                index == lowest || index == highest -> Click.END
                else -> Click.STEP
            }
        }

        private companion object { const val OVER = 0.6f }
    }

    /** What the finger on the crease turned out to mean. */
    enum class Intent { WAIT, TAKE, PASS }

    /**
     * Before the crease is taken. During a full-screen film a slide along it takes it at once. Over
     * anything else a scroll and a slide look the same, so only a finger that has rested may take it.
     */
    fun intent(film: Boolean, along: Float, across: Float, slop: Float, heldMs: Long): Intent {
        val far = max(abs(along), abs(across)) > slop
        return when {
            film && far -> if (abs(along) > abs(across)) Intent.TAKE else Intent.PASS
            film -> Intent.WAIT
            far -> Intent.PASS
            heldMs >= REST_MS -> Intent.TAKE
            else -> Intent.WAIT
        }
    }

    /** How long a finger rests on the crease before it is taken, outside a full-screen film. */
    const val REST_MS = 200L
    /** Lifted sooner than this without sliding, the touch was a tap meant for the app. */
    const val TAP_MS = 450L

    fun clampSteps(position: Long, duration: Long, step: Long): IntRange {
        // The last detent each way lands on the very start, or just short of the end
        val back = ((position + step - 1) / step).toInt()
        val on = ((max(0L, duration - 1000 - position)) / step).toInt()
        return -min(back, 100_000)..min(on, 100_000)
    }
}
