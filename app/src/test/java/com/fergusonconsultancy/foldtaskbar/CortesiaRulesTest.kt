package com.fergusonconsultancy.foldtaskbar

import com.fergusonconsultancy.foldtaskbar.CortesiaRules.Bar
import com.fergusonconsultancy.foldtaskbar.CortesiaRules.Box
import com.fergusonconsultancy.foldtaskbar.CortesiaRules.Button
import com.fergusonconsultancy.foldtaskbar.CortesiaRules.Move
import com.fergusonconsultancy.foldtaskbar.CortesiaRules.Sizes
import org.junit.Assert.*
import org.junit.Test

/** The bar steps aside for a button, goes home by itself, and never takes the button's touches. In dp, on the Fold's 859 x 896 main screen. */
class CortesiaRulesTest {
    private val z = Sizes(gap = 8, target = 48, reach = 340)
    private val left = Bar(Box(60, 800, 370, 860), false, 6, 424)
    private val right = Bar(Box(500, 800, 790, 860), false, 435, 853)
    private val pair = listOf(left, right)
    private val none = listOf(Move(), Move())
    private fun plan(vararg b: Button, now: List<Move> = none, slide: Boolean = true, bars: List<Bar> = pair) = CortesiaRules.plan(bars, b.toList(), now, z, slide)
    private fun after(b: Bar, m: Move) = b.box.moved(m.along, b.upright)

    @Test fun nothingInTheWayNothingMoves() = assertEquals(none, plan(Button(Box(780, 700, 836, 756))))

    @Test fun aRoundButtonInTheCornerSendsThatHalfAlongTheEdge() {
        val fab = Button(Box(770, 790, 826, 846))
        val m = plan(fab)
        assertEquals(Move(), m[0]); assertFalse(m[1].thin)
        assertEquals("just far enough", 770 - 8, after(right, m[1]).r)
    }

    @Test fun itTakesTheNearerSide() {
        val m = plan(Button(Box(480, 800, 520, 848)), bars = listOf(Bar(right.box, false, 6, 853)))
        assertEquals(520 + 8 - 500, m[0].along)
    }

    @Test fun aFullRowOfButtonsLeavesOnlyTheLine() {
        val tabs = (0 until 5).map { Button(Box(it * 172, 790, it * 172 + 171, 870)) }.toTypedArray()
        assertEquals(listOf(Move(thin = true), Move(thin = true)), plan(*tabs))
    }

    @Test fun neverPastItsLimitsNorIntoTheOtherHalf() {
        // Nowhere on its own side: the line, not a leap across the crease
        assertTrue(plan(Button(Box(560, 800, 740, 850)))[1].thin)
        val whole = listOf(left, right).map { it.copy(from = 6, to = 853) }
        listOf(300, 340, 380, 420, 480, 520, 700).forEach { x ->
            val m = plan(Button(Box(x, 800, x + 56, 856)), bars = whole)
            assertFalse("$x", after(left, m[0]).meets(after(right, m[1])))
        }
    }

    @Test fun neverFurtherThanItsReach() {
        val one = Bar(Box(400, 800, 700, 860), false, 0, 2000)
        assertTrue(CortesiaRules.plan(listOf(one), listOf(Button(Box(300, 800, 1300, 860))), listOf(Move()), z)[0].thin)
    }

    @Test fun itStaysWhereItAlreadyStandsClear() {
        val fab = Button(Box(770, 790, 826, 846))
        assertEquals(-50, plan(fab, now = listOf(Move(), Move(-50)))[1].along)
        // ...until that is no longer clear
        assertNotEquals(-50, plan(fab, Button(Box(440, 790, 460, 846)), now = listOf(Move(), Move(-50)))[1].along)
    }

    @Test fun homeOnceTheWayIsClear() = assertEquals(none, plan(now = listOf(Move(), Move(-50))))

    @Test fun uprightItGoesUpAndDown() {
        val side = Bar(Box(793, 300, 853, 600), true, 40, 880)
        val m = plan(Button(Box(800, 560, 850, 610)), bars = listOf(side))[0]
        assertEquals(560 - 8 - 600, m.along)
    }

    @Test fun aSliverUnderTheGlassIsNotCovered() {
        assertEquals(none, plan(Button(Box(785, 700, 841, 805))))
        assertFalse(plan(Button(Box(780, 790, 836, 846)))[1].still)
    }

    @Test fun aListsLastRowIsReachedBesideTheBar() {
        val row = Box(0, 790, 859, 862)
        assertEquals("room beside it", none, plan(Button(row, row = true)))
        val wide = listOf(Bar(Box(20, 780, 839, 870), false, 6, 853))
        assertTrue("no room at all", plan(Button(row, row = true), bars = wide)[0].thin)
    }

    @Test fun inTheDarkItNeverSlides() = assertEquals(Move(thin = true), plan(Button(Box(770, 790, 826, 846)), slide = false)[1])

    @Test fun theLineGivesTheButtonItsTouches() {
        val glass = Box(60, 800, 370, 860); val band = Box(116, 854, 314, 870)
        val b = Button(Box(200, 790, 256, 846))
        val parts = CortesiaRules.touchable(glass, band, listOf(b))
        assertTrue(parts.none { it.meets(b.box) })
        // Nothing is lost beyond the button itself, and nothing is counted twice
        val all = parts.dropLast(1).sumOf { it.w * it.h }
        assertEquals(310 * 60 - 56 * 46, all)
        // Buttons over the whole of it: the band alone, always there to wake the bar
        assertEquals(listOf(band), CortesiaRules.touchable(glass, band, listOf(Button(Box(0, 780, 859, 880)))))
    }

    /** The promise in the settings: it reads where buttons sit and never what they say. Held to its source. */
    @Test fun itNeverAsksForWords() {
        val f = listOf("", "app/").map { java.io.File(it + "src/main/java/com/fergusonconsultancy/foldtaskbar/Cortesia.kt") }.first { it.exists() }
        val code = f.readText().replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "").lines().joinToString("\n") { it.substringBefore("//") }
        listOf(".text", "getText", "contentDescription", "hintText", "tooltipText", "stateDescription", "error", "paneTitle", "viewIdResourceName", "extras", ".title")
            .forEach { assertFalse("Cortesia asks a button for its $it", code.contains(it)) }
    }
}
