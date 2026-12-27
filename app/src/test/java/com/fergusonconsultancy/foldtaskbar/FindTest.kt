package com.fergusonconsultancy.foldtaskbar

import org.junit.Assert.*
import org.junit.Test

class FindTest {
    private val apps = listOf("Barclays", "Calendar", "Camera", "Chrome", "Cielo", "Clock", "Contacts", "Fold Motion", "Fold Taskbar",
        "Google Maps", "Gmail", "Messages", "Microsoft Outlook", "Nastro", "Pokémon GO", "S Health", "Settings", "Spotify", "Uber Eats", "WhatsApp", "YouTube", "YT Music", "X")
    private fun find(q: String) = Find.among(apps, q) { it }

    @Test fun nothingTypedIsEverything() { assertEquals(apps, find("")); assertEquals(apps, find("  ")) }
    @Test fun theNamesBeginningComesFirst() {
        assertEquals("Camera", find("cam").first()); assertEquals(listOf("Calendar", "Camera"), find("ca").take(2)); assertEquals("Messages", find("mess").first())
    }
    @Test fun aWordInsideCounts() {
        assertEquals("Google Maps", find("map").first()); assertEquals("Microsoft Outlook", find("out").first()); assertEquals("Uber Eats", find("eats").first())
        assertEquals("YouTube", find("tube").first()); assertEquals("WhatsApp", find("app").first())
    }
    @Test fun initialsCount() {
        assertEquals("Google Maps", find("gm")[1]); assertEquals("Gmail", find("gm")[0]); assertEquals("Fold Taskbar", find("ft").first()); assertEquals("a word before initials", listOf("Fold Motion", "Microsoft Outlook"), find("mo").take(2))
    }
    @Test fun spacesDotsCapitalsAndAccents() {
        assertEquals("Fold Taskbar", find("FOLD T").first()); assertEquals("Fold Taskbar", find("foldt").first()); assertEquals("WhatsApp", find("whats app").first())
        assertEquals("Pokémon GO", find("pokemon").first()); assertEquals("Pokémon GO", find("POKÉMON g").first()); assertEquals("S Health", find("shealth").first())
    }
    @Test fun insideComesLast() { assertEquals(listOf("Clock"), find("lock")); assertEquals(listOf("Barclays"), find("clay")) }
    @Test fun oneSlipIsForgivenWhenNothingElseAnswers() {
        for ((typed, app) in listOf("whasapp" to "WhatsApp", "spitify" to "Spotify", "setings" to "Settings", "outlokk" to "Microsoft Outlook",
            "calender" to "Calendar", "chorme" to "Chrome", "gmaill" to "Gmail", "messsage" to "Messages")) assertEquals(typed, listOf(app), find(typed))
        assertEquals("two slips are too many", emptyList<String>(), find("spitifi")); assertEquals("short words must be right", emptyList<String>(), find("cxm"))
    }
    @Test fun noAnswer() { assertEquals(emptyList<String>(), find("zzz")); assertEquals(emptyList<String>(), find("!!")) }
    @Test fun oneLetter() { assertEquals("X", find("x").first()); assertEquals("Camera", find("c")[1]) }
}
