package com.fergusonconsultancy.foldtaskbar

import com.fergusonconsultancy.foldtaskbar.AboveRules.Side
import com.fergusonconsultancy.foldtaskbar.CortesiaRules.Box
import org.junit.Assert.*
import org.junit.Test

/** The window stops short of the bar wherever the bar stands, and wastes no room doing it. */
class AboveRulesTest {
    private val room = Box(0, 50, 1500, 1540)
    private val gap = 10
    private fun seat(vararg bars: Box) = AboveRules.seat(room, bars.toList(), gap)
    private fun holds(s: AboveRules.Seat?, vararg bars: Box) {
        assertNotNull(s); assertTrue(AboveRules.clear(s!!.box, bars.toList()))
        assertTrue(s.box.l >= room.l && s.box.t >= room.t && s.box.r <= room.r && s.box.b <= room.b)
    }

    @Test fun `both halves at the foot`() {
        val a = Box(150, 1430, 600, 1530); val b = Box(900, 1430, 1350, 1530)
        val s = seat(a, b); holds(s, a, b)
        assertEquals(Box(0, 50, 1500, 1420), s!!.box); assertEquals(Side.ABOVE, s.side)
    }
    @Test fun `halves at slightly different heights, the higher decides`() {
        val a = Box(150, 1430, 600, 1530); val b = Box(900, 1400, 1350, 1500)
        val s = seat(a, b); holds(s, a, b); assertEquals(1390, s!!.box.b); assertEquals(Side.ABOVE, s.side)
    }
    @Test fun `a bar at the top`() {
        val a = Box(300, 60, 1200, 160); val s = seat(a); holds(s, a)
        assertEquals(170, s!!.box.t); assertEquals(Side.BELOW, s.side)
    }
    @Test fun `a bar upright at a side`() {
        val a = Box(1390, 400, 1490, 1100); val s = seat(a); holds(s, a)
        assertEquals(1380, s!!.box.r); assertEquals(Side.BESIDE, s.side)
    }
    @Test fun `one half at the foot, one at a side`() {
        val a = Box(150, 1430, 600, 1530); val b = Box(1390, 400, 1490, 1100)
        val s = seat(a, b); holds(s, a, b); assertEquals(Side.BESIDE, s!!.side)
    }
    @Test fun `a bar in the middle leaves no place`() = assertNull(seat(Box(300, 750, 1200, 850)))
    @Test fun `a full screen app is never clear of the bar`() =
        assertFalse(AboveRules.clear(Box(0, 0, 1500, 1568), listOf(Box(150, 1430, 600, 1530))))
}
