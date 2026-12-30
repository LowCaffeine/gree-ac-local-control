package dev.accontrol.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class DialMathTest {
    /** Touch at [deg] along the ring: 0 is 16°, 270 is 30°, beyond that is the gap. */
    private fun at(deg: Int, last: Int? = null): Int {
        val a = Math.toRadians(135.0 + deg)
        return dialTemp((100 * cos(a)).toFloat(), (100 * sin(a)).toFloat(), last)
    }

    @Test fun tapsMapToTheRing() {
        assertEquals(16, at(1)); assertEquals(23, at(135)); assertEquals(30, at(269))
        assertEquals(30, at(280)); assertEquals(16, at(350))
    }

    @Test fun draggingPastAnEndStops() {
        var t = 28
        for (deg in 235..400 step 5) t = at(deg, t)
        assertEquals(30, t)
        t = 18
        for (deg in 35 downTo -120 step 5) t = at(deg, t)
        assertEquals(16, t)
    }

    @Test fun ordinaryDragFollowsTheFinger() {
        var t = 16
        for (deg in 0..270 step 10) t = at(deg, t)
        assertEquals(30, t)
    }
}
