package com.tcsappdev.worldwinddraw.morph

import com.tcsappdev.worldwinddraw.core.geometry.GeoPosition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RingMatchTest {
    private val square = listOf(GeoPosition(0.0, 0.0), GeoPosition(0.0, 1.0), GeoPosition(1.0, 1.0), GeoPosition(1.0, 0.0))
    private val triangle = listOf(GeoPosition(0.0, 0.0), GeoPosition(0.0, 2.0), GeoPosition(2.0, 1.0))

    @Test
    fun theCornersOfBothAreKeptAmongThePointsTheyAreGiven() {
        val match = RingMatch(square, triangle, closed = true)
        assertEquals(match.from.size, match.to.size)
        assertTrue(match.from.size >= 48, "a few corners get points enough to round smoothly")
        square.forEach { assertTrue(it in match.from, "corner lost: $it") }
        triangle.forEach { assertTrue(it in match.to, "corner lost: $it") }
    }

    @Test
    fun withFewerThanThreeCornersInTheSamePlaceARingHasNothingToKeepStill() {
        assertEquals(null, anchoredByPlace(square, triangle.drop(1) + GeoPosition(5.0, 5.0), closed = true))
    }
}
