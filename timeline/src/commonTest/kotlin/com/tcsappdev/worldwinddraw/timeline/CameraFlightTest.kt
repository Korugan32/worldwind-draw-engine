package com.tcsappdev.worldwinddraw.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CameraFlightTest {
    private val istanbul = CameraView(41.0, 29.0, 2_000.0, heading = 350.0)
    private val ankara = CameraView(39.9, 32.8, 1_000.0, heading = 10.0, tilt = 30.0)

    @Test
    fun startsAndEndsOnTheViews() {
        assertEquals(istanbul, flight(istanbul, ankara, 0f))
        assertEquals(ankara, flight(istanbul, ankara, 1f))
    }

    @Test
    fun risesInTheMiddleOfALongFlight() {
        assertTrue(flight(istanbul, ankara, 0.5f).altitude > 100_000.0)
    }

    @Test
    fun zoomOnlyChangesAltitudeGeometrically() {
        // Not moving: halfway, the height is the geometric mean of both ends, so zooming goes at the same speed at every scale.
        val middle = flight(CameraView(39.0, 35.0, 4_000.0), CameraView(39.0, 35.0, 1_000.0), 0.5f)
        assertEquals(2_000.0, middle.altitude, 1.0)
    }

    @Test
    fun pathIsTakenSmoothly() {
        // The share of the way taken grows evenly: every step is ahead of the last one, and none jumps.
        var last = 0.0
        for (step in 1..100) {
            val (along, _) = zoomPath(1_000.0, 800.0, 350_000.0, step / 100.0)
            assertTrue(along >= last && along - last < 0.1, "step $step: $last -> $along")
            last = along
        }
        assertEquals(1.0, last, 1e-9)
    }

    @Test
    fun turnsTheShortWay() {
        // 350° to 10°: through north, not through 180°.
        val heading = flight(istanbul, ankara, 0.5f).heading
        assertTrue(heading < 1.0 || heading > 359.0, "heading $heading")
    }

    @Test
    fun crossesTheDateLineTheShortWay() {
        val middle = flight(CameraView(0.0, 179.0, 1_000.0), CameraView(0.0, -179.0, 1_000.0), 0.5f)
        assertTrue(kotlin.math.abs(middle.longitude) > 179.0, "longitude ${middle.longitude}")
    }
}
