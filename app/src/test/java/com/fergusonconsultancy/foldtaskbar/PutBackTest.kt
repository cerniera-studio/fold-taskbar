package com.fergusonconsultancy.foldtaskbar

import org.junit.Assert.assertEquals
import org.junit.Test

class PutBackTest {
    private val bar = listOf("a", "b", "c", "d")

    @Test fun everyPlaceIsTheOldOne() = bar.forEachIndexed { i, x -> assertEquals(bar, PutBack.at(bar - x, x, i)) }
    @Test fun theOnlyOne() = assertEquals(listOf("a"), PutBack.at(emptyList(), "a", 0))
    @Test fun whatElseChangedStays() = assertEquals(listOf("a", "b", "e"), PutBack.at(listOf("a", "e"), "b", 1))
    @Test fun aShorterBarTakesItAtTheEnd() = assertEquals(listOf("a", "d"), PutBack.at(listOf("a"), "d", 3))
    @Test fun neverTwice() = assertEquals(bar, PutBack.at(bar, "b", 0))
    @Test fun neverThere() = assertEquals(bar, PutBack.at(bar, "z", -1))

    @Test fun aRecentTakesItsSeat() = assertEquals(listOf("a", "b", "c"), PutBack.seat(listOf("a", "c"), listOf("a", "b", "c"), "b"))
    @Test fun aNewcomerGivesItUp() = assertEquals(listOf("a", "b", "c"), PutBack.seat(listOf("a", "x", "c"), listOf("a", "b", "c"), "b"))
    @Test fun noRecentMeansNoChange() = assertEquals(listOf("a"), PutBack.seat(listOf("a"), listOf("a"), "b"))
}
