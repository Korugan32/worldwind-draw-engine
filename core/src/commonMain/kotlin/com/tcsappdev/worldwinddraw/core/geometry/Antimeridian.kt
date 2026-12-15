package com.tcsappdev.worldwinddraw.core.geometry

import kotlin.math.abs
import kotlin.math.round

/**
 * Working with shapes that cross the antimeridian (longitude ±180) on a flat longitude/latitude plane.
 *
 * A shape's longitudes are always stored between -180 and 180, and an edge goes the short way round: from 179 to -179 is an edge of two
 * degrees across the antimeridian, as WWK draws it. On a flat plane that edge would run the long way, across the whole map. The same goes
 * for a shape made of parts on both sides of the antimeridian, as maps give Russia, Fiji or the United States (the far Aleutians).
 *
 * The way round it: turn the globe about its axis so that the shape is no longer cut. [center] is the longitude to turn it by (0 for a
 * shape that isn't cut, so nothing changes for it); [shifted] turns the rings by it, after which a flat computation (a picture's box, an
 * overlay, point in polygon) handles the shape like any other; a longitude of the result is turned back with [unshifted]. Turning about
 * the axis keeps great circles great circles, so edges are the same edges.
 */
public object Antimeridian {
    /** [longitude] brought between -180 (included) and 180 (included only when it is exactly 180). */
    public fun wrap(longitude: Double): Double {
        if (longitude in -180.0..180.0) return longitude
        val wrapped = ((longitude + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        return if (wrapped == -180.0 && longitude > 0) 180.0 else wrapped
    }

    /** [longitude] moved by whole turns to lie within 180 degrees of [reference] (it may then be outside -180..180). */
    public fun near(longitude: Double, reference: Double): Double = reference + shortest(longitude - reference)

    /** [delta] in degrees of longitude, the short way round: between -180 and 180. */
    public fun shortest(delta: Double): Double {
        var d = delta % 360.0
        if (d > 180.0) d -= 360.0 else if (d < -180.0) d += 360.0
        return d
    }

    /**
     * The longitude to turn [rings] by so that they lie on a flat plane without a jump: the middle of the shape, worked out with each ring
     * followed point to point the short way round and the rings lined up next to the largest. 0 when the shape doesn't cross the
     * antimeridian, and also for a shape that goes all the way round (round a pole, or wider than the globe), which no turn helps.
     */
    public fun center(rings: List<List<GeoPosition>>): Double {
        val unwrapped = rings.map(::unwrap)
        if (unwrapped.any { it == null }) return 0.0
        val largest = unwrapped.indices.filter { rings[it].isNotEmpty() }.maxByOrNull { i ->
            (rings[i].maxOf { it.latitude } - rings[i].minOf { it.latitude }) * (unwrapped[i]!!.max() - unwrapped[i]!!.min())
        } ?: return 0.0
        val reference = (unwrapped[largest]!!.min() + unwrapped[largest]!!.max()) / 2
        var west = Double.MAX_VALUE
        var east = -Double.MAX_VALUE
        var moved = false
        for (ring in unwrapped) {
            if (ring!!.isEmpty()) continue
            val middle = (ring.min() + ring.max()) / 2
            // Whole turns only: near(...) - middle can leave rounding noise (1e-15) that would mark an uncut shape as cut.
            val shift = 360.0 * round((near(middle, reference) - middle) / 360.0)
            if (shift != 0.0) moved = true
            west = minOf(west, ring.min() + shift)
            east = maxOf(east, ring.max() + shift)
        }
        if (east - west >= 360.0) return 0.0
        val cut = moved || west < -180.0 || east > 180.0
        return if (cut) wrap((west + east) / 2) else 0.0
    }

    /** Whether [rings] cross the antimeridian in a way turning them helps with (see [center]). */
    public fun crosses(rings: List<List<GeoPosition>>): Boolean = center(rings) != 0.0

    /** [rings] turned by [by] degrees westward: each longitude becomes `wrap(longitude - by)`. Nothing changes for 0. */
    public fun shifted(rings: List<List<GeoPosition>>, by: Double): List<List<GeoPosition>> =
        if (by == 0.0) rings else rings.map { ring -> ring.map { shifted(it, by) } }

    /** [position] turned by [by] degrees westward (see [shifted]). */
    public fun shifted(position: GeoPosition, by: Double): GeoPosition =
        if (by == 0.0) position else position.copy(longitude = wrap(position.longitude - by))

    /** A longitude of a shape turned by [by] (see [shifted]) turned back; it may come out past ±180 when [wrapped] is false. */
    public fun unshifted(longitude: Double, by: Double, wrapped: Boolean = true): Double =
        if (by == 0.0) longitude else if (wrapped) wrap(longitude + by) else longitude + by

    // The ring's longitudes followed point to point the short way round; null if it goes round a pole (then it doesn't close).
    private fun unwrap(ring: List<GeoPosition>): DoubleArray? {
        val result = DoubleArray(ring.size)
        if (ring.isEmpty()) return result
        var previous = ring.first().longitude
        result[0] = previous
        for (i in 1 until ring.size) {
            previous += shortest(ring[i].longitude - previous)
            result[i] = previous
        }
        val closing = previous + shortest(ring.first().longitude - previous)
        return if (abs(closing - ring.first().longitude) > 1e-6) null else result
    }
}
