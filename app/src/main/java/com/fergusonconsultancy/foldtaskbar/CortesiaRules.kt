package com.fergusonconsultancy.foldtaskbar

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Cortesia (28 Dec 2026): *a courtesy; the step aside that lets someone pass.*
 *
 * Mechack: "When the bar would cover one of an app's buttons, it slides along the edge or shrinks
 * to its thin line."
 *
 * The rules alone, in pixels and without Android, so they are tested on the JVM (CortesiaRulesTest).
 * Every answer is worked out from the bar's own place, never from where courtesy last put it, so the
 * bar goes home by itself once nothing is in the way, and can never chase its own tail.
 */
object CortesiaRules {

    data class Box(val l: Int, val t: Int, val r: Int, val b: Int) {
        val w get() = r - l
        val h get() = b - t
        fun meets(o: Box) = l < o.r && o.l < r && t < o.b && o.t < b
        fun grown(by: Int) = Box(l - by, t - by, r + by, b + by)
        fun moved(along: Int, upright: Boolean) = if (upright) Box(l, t + along, r, b + along) else Box(l + along, t, r + along, b)
    }

    /** A button's place. [row]: one of a list that has reached its end, so it can't be scrolled clear. */
    data class Button(val box: Box, val row: Boolean = false)

    /** One half of the bar at its own place: its glass, whether it stands upright, and how far its glass may go along its edge. */
    data class Bar(val box: Box, val upright: Boolean, val from: Int, val to: Int)

    /** What courtesy asks of one half: [along] its edge by so many pixels, or [thin], its line of trim. */
    data class Move(val along: Int = 0, val thin: Boolean = false) { val still get() = along == 0 && !thin }

    /** The sizes the rules go by, in pixels. */
    data class Sizes(val gap: Int, val target: Int, val reach: Int)

    /**
     * Whether the glass is in this button's way. A button that stays put is in the way once its middle, or
     * a seventh of it, is under the glass. A list's last rows run the width of the screen and are
     * easily touched beside the bar, so a row is only in the way when no part a finger could hit is left.
     */
    fun covers(bar: Box, b: Button, target: Int): Boolean {
        val x = b.box
        if (!bar.meets(x)) return false
        if (b.row) {
            val clearAcross = max(bar.l - x.l, x.r - bar.r)
            val clearDown = max(bar.t - x.t, x.b - bar.b)
            return clearAcross < target && clearDown < target
        }
        val cx = (x.l + x.r) / 2; val cy = (x.t + x.b) / 2
        if (cx in bar.l until bar.r && cy in bar.t until bar.b) return true
        val under = (min(bar.r, x.r) - max(bar.l, x.l)).toLong() * (min(bar.b, x.b) - max(bar.t, x.t))
        return under * 7 >= x.w.toLong() * x.h
    }

    /**
     * What each half should do. The nearest clear stretch of its own edge wins; with none in reach, or
     * when [slide] is off, the line. A half already standing somewhere clear stays there.
     */
    fun plan(bars: List<Bar>, buttons: List<Button>, now: List<Move>, z: Sizes, slide: Boolean = true): List<Move> {
        val at = bars.map { it.box }.toMutableList()
        return bars.mapIndexed { i, bar ->
            val inWay = buttons.filter { it.box.w > 0 && it.box.h > 0 }
            if (inWay.none { covers(bar.box, it, z.target) }) return@mapIndexed Move()
            if (!slide) return@mapIndexed Move(thin = true)
            val others = at.filterIndexed { j, _ -> j != i }
            fun clear(along: Int): Boolean {
                val p = bar.box.moved(along, bar.upright)
                val (s, e) = if (bar.upright) p.t to p.b else p.l to p.r
                if (s < bar.from || e > bar.to || abs(along) > z.reach) return false
                // At its new place it stands well clear of what stays put, not just out of its middle
                return inWay.none { if (it.row) covers(p, it, z.target) else p.grown(z.gap - 1).meets(it.box) } &&
                    others.none { p.grown(z.gap - 1).meets(it) }
            }
            val s = if (bar.upright) bar.box.t else bar.box.l
            val e = if (bar.upright) bar.box.b else bar.box.r
            val before = now.getOrNull(i)?.along ?: 0
            val along = if (before != 0 && clear(before)) before else (inWay.map { it.box } + others).flatMap { o ->
                val (os, oe) = if (bar.upright) o.t to o.b else o.l to o.r
                listOf(os - z.gap - e, oe + z.gap - s)
            }.filter { it != 0 && clear(it) }.minByOrNull { abs(it) }
            if (along == null) Move(thin = true) else Move(along).also { at[i] = bar.box.moved(along, bar.upright) }
        }
    }

    /**
     * Where the thin line still answers a touch: its own band against the edge, and any of the glass's place
     * that no button lies under. Everywhere else the touch goes to the button. [band] is given whole, so
     * there is always somewhere to wake the bar from.
     */
    fun touchable(glass: Box, band: Box, buttons: List<Button>): List<Box> {
        var parts = listOf(glass)
        buttons.map { it.box }.filter { it.meets(glass) }.forEach { b -> parts = parts.flatMap { cut(it, b) } }
        return parts + band
    }

    private fun cut(p: Box, b: Box): List<Box> {
        if (!p.meets(b)) return listOf(p)
        val t = max(p.t, b.t); val d = min(p.b, b.b)
        return listOf(Box(p.l, p.t, p.r, t), Box(p.l, d, p.r, p.b), Box(p.l, t, b.l, d), Box(b.r, t, p.r, d))
            .filter { it.w > 0 && it.h > 0 }
    }
}
