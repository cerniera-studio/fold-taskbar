package com.fergusonconsultancy.foldtaskbar

import org.junit.Assert.assertEquals
import org.junit.Test

class SpiegatoTest {
    private val min = 60_000L
    private val t = 1_000_000_000L

    @Test fun timedFromTheFoldToTheOpening() {
        val s = Spiegato()
        assertEquals(true, s.seen(main = false, now = t))
        assertEquals(false, s.seen(main = false, now = t + 5 * min)) // the cover used meanwhile
        s.seen(main = true, now = t + 40 * min)
        assertEquals(40 * min, s.arrived(t + 40 * min + 900))
        assertEquals(null, s.arrived(t + 41 * min)) // once for each opening
    }

    @Test fun neverFoldedSaysNothing() {
        val s = Spiegato()
        s.seen(main = true, now = t)
        assertEquals(null, s.arrived(t + 90 * min))
    }

    @Test fun theLockScreenIsNotFoldedTime() {
        val s = Spiegato()
        s.seen(main = false, now = t)
        s.seen(main = true, now = t + 10 * min)
        s.seen(main = true, now = t + 30 * min)
        assertEquals(10 * min, s.arrived(t + 50 * min))
    }

    @Test fun openedButNeverUnlockedIsStillFolded() {
        val s = Spiegato()
        s.seen(main = false, now = t)
        s.seen(main = true, now = t + 10 * min)
        s.seen(main = false, now = t + 11 * min)
        s.seen(main = true, now = t + 45 * min)
        assertEquals(45 * min, s.arrived(t + 45 * min))
    }

    @Test fun keptWhenTheBarRestartsWhileFolded() {
        val s = Spiegato(since = t)
        assertEquals(false, s.seen(main = false, now = t + 20 * min))
        assertEquals(35 * min, s.arrived(t + 35 * min))
    }

    @Test fun aClockSetBackIsNeverNegative() {
        val s = Spiegato(since = t)
        assertEquals(0L, s.arrived(t - 60 * min))
    }
}
