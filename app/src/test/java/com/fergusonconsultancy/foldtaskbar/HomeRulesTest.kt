package com.fergusonconsultancy.foldtaskbar

import com.fergusonconsultancy.foldtaskbar.HomeRules.Slot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRulesTest {
    // What is left of each screen once Android's strips (and, on the main screen, the bar) are taken off
    private val shapes = listOf(
        Triple(859f, 780f, false), Triple(896f, 740f, false), Triple(859f, 850f, true), Triple(770f, 810f, false), // main: upright, turned, no bar, bar at a side
        Triple(411f, 900f, true), Triple(411f, 820f, true), Triple(960f, 360f, true), Triple(360f, 720f, true), Triple(360f, 600f, true), // cover, ordinary phones
        Triple(384f, 780f, true), Triple(780f, 340f, true), Triple(640f, 312f, true), Triple(1200f, 720f, false), Triple(320f, 520f, true),
    )

    @Test fun nothingOverlapsOrLeavesTheScreen() {
        for ((w, h, dock) in shapes) for (n in listOf(1, 8, 12, 16)) {
            val p = HomeRules.plan(w, h, n, dock); val at = "$w x $h, $n icons"
            val all = listOf("clock" to p.clock, "icons" to p.icons) + p.slots.map { it.key.name to it.value } + listOfNotNull(p.dock?.let { "dock" to it })
            for ((name, b) in all) {
                assertTrue("$at: $name off the screen $b", b.x >= 0 && b.y >= 0 && b.r <= w + .01f && b.b <= h + .01f)
                assertTrue("$at: $name has no size $b", b.w > 40 && b.h > 40)
            }
            for (i in all.indices) for (j in i + 1 until all.size) assertTrue("$at: ${all[i]} over ${all[j]}", !all[i].second.meets(all[j].second))
        }
    }

    @Test fun everyIconHasRoomForItsFinger() {
        for ((w, h, dock) in shapes) { val p = HomeRules.plan(w, h, 12, dock)
            assertTrue("$w x $h: ${p.icons.w / p.cols} wide", p.icons.w / p.cols >= 64)
            assertTrue("$w x $h: ${p.icons.h / p.rows} high", p.icons.h / p.rows >= 76) }
    }

    @Test fun theLargePlaceIsTheLargest() {
        for ((w, h, dock) in shapes) { val p = HomeRules.plan(w, h, 12, dock); val big = p.slots[Slot.BIG] ?: continue
            for ((s, b) in p.slots) if (s != Slot.BIG) assertTrue("$w x $h: $s", b.w * b.h < big.w * big.h) }
    }

    @Test fun theFoldShowsItsWidgets() {
        assertEquals(6, HomeRules.plan(859f, 780f, 12, false).slots.size)
        assertEquals(12, HomeRules.plan(859f, 780f, 12, false).seats)
        val cover = HomeRules.plan(411f, 900f, 12, true)
        assertTrue(cover.slots.keys.containsAll(listOf(Slot.BIG, Slot.A, Slot.B, Slot.SKY)))
        assertTrue("${cover.seats}", cover.seats >= 8)
    }

    @Test fun appsFallWhereTheyAreLookedFor() {
        fun c(p: String, d: Int = -1) = HomeRules.category(p, d)
        assertEquals("Cerniera", c("com.cerniera.nodo")); assertEquals("Cerniera", c("com.fergusonconsultancy.cielo"))
        assertEquals("People", c("com.whatsapp", 4)); assertEquals("People", c("com.google.android.gm", 7)); assertEquals("People", c("com.microsoft.office.outlook", 7))
        assertEquals("Media", c("com.spotify.music", 1)); assertEquals("Media", c("com.sec.android.app.camera")); assertEquals("Media", c("com.google.android.youtube", 2))
        assertEquals("Work", c("com.microsoft.teams", 7)); assertEquals("Work", c("com.anthropic.claude"))
        assertEquals("Out and about", c("com.google.android.apps.maps", 6)); assertEquals("Phone", c("com.android.settings"))
        assertEquals("Everyday", c("com.android.chrome", 7)); assertEquals("Media", c("com.android.camera2"))
        assertEquals("Games", c("com.king.candycrushsaga", 0)); assertEquals("Reading", c("bbc.mobile.news.ww", 5)); assertEquals("Everyday", c("org.example.thing"))
        // A word must be a whole part of the name: "maps" inside another word is not Maps
        assertEquals("Everyday", c("org.example.roadmapsapp"))
    }

    @Test fun anIconGoesWhereItIsDropped() {
        assertEquals(listOf("b", "c", "a"), HomeRules.moved(listOf("a", "b", "c"), "a", 2))
        assertEquals(listOf("a", "x", "b"), HomeRules.moved(listOf("a", "b"), "x", 1))
        assertEquals(listOf("a"), HomeRules.moved(emptyList(), "a", 9))
        assertEquals(5, HomeRules.seatAt(150f, 120f, 100f, 90f, 4, 12)); assertEquals(6, HomeRules.seatAt(999f, 999f, 100f, 90f, 4, 7)); assertEquals(0, HomeRules.seatAt(-5f, -5f, 100f, 90f, 4, 7))
    }

    @Test fun aHomeThatKeepsFailingStandsAside() {
        assertTrue(!HomeRules.standAside(2)); assertTrue(HomeRules.standAside(3))
    }

    @Test fun aQuickSlideOpensAllAppsEvenWhenItsLastMovesComeLate() {
        // As measured on the emulator: 650 px in 250 ms at 280 dpi, the last speed read as nought
        assertTrue(HomeRules.opens(0.1f, true, 0f, -1.48f)); assertTrue(HomeRules.opens(0.1f, true, -0.9f, -0.2f))
        // Turned back at the end, it stays away; a slow slide goes by how far it came
        assertTrue(!HomeRules.opens(0.6f, true, 0.8f, -0.6f)); assertTrue(HomeRules.opens(0.3f, true, 0f, -0.2f)); assertTrue(!HomeRules.opens(0.1f, true, 0f, -0.1f))
        // And down again
        assertTrue(!HomeRules.opens(0.9f, false, 0f, 1.1f)); assertTrue(HomeRules.opens(0.9f, false, 0f, 0.1f))
    }
}
