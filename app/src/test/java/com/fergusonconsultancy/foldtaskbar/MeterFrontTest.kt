package com.fergusonconsultancy.foldtaskbar

import org.junit.Assert.assertEquals
import org.junit.Test

/** Consumo (23 Dec 2026): which app a reading names. */
class MeterFrontTest {
    private val system = setOf("launcher", "com.android.systemui")
    private fun using(vararg on: String, locked: Boolean = false) = Meter.using(on.toList(), system, locked)

    @Test fun `the app in front is named`() = assertEquals("sky", using("sky"))
    @Test fun `the same app in two windows is still one app`() = assertEquals("chrome", using("chrome", "chrome"))
    @Test fun `two apps side by side name neither`() = assertEquals("", using("sky", "chrome"))
    @Test fun `the home screen names no app`() = assertEquals("", using("launcher", "sky"))
    @Test fun `a home screen behind doesn't hide the app`() = assertEquals("sky", using("sky", "launcher"))
    @Test fun `locked or nothing seen names no app`() { assertEquals("", using("camera", locked = true)); assertEquals("", using()) }
}
