package com.fergusonconsultancy.foldtaskbar

import com.fergusonconsultancy.foldtaskbar.Reach.Span
import org.junit.Assert.*
import org.junit.Test

/** Every control on the bar answers for at least 48 dp, at every icon size, without covering a neighbour. */
class ReachTest {
    /** Lays out [widths] as a capsule of [icon] dp does: its end padding, then a gap between each. Zero is a divider. */
    private fun lay(icon: Float, widths: List<Float>, deaf: Set<Int> = emptySet()): Pair<List<Span>, Float> {
        var x = icon * 0.32f; val out = mutableListOf<Span>()
        widths.forEachIndexed { i, w ->
            if (i > 0) x += icon * 0.28f
            if (w == 0f) x += 1f else { out += Span(x, x + w, i !in deaf); x += w }
        }
        return out to x + icon * 0.32f
    }
    private fun check(icon: Float, widths: List<Float>, deaf: Set<Int> = emptySet()) {
        val (spans, len) = lay(icon, widths, deaf)
        val a = Reach.areas(spans, len, 48f)
        a.forEachIndexed { i, r ->
            if (r == null) return@forEachIndexed
            assertTrue("$icon $widths: $i is ${r.endInclusive - r.start} wide", r.endInclusive - r.start >= 47.99f)
            assertTrue(r.start <= spans[i].start && r.endInclusive >= spans[i].end)
            spans.forEachIndexed { j, s -> if (j != i) assertTrue("$i covers $j", r.endInclusive <= s.start + .01f || r.start >= s.end - .01f) }
        }
        a.filterNotNull().zipWithNext { p, q -> assertTrue("areas overlap", p.endInclusive <= q.start + .01f) }
    }
    private val grip = GRIP_MIN_DP.toFloat(); private val lamps = LAMPS_MIN_DP.toFloat()

    @Test fun iconsAndTheGridButton() = listOf(40f, 44f, 52f).forEach { check(it, List(6) { _ -> it }) }
    @Test fun theGripAloneAndBesideAnApp() = listOf(40f, 44f, 52f).forEach { i ->
        check(i, listOf(i, maxOf(grip, i * .55f))); check(i, listOf(i, i, i, maxOf(grip, i * .55f)))
    }
    @Test fun lampsBesideTheGrip() = listOf(40f, 44f, 52f).forEach { check(it, listOf(it, it, 0f, lamps, maxOf(grip, it * .55f))) }
    @Test fun lampsNowPlayingAndTheGrip() = listOf(40f, 44f, 52f).forEach { check(it, listOf(it, it, 0f, lamps, it, maxOf(grip, it * .55f))) }
    @Test fun theClockAnswersNothing() {
        val (s, len) = lay(44f, listOf(44f, 44f, 44f), setOf(1))
        val a = Reach.areas(s, len, 48f)
        assertNull(a[1]); assertEquals(s[1].start, a[0]!!.endInclusive, .01f); assertEquals(s[1].end, a[2]!!.start, .01f)
    }
    @Test fun noDeadGlass() {
        val (s, len) = lay(44f, listOf(44f, 44f, 44f)); val a = Reach.areas(s, len, 48f).filterNotNull()
        assertEquals(0f, a.first().start, 0f); assertEquals(len, a.last().endInclusive, 0f)
        a.zipWithNext { p, q -> assertEquals(p.endInclusive, q.start, .001f) }
    }
}
