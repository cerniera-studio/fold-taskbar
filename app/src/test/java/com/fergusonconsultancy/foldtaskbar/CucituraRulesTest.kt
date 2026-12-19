package com.fergusonconsultancy.foldtaskbar

import com.fergusonconsultancy.foldtaskbar.CucituraRules.Detents
import com.fergusonconsultancy.foldtaskbar.CucituraRules.Intent
import org.junit.Assert.*
import org.junit.Test

class CucituraRulesTest {
    @Test fun middleThirdIsNeverTaken() {
        val z = CucituraRules.zones(0, 900, emptyList(), 100)
        assertEquals(0..300, z.first); assertEquals(600..900, z.last)
    }
    @Test fun theBarTrimsTheThirdItSitsIn() {
        val z = CucituraRules.zones(0, 900, listOf(800..880), 100)
        assertEquals(600..799, z.last); assertEquals(0..300, z.first)
    }
    @Test fun aThirdTooShortIsDropped() = assertNull(CucituraRules.zones(0, 900, listOf(650..880), 100).last)
    @Test fun stepsSuitTheLength() {
        assertEquals(5_000L, CucituraRules.scrubStepMs(180_000)); assertEquals(10_000L, CucituraRules.scrubStepMs(45 * 60_000L))
        assertEquals(30_000L, CucituraRules.scrubStepMs(2 * 3_600_000L))
    }
    @Test fun volumeIsOneOfThePhonesOwnSteps() { assertEquals(1, CucituraRules.volumeUnit(15)); assertEquals(10, CucituraRules.volumeUnit(150)) }
    @Test fun everyStepClicksOnce() {
        val d = Detents(10f, -100, 100); var clicks = 0
        for (i in 0..100) if (d.move(i.toFloat()) != Detents.Click.NONE) clicks++
        assertEquals(10, d.index); assertEquals(10, clicks)
    }
    @Test fun aRestingFingerNeverChatters() {
        val d = Detents(10f, -100, 100); d.move(7f); assertEquals(1, d.index)
        repeat(20) { assertEquals(Detents.Click.NONE, d.move(if (it % 2 == 0) 5f else 8f)) }
    }
    @Test fun turningBackFromTheEndAnswersAtOnce() {
        val d = Detents(10f, 0, 3)
        for (i in 0..200) d.move(i.toFloat())
        assertEquals(3, d.index)
        for (i in 200 downTo 180) d.move(i.toFloat())
        assertTrue("index ${d.index}", d.index <= 2)
    }
    @Test fun filmTakesAtOnceEverythingElseWaits() {
        assertEquals(Intent.TAKE, CucituraRules.intent(true, 20f, 3f, 8f, 30))
        assertEquals(Intent.PASS, CucituraRules.intent(true, 3f, 20f, 8f, 30))
        assertEquals(Intent.PASS, CucituraRules.intent(false, 20f, 3f, 8f, 30))
        assertEquals(Intent.WAIT, CucituraRules.intent(false, 2f, 3f, 8f, 100))
        assertEquals(Intent.TAKE, CucituraRules.intent(false, 2f, 3f, 8f, 200))
    }
    @Test fun reachesTheStartAndStopsShortOfTheEnd() = assertEquals(-3..1, CucituraRules.clampSteps(12_000, 20_000, 5_000))
    @Test fun words() {
        assertEquals("12:34", CucituraRules.clock(754_000)); assertEquals("1:00:05", CucituraRules.clock(3_605_000))
        assertEquals("+30 SEC", CucituraRules.moved(30_000)); assertEquals("\u22122 MIN 30", CucituraRules.moved(-150_000))
    }
}
