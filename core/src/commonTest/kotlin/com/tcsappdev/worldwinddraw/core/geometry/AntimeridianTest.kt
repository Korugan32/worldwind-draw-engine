package com.tcsappdev.worldwinddraw.core.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AntimeridianTest {
    private fun p(lat: Double, lon: Double) = GeoPosition(lat, lon)
    private fun lons(ring: List<GeoPosition>) = ring.map { it.longitude }

    @Test
    fun wrapBringsALongitudeBackBetweenMinus180And180() {
        assertEquals(-179.0, Antimeridian.wrap(181.0))
        assertEquals(179.0, Antimeridian.wrap(-181.0))
        assertEquals(180.0, Antimeridian.wrap(180.0))
        assertEquals(180.0, Antimeridian.wrap(540.0))
        assertEquals(-180.0, Antimeridian.wrap(-180.0))
        assertEquals(10.0, Antimeridian.wrap(370.0))
        assertEquals(-170.0, Antimeridian.shortest(190.0))
        assertEquals(185.0, Antimeridian.near(-175.0, 170.0))
    }

    @Test
    fun aShapeThatDoesNotCrossIsNotTurned() {
        val rings = listOf(listOf(p(0.0, 10.0), p(0.0, 20.0), p(5.0, 20.0)))
        assertEquals(0.0, Antimeridian.center(rings))
        assertFalse(Antimeridian.crosses(rings))
        assertSame(rings, Antimeridian.shifted(rings, 0.0))
        // Touching 180 is not crossing it.
        assertFalse(Antimeridian.crosses(listOf(listOf(p(50.0, 30.0), p(50.0, 180.0), p(70.0, 180.0)))))
    }

    @Test
    fun aRingAcrossTheAntimeridianIsTurnedToLieFlat() {
        val rings = listOf(listOf(p(0.0, 170.0), p(0.0, -170.0), p(10.0, -170.0), p(10.0, 170.0)))
        val turn = Antimeridian.center(rings)
        assertEquals(180.0, kotlin.math.abs(turn))
        assertEquals(listOf(-10.0, 10.0, 10.0, -10.0), lons(Antimeridian.shifted(rings, turn).single()))
        assertEquals(-170.0, Antimeridian.unshifted(10.0, turn))
        assertEquals(190.0, Antimeridian.unshifted(10.0, 180.0, wrapped = false))
    }

    @Test
    fun partsOnBothSidesLieNextToEachOtherOnceTurned() {
        // Like Russia: a large part ending at 180, and the far east beyond it, stored from -180.
        val mainland = listOf(p(50.0, 30.0), p(50.0, 180.0), p(70.0, 180.0), p(70.0, 30.0))
        val farEast = listOf(p(64.0, -180.0), p(64.0, -170.0), p(68.0, -170.0), p(68.0, -180.0))
        val turn = Antimeridian.center(listOf(mainland, farEast))
        assertEquals(110.0, turn, 1e-9) // the middle of 30..190
        val (main, east) = Antimeridian.shifted(listOf(mainland, farEast), turn)
        assertEquals(listOf(-80.0, 70.0, 70.0, -80.0), lons(main))
        assertEquals(listOf(70.0, 80.0, 80.0, 70.0), lons(east))

        // Like the United States: the large part in the west, islands just east of 180 go to its side.
        val states = listOf(p(30.0, -120.0), p(30.0, -70.0), p(48.0, -70.0), p(48.0, -120.0))
        val island = listOf(p(52.0, 173.0), p(52.0, 175.0), p(53.0, 175.0))
        val usTurn = Antimeridian.center(listOf(states, island))
        assertEquals(-128.5, usTurn, 1e-9) // the middle of -187..-70
        assertEquals(listOf(-58.5, -56.5, -56.5), lons(Antimeridian.shifted(listOf(island), usTurn).single()))
    }

    @Test
    fun aRingRoundAPoleIsNotTurned() {
        // Round the south pole in four steps of 90 degrees: it cannot be laid flat.
        val ring = listOf(p(-80.0, 0.0), p(-80.0, 90.0), p(-80.0, 180.0), p(-80.0, -90.0))
        assertEquals(0.0, Antimeridian.center(listOf(ring)))
    }

    @Test
    fun partsAndTheVisualCentreOfAShapeAcrossTheAntimeridian() {
        // A square from 170 east to 170 west with a hole at 180: one part, the hole inside it.
        val outline = listOf(p(0.0, 170.0), p(0.0, -170.0), p(20.0, -170.0), p(20.0, 170.0))
        val hole = listOf(p(9.0, 179.0), p(9.0, -179.0), p(11.0, -179.0), p(11.0, 179.0))
        val parts = PolygonParts.split(listOf(outline, hole))
        assertEquals(1, parts.size)
        assertSame(outline, parts.single()[0])
        assertSame(hole, parts.single()[1])

        val solid = PolygonCenter.visualCenterOfRings(listOf(outline)).position
        assertEquals(10.0, solid.latitude, 0.1)
        assertEquals(180.0, kotlin.math.abs(solid.longitude), 0.1)
    }

    @Test
    fun roundingNoiseDoesNotMakeAnUncutShapeCrossing() {
        // Two parts either side of the prime meridian: lining them up leaves 1e-16 of rounding, which must not count as a turn.
        val east = listOf(p(40.0, 12.0), p(40.0, 13.773), p(45.0, 13.773), p(45.0, 12.0))
        val west = listOf(p(41.0, -13.5), p(41.0, -12.991), p(42.0, -12.991))
        assertEquals(0.0, Antimeridian.center(listOf(east, west)))
        assertTrue(PolygonCenter.visualCenterOfRings(listOf(east, west)).position.longitude > 12.0)
    }

    @Test
    fun aTurnedShapeNeedsNoFurtherTurn() {
        // Once turned by center, a shape lies flat: turning it again would never end.
        val mainland = listOf(p(50.0, 30.0), p(50.0, 180.0), p(70.0, 180.0), p(70.0, 30.0))
        val farEast = listOf(p(64.0, -180.0), p(64.0, -170.0), p(68.0, -170.0), p(68.0, -180.0))
        val islands = listOf(p(-17.3, 177.1), p(-17.3, -179.9), p(-16.1, -179.9), p(-16.1, 177.1))
        for (rings in listOf(listOf(mainland, farEast), listOf(islands), listOf(mainland, farEast, islands))) {
            assertEquals(0.0, Antimeridian.center(Antimeridian.shifted(rings, Antimeridian.center(rings))))
        }
    }
}
