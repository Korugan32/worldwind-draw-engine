package com.tcsappdev.worldwinddraw.adapter.mapper

import com.tcsappdev.worldwinddraw.core.geometry.GeoPosition
import earth.worldwind.util.PolygonSplitter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** A point on the antimeridian is one place at 180 and -180; WWK must still see where a ring crosses there. */
class AntimeridianSideTest {
    private fun p(lat: Double, lon: Double) = GeoPosition(lat, lon)

    // A square from 170 to -170 whose crossing edges go through points on the antimeridian, given as 180 on one side and -180 on the other.
    private val square = listOf(p(60.0, 170.0), p(60.0, 180.0), p(60.0, -180.0), p(60.0, -170.0), p(50.0, -170.0), p(50.0, -180.0), p(50.0, 180.0), p(50.0, 170.0))

    @Test
    fun aRingThatJumpsFrom180ToMinus180IsStillSplitIntoItsTwoHalves() {
        val (crosses, contours) = PolygonSplitter.splitContours(listOf(densifiedWwkPositions(square, isClosed = true)))
        assertEquals(true, crosses)
        assertEquals(2, contours.single().polygons.size, "one half on each side of the antimeridian, none lost")
    }

    @Test
    fun aPointOnTheAntimeridianTakesTheSideOfThePointBeforeIt() {
        val sided = onOneSideOfTheAntimeridian(square, isClosed = true).map { it.longitude }
        assertEquals(listOf(170.0, 180.0, 180.0, -170.0, -170.0, -180.0, -180.0, 170.0), sided)
        // The first point of a path has none before it: it takes the side of the first point that isn't on the antimeridian.
        assertEquals(listOf(-180.0, -179.0), onOneSideOfTheAntimeridian(listOf(p(0.0, 180.0), p(0.0, -179.0)), isClosed = false).map { it.longitude })
    }

    @Test
    fun shapesThatOnlyTouchTheAntimeridianOrStayAwayFromItAreLeftAsTheyAre() {
        val east = listOf(p(60.0, 170.0), p(60.0, 180.0), p(50.0, 180.0), p(50.0, 170.0))
        assertEquals(east, onOneSideOfTheAntimeridian(east, isClosed = true))
        val west = listOf(p(60.0, -170.0), p(60.0, -180.0), p(50.0, -180.0))
        assertEquals(west, onOneSideOfTheAntimeridian(west, isClosed = true))
        val away = listOf(p(0.0, 0.0), p(0.0, 1.0), p(1.0, 1.0))
        assertSame(away, onOneSideOfTheAntimeridian(away, isClosed = true))
    }
}
