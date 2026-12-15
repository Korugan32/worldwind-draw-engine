package com.tcsappdev.worldwinddraw.morph

import com.tcsappdev.worldwinddraw.core.geometry.Antimeridian
import com.tcsappdev.worldwinddraw.core.geometry.DrawableEntity
import com.tcsappdev.worldwinddraw.core.geometry.DrawnMarker
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolygon
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolyline
import com.tcsappdev.worldwinddraw.core.geometry.GeoPosition
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// Where shapes are and how big, on the longitude/latitude plane (good enough to tell which shape came from which). A shape across the
// antimeridian is turned first (see Antimeridian), so it is measured whole.

/** A box on the plane; it may run past ±180 (170..190) so that it is never cut. */
internal class Box(val south: Double, val west: Double, val north: Double, val east: Double) {
    val area: Double get() = max(0.0, north - south) * max(0.0, east - west)

    fun contains(other: Box): Boolean = aligned(other).let { o ->
        o.south >= south - EDGE_SLACK && o.west >= west - EDGE_SLACK && o.north <= north + EDGE_SLACK && o.east <= east + EDGE_SLACK
    }

    fun overlaps(other: Box): Boolean = aligned(other).let { o -> south <= o.north && o.south <= north && west <= o.east && o.west <= east }

    /** [other] moved by whole turns to lie beside this one. */
    fun aligned(other: Box): Box {
        val middle = (other.west + other.east) / 2
        val shift = Antimeridian.near(middle, (west + east) / 2) - middle
        return if (shift == 0.0) other else Box(other.south, other.west + shift, other.north, other.east + shift)
    }
}

/** The box of [shape]'s outline (its first ring). */
internal fun boxOf(shape: DrawnPolygon): Box {
    val points = listOf(shape.vertices.map { it.position })
    val turn = Antimeridian.center(points)
    val flat = Antimeridian.shifted(points, turn).single()
    return Box(
        flat.minOf { it.latitude }, Antimeridian.unshifted(flat.minOf { it.longitude }, turn, wrapped = false),
        flat.maxOf { it.latitude }, Antimeridian.unshifted(flat.maxOf { it.longitude }, turn, wrapped = false),
    )
}

/** How much of [inner]'s box lies inside [outer]'s (0..1). */
internal fun containment(inner: DrawnPolygon, outer: DrawnPolygon): Double {
    val a = boxOf(inner)
    val b = a.aligned(boxOf(outer))
    val overlap = Box(max(a.south, b.south), max(a.west, b.west), min(a.north, b.north), min(a.east, b.east)).area
    return if (a.area <= 0) 0.0 else overlap / a.area
}

/** The area [rings] cover in square degrees, a ring inside another counting as a hole (even-odd). */
internal fun ringsArea(rings: List<List<GeoPosition>>): Double {
    val flat = Antimeridian.shifted(rings, Antimeridian.center(rings))
    return flat.sumOf { ring ->
        val depth = flat.count { other -> other !== ring && inside(ring.first(), other) }
        if (depth % 2 == 0) abs(planeArea(ring)) else -abs(planeArea(ring))
    }
}

/** The signed area of [ring] on the plane: positive when it goes round anticlockwise. */
internal fun planeArea(ring: List<GeoPosition>): Double {
    var area = 0.0
    for (i in ring.indices) {
        val p = ring[i]
        val q = ring[(i + 1) % ring.size]
        area += p.longitude * q.latitude - q.longitude * p.latitude
    }
    return area / 2
}

private fun inside(p: GeoPosition, ring: List<GeoPosition>): Boolean {
    var result = false
    var j = ring.lastIndex
    for (i in ring.indices) {
        val a = ring[i]
        val b = ring[j]
        if ((a.latitude > p.latitude) != (b.latitude > p.latitude) &&
            p.longitude < (b.longitude - a.longitude) * (p.latitude - a.latitude) / (b.latitude - a.latitude) + a.longitude
        ) result = !result
        j = i
    }
    return result
}

/** The mean of [ring]'s points, worked out with the ring turned whole if it crosses the antimeridian. */
internal fun middleOf(ring: List<GeoPosition>): GeoPosition {
    val turn = Antimeridian.center(listOf(ring))
    val flat = Antimeridian.shifted(listOf(ring), turn).single()
    return GeoPosition(flat.sumOf { it.latitude } / flat.size, Antimeridian.unshifted(flat.sumOf { it.longitude } / flat.size, turn))
}

/** The area of [ring]'s box in square degrees: to sort rings by size. */
internal fun boxSize(ring: List<GeoPosition>): Double {
    val flat = Antimeridian.shifted(listOf(ring), Antimeridian.center(listOf(ring))).single()
    return (flat.maxOf { it.latitude } - flat.minOf { it.latitude }) * (flat.maxOf { it.longitude } - flat.minOf { it.longitude })
}

/** Where a shape grows from: the middle of a polygon's largest ring, of a line's points, or a marker's place. */
internal fun centreOf(shape: DrawableEntity): GeoPosition = when (shape) {
    is DrawnPolygon -> middleOf(shape.rings.maxBy { ring -> boxSize(ring.map { it.position }) }.map { it.position })
    is DrawnPolyline -> middleOf(shape.vertices.map { it.position })
    is DrawnMarker -> shape.position
}

/** [p] moved towards [centre] to [s] of its distance (0 at the centre, 1 where it is), the short way round. */
internal fun scaled(p: GeoPosition, centre: GeoPosition, s: Float): GeoPosition = GeoPosition(
    centre.latitude + (p.latitude - centre.latitude) * s,
    Antimeridian.wrap(centre.longitude + Antimeridian.shortest(p.longitude - centre.longitude) * s),
    p.altitude,
)

// Corners an overlay made are rounded to a fine grid: a box that is off by this much (degrees) is still inside.
private const val EDGE_SLACK = 1e-6
