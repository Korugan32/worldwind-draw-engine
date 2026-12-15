package com.tcsappdev.worldwinddraw.booleanops

import com.tcsappdev.worldwinddraw.core.geometry.Antimeridian
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolygon
import com.tcsappdev.worldwinddraw.core.geometry.EntityId
import com.tcsappdev.worldwinddraw.core.geometry.GeoPosition
import com.tcsappdev.worldwinddraw.core.geometry.PolygonParts
import com.tcsappdev.worldwinddraw.core.geometry.Vertex
import com.tcsappdev.worldwinddraw.core.geometry.VertexId
import com.tcsappdev.worldwinddraw.core.style.ColorRgba
import com.tcsappdev.worldwinddraw.core.style.ShapeStyle
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Merging, cutting and setting back shapes that cross the antimeridian (longitude 180), as Russia or Fiji do.
class AntimeridianOverlayTest {
    private val style = ShapeStyle.SolidColor(ColorRgba(255, 0, 0))

    // A box from west to east longitude (the short way round, so 170 to -170 crosses 180), latitude 0 to 10.
    private fun box(id: String, west: Double, east: Double, south: Double = 0.0, north: Double = 10.0) = DrawnPolygon(
        EntityId(id), style,
        listOf(
            Vertex(VertexId("$id-sw"), GeoPosition(south, west)), Vertex(VertexId("$id-se"), GeoPosition(south, east)),
            Vertex(VertexId("$id-ne"), GeoPosition(north, east)), Vertex(VertexId("$id-nw"), GeoPosition(north, west)),
        ),
    )

    private fun counter(): () -> VertexId {
        var n = 0
        return { VertexId("new${++n}") }
    }

    // The area on the flat plane once turned so nothing is cut (degrees²).
    private fun area(rings: List<List<Vertex>>): Double {
        val positions = rings.map { ring -> ring.map { it.position } }
        val flat = Antimeridian.shifted(positions, Antimeridian.center(positions))
        return PolygonParts.split(flat).sumOf { part -> ringArea(part.first()) - part.drop(1).sumOf(::ringArea) }
    }

    private fun ringArea(ring: List<GeoPosition>): Double =
        abs(ring.indices.sumOf { i -> ring[i].longitude * ring[(i + 1) % ring.size].latitude - ring[(i + 1) % ring.size].longitude * ring[i].latitude }) / 2

    @Test
    fun twoHalvesOnEitherSideOf180MergeIntoOneShape() {
        val rings = PolygonOverlay.union(box("east", 170.0, 180.0), box("west", -180.0, -170.0), newVertexId = counter())
        assertEquals(1, rings.size, "one ring, not two pieces nor one round the globe")
        assertEquals(200.0, area(rings), 1e-6)
        assertTrue(rings.single().all { abs(it.position.longitude) >= 170.0 })
        // The corners that were there are kept as they were.
        assertTrue(rings.single().any { it.id == VertexId("east-sw") } && rings.single().any { it.id == VertexId("west-ne") })
    }

    @Test
    fun aShapeAcross180IsCutInTwoByAStripAcrossIt() {
        val rings = PolygonOverlay.difference(box("a", 170.0, -170.0), box("strip", 178.0, -178.0, -1.0, 11.0), newVertexId = counter())
        assertEquals(2, rings.size)
        assertEquals(160.0, area(rings), 1e-6)
        assertTrue(rings.any { ring -> ring.all { it.position.longitude in 170.0..178.0 } })
        assertTrue(rings.any { ring -> ring.all { it.position.longitude in -178.0..-170.0 } })
    }

    @Test
    fun aPlotAcross180IsSetBack() {
        val plot = box("plot", 179.99, -179.99, 0.0, 0.02)
        val rings = PolygonOverlay.inset(plot, 100.0)
        assertEquals(1, rings.size)
        val inner = rings.single().map { it.position }
        // About 0.009 degrees in from each side, on both sides of 180.
        assertTrue(inner.all { abs(it.longitude) > 179.99 && it.latitude in 0.0005..0.0195 }, inner.toString())
        assertTrue(Antimeridian.crosses(listOf(inner)))
    }
}
