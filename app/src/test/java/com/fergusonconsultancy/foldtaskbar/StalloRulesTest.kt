package com.fergusonconsultancy.foldtaskbar

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Stallo (21 Dec 2026): each app keeps its own place; everywhere else the usual one. */
class StalloRulesTest {

    private class MapStore : Stallo.Store {
        val m = HashMap<String, String>()
        var set = setOf<String>()
        override fun get(k: String) = m[k]
        override fun put(k: String, v: String?) { if (v == null) m.remove(k) else m[k] = v }
        override fun keys(): Set<String> = m.keys.toSet()
        override fun apps() = set
        override fun setApps(v: Set<String>) { set = v }
    }

    private lateinit var s: MapStore
    private val offers = mutableListOf<String>()
    private val spot = "spot_CAPSULE_0"

    @Before fun setUp() {
        s = MapStore()
        offers.clear()
        Stallo.front = null; Stallo.expire()
        Stallo.offer = { offers += it }
        s.put(spot, "0.5,0.9,h"); s.put(Stallo.PRESENCE, "RECEDE")
    }

    @After fun tearDown() { Stallo.offer = null; Stallo.front = null; Stallo.expire() }

    @Test fun changeAtHomeIsUsualAndOffersNothing() {
        Stallo.write(s, spot, "0.05,0.5,v")
        assertEquals("0.05,0.5,v", s.get(spot))
        assertTrue(offers.isEmpty())
    }

    @Test fun onlyInThisAppKeepsTheChangeForThatAppAndRestoresTheUsual() {
        Stallo.front = "wa"
        Stallo.write(s, spot, "0.05,0.5,v")
        Stallo.write(s, Stallo.PRESENCE, "TRIM")
        assertEquals(listOf("wa", "wa"), offers)
        assertTrue(Stallo.offering("wa"))
        Stallo.keep(s, "wa")
        // In WhatsApp nothing moves
        assertEquals("0.05,0.5,v", Stallo.read(s, spot))
        assertEquals("TRIM", Stallo.read(s, Stallo.PRESENCE))
        // Everywhere else: the usual place as it was before the change
        Stallo.front = "maps"
        assertEquals("0.5,0.9,h", Stallo.read(s, spot))
        assertEquals("RECEDE", Stallo.read(s, Stallo.PRESENCE))
        Stallo.front = null
        assertEquals("0.5,0.9,h", Stallo.read(s, spot))
    }

    @Test fun aStalledAppIsAdjustedInItsOwnPlace() {
        Stallo.front = "wa"; Stallo.keep(s, "wa")
        Stallo.write(s, spot, "0.95,0.3,v")
        Stallo.write(s, Stallo.COLLAPSED, "R,0.3")
        assertTrue(offers.isEmpty())
        assertEquals("R,0.3", Stallo.read(s, Stallo.COLLAPSED))
        Stallo.write(s, Stallo.COLLAPSED, null)
        assertNull(Stallo.read(s, Stallo.COLLAPSED))
        Stallo.front = null
        assertEquals("0.5,0.9,h", Stallo.read(s, spot))
    }

    @Test fun anExpandedStallStaysExpandedWhenTheUsualIsATab() {
        Stallo.front = "wa"; Stallo.keep(s, "wa")
        Stallo.front = null; Stallo.write(s, Stallo.COLLAPSED, "B,0.5")
        Stallo.front = "wa"
        assertNull(Stallo.read(s, Stallo.COLLAPSED))
    }

    @Test fun aSpotFirstMadeInTheChangeIsRemovedFromTheUsual() {
        s.put(spot, null)
        Stallo.front = "wa"
        Stallo.write(s, spot, "0.05,0.5,v")
        Stallo.keep(s, "wa")
        Stallo.front = null
        assertNull(Stallo.read(s, spot))
    }

    @Test fun leavingTheAppLetsTheOfferLapse() {
        Stallo.front = "wa"
        Stallo.write(s, spot, "0.05,0.5,v")
        Stallo.expire()
        assertFalse(Stallo.offering("wa"))
        Stallo.keep(s, "wa")
        Stallo.front = null
        // Kept without an offer: the change stays everywhere too
        assertEquals("0.05,0.5,v", Stallo.read(s, spot))
    }

    @Test fun quietChangesOfferNothing() {
        Stallo.front = "wa"
        Stallo.quietly { Stallo.write(s, Stallo.COLLAPSED, null) ; Stallo.write(s, spot, "0.2,0.9,h") }
        assertTrue(offers.isEmpty())
    }

    @Test fun backToUsualClearsTheStall() {
        Stallo.front = "wa"; Stallo.write(s, spot, "0.05,0.5,v"); Stallo.keep(s, "wa")
        Stallo.release(s, "wa")
        assertTrue(Stallo.apps(s).isEmpty())
        assertTrue(s.keys().none { it.startsWith("stallo|") })
        assertEquals("0.5,0.9,h", Stallo.read(s, spot))
    }

    @Test fun anUnchangedValueOffersNothing() {
        Stallo.front = "wa"
        Stallo.write(s, spot, "0.5,0.9,h")
        assertTrue(offers.isEmpty())
    }
}
