package com.fergusonconsultancy.foldtaskbar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardSightTest {
    private val s = KeyboardSight(500)

    @Test fun oneThatAnswersIsBelieved() { assertTrue(s.sees(1, true, 0)); assertFalse(s.sees(1, false, 10)) }

    @Test fun theGhost() {
        assertTrue(s.sees(1, true, 0))
        assertTrue("one missed look", s.sees(1, null, 100))
        assertFalse(s.sees(1, null, 700)); assertTrue(s.unsure)
        assertFalse("and it stays gone", s.sees(1, null, 60_000))
    }

    @Test fun backAgainAfterAGhost() { theGhost(); assertTrue(s.sees(1, true, 61_000)); assertFalse(s.unsure) }
    @Test fun aBusyOneIsKept() { s.sees(1, true, 0); s.sees(1, null, 100); assertTrue(s.sees(1, true, 400)); assertTrue(s.sees(1, null, 900)) }
    @Test fun putAwayThenSilentIsGoneAtOnce() { s.sees(1, true, 0); s.sees(1, false, 10); assertFalse(s.sees(1, null, 20)) }
    @Test fun oneThatNeverAnswersIsBelieved() { assertTrue(s.sees(7, null, 0)); assertTrue(s.sees(7, null, 90_000)); assertFalse(s.unsure) }
    @Test fun notListedEndsIt() { s.sees(1, true, 0); s.gone(); assertFalse(s.sees(1, null, 10)) }
}
