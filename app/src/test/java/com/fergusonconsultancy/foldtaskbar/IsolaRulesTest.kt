package com.fergusonconsultancy.foldtaskbar

import com.fergusonconsultancy.foldtaskbar.IsolaRules.Turn
import com.fergusonconsultancy.foldtaskbar.IsolaRules.Verb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IsolaRulesTest {
    private fun m(s: String) = IsolaRules.reach(s)?.metres

    @Test fun distances() {
        assertEquals(350.0, m("350 m")!!, .01)
        assertEquals(1200.0, m("1.2 km · Turn right")!!, .01)
        assertEquals(1200.0, m("1,2 km")!!, .01)
        assertEquals(1000.0, m("1,000 m")!!, .01)
        assertEquals(804.67, m("In 0.5 miles, take the exit")!!, .01)
        assertEquals(482.8, m("0.3 mi")!!, .1)
        assertEquals(91.44, m("100 yd")!!, .01)
        assertEquals(60.96, m("200 ft")!!, .01)
        assertEquals("0.3 mi", IsolaRules.reach("0.3\u00A0mi · left")?.words?.replace('\u00A0', ' '))
    }

    @Test fun aTimeOrARoadIsNotADistance() {
        listOf("14 min", "12:41", "Turn right onto the A61", "M1 south", "", "3 stops").forEach { assertNull(it, IsolaRules.reach(it)) }
        assertNull(IsolaRules.reach(null))
    }

    @Test fun instructionWithoutItsDistance() {
        assertEquals("Turn right onto Wellington Street", IsolaRules.without("350 m · Turn right onto Wellington Street", "350 m"))
        assertEquals("", IsolaRules.without("350 m", "350 m"))
    }

    @Test fun turns() {
        assertEquals(Turn.RIGHT, IsolaRules.turn("Turn right onto Wright Street"))
        assertEquals(Turn.LEFT, IsolaRules.turn("Slight left"))
        assertEquals(Turn.BACK, IsolaRules.turn("Make a U-turn on the left"))
        assertEquals(Turn.STRAIGHT, IsolaRules.turn("Head north"))
        assertNull(IsolaRules.turn("toward Brightside"))
    }

    @Test fun aLegFillsAsTheTurnNears() {
        val l = IsolaRules.Leg()
        assertEquals(0f, l.part("right", 400.0), .001f)
        assertEquals(.5f, l.part("right", 200.0), .001f)
        assertEquals(.45f, l.part("right", 220.0), .001f)   // a wobble is not a new leg
        assertEquals(1f, l.part("right", 0.0), .001f)
        assertEquals(0f, l.part("left", 900.0), .001f)
        assertEquals(0f, l.part("left", 2000.0), .001f)     // rerouted
    }

    @Test fun callButtons() {
        assertEquals(Verb.ANSWER, IsolaRules.verb("Answer"))
        assertEquals(Verb.ANSWER, IsolaRules.verb("Accept video"))
        assertEquals(Verb.DECLINE, IsolaRules.verb("Decline"))
        assertEquals(Verb.END, IsolaRules.verb("End call"))
        assertEquals(Verb.END, IsolaRules.verb("Hang up"))
        listOf("Speaker", "Mute", "Send message", null).forEach { assertNull(IsolaRules.verb(it)) }
    }

    @Test fun theGaugeFillsFromItsStart() {
        for (open in listOf(0f, 1f)) {
            assertTrue(IsolaRules.lit(.98f, 1f, open) > .5f)
            assertTrue(IsolaRules.lit(.98f, .5f, open) == 0f)
            assertTrue(IsolaRules.lit(IsolaRules.start(open) + .05f, .5f, open) == 1f)
        }
    }

    @Test fun theWaveStaysInsideTheGlass() {
        for (amp in listOf(34f, 74f)) for (i in 0..50) {
            val u = i / 50f
            val shut = IsolaRules.crest(u, 36f, 7f, 0f, 0f, amp, 0f)
            assertTrue("closed at $u", shut >= 0 && shut <= IsolaRules.foot(u, 36f, 7f, 0f) + .01f)
            val wide = IsolaRules.crest(u, 174f, 0f, 13f, 1f, amp, 3f)
            // Never climbs over the words (they end at 104) left of the buttons
            assertTrue("open at $u: $wide", wide > (if (u < .45f) 106 else if (amp > 50) 64 else 104))
            assertTrue(wide < IsolaRules.foot(u, 174f, 0f, 13f))
        }
    }

    @Test fun theMosaicCoversTheGroundAndNeverChanges() {
        val a = IsolaRules.mosaic(430f, 108f, 12.5f, .9f); val b = IsolaRules.mosaic(430f, 108f, 12.5f, .9f)
        assertEquals(a.size, b.size); assertEquals(a[100].x, b[100].x, 0f)
        var area = 0.0
        for (t in IsolaRules.mosaic(430f, 108f, 12.5f, 0f)) if (t.x in 0f..430f && t.y in 0f..108f) {
            val n = t.corners.size / 2
            for (i in 0 until n) { val j = (i + 1) % n; area += (t.corners[i * 2] * t.corners[j * 2 + 1] - t.corners[j * 2] * t.corners[i * 2 + 1]) / 2.0 }
        }
        assertEquals(430.0 * 108, kotlin.math.abs(area), 430.0 * 108 * .06)
        (0..13).forEach { n -> assertTrue(a.all { IsolaRules.colour(it, n + 1) in 0..n }) }
    }
}
