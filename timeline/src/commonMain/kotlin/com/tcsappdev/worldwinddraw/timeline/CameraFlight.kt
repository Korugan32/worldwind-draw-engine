package com.tcsappdev.worldwinddraw.timeline

import com.tcsappdev.worldwinddraw.core.animation.Animatable
import com.tcsappdev.worldwinddraw.core.animation.AnimationSpec
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.asinh
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.tanh

/**
 * Where a camera is and where it looks: [latitude] and [longitude] in degrees, [altitude] in metres above the ellipsoid, [heading] in
 * degrees clockwise from north, [tilt] in degrees from looking straight down.
 */
@Serializable
public data class CameraView(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double,
    val heading: Double = 0.0,
    val tilt: Double = 0.0,
)

/** The map's camera, as the flights see it: read where it is, put it somewhere. The host maps it to its globe's camera. */
public interface FlightCamera {
    /** Where the camera is now, or null if there is no map yet. */
    public fun current(): CameraView?

    /** Puts the camera at [view] (and asks the map to draw again). */
    public fun set(view: CameraView)
}

/**
 * The view at [t] (0 to 1) of a flight from [a] to [b]. The path is van Wijk and Nuij's "Smooth and efficient zooming and panning" (2003),
 * the one of Mapbox's `flyTo` and d3's `interpolateZoom`: panning and zooming are worked out together so that the picture moves at the same
 * speed all the way, and for a far target the camera finds out from the distance how high to rise. The position goes along the great
 * circle; the heading turns the short way and the tilt changes evenly.
 */
public fun flight(a: CameraView, b: CameraView, t: Float): CameraView {
    val s = t.toDouble()
    if (s <= 0.0) return a
    if (s >= 1.0) return b
    val (along, width) = zoomPath(viewWidth(a.altitude), viewWidth(b.altitude), centralAngle(a, b) * EARTH_RADIUS, s)
    val (latitude, longitude) = greatCircle(a, b, along)
    val turn = ((b.heading - a.heading + 540.0) % 360.0) - 180.0
    return CameraView(
        latitude, longitude, (width / WIDTH_PER_ALTITUDE).coerceAtMost(MAX_ALTITUDE),
        normalizeHeading(a.heading + turn * s), a.tilt + (b.tilt - a.tilt) * s,
    )
}

/**
 * Ready-made camera moves. [Fly]: from where the camera is (see [flight]). [FromSpace]: dives from high above the target.
 * [Orbit]: the globe turns once around under the camera, which stops on the target. [Follow]: keeps a moving point (a vehicle at the head
 * of a route) under the camera; without one it flies.
 */
@Serializable
public enum class CameraMove { Fly, FromSpace, Orbit, Follow }

/**
 * The view at [t] (0 to 1) of [move] from [from] to [target]. [follow] is where the followed point is at [t] (latitude, longitude), for
 * [CameraMove.Follow]. A moving target ([CameraMove.Orbit], [CameraMove.Follow]) is reached smoothly from [from] in the first part of the move.
 */
public fun cameraMove(from: CameraView, target: CameraView, move: CameraMove, t: Float, follow: Pair<Double, Double>? = null): CameraView =
    when (move) {
        CameraMove.Fly -> flight(from, target, t)
        CameraMove.FromSpace -> flight(target.copy(altitude = SPACE_ALTITUDE, tilt = 0.0), target, t)
        CameraMove.Orbit -> leadIn(from, target.copy(longitude = normalizeLongitude(target.longitude + 360.0 * (1 - t))), t)
        CameraMove.Follow ->
            if (follow == null) flight(from, target, t) else leadIn(from, target.copy(latitude = follow.first, longitude = follow.second), t)
    }

/** The distance between the ground points under [a] and [b], in metres along the great circle (on a sphere). */
public fun groundDistance(a: CameraView, b: CameraView): Double = centralAngle(a, b) * EARTH_RADIUS

/**
 * Flies [camera] from wherever it is to [target] along [flight], over [spec] (its duration and easing). Where it starts is read on the
 * first tick, so it starts from where the steps before it left the camera. Play it on the draw engine; [onFinished] is called once at the end.
 */
public class CameraFlight(
    private val camera: FlightCamera,
    private val target: CameraView,
    private val spec: AnimationSpec,
    private val onFinished: () -> Unit = {},
) : Animatable {
    private var start: CameraView? = null
    private var elapsedMs = 0L
    private var finished = false

    override fun onTick(deltaMs: Long) {
        if (finished) return
        val from = start ?: (camera.current() ?: target).also { start = it }
        elapsedMs += deltaMs
        val fraction = if (spec.durationMs <= 0) 1f else (elapsedMs.toFloat() / spec.durationMs).coerceIn(0f, 1f)
        camera.set(flight(from, target, spec.easing.transform(fraction)))
        if (fraction >= 1f) {
            finished = true
            onFinished()
        }
    }
}

// The camera goes smoothly from where it was onto a moving target in the first part of the move.
private fun leadIn(from: CameraView, view: CameraView, t: Float): CameraView {
    if (t >= LEAD_IN) return view
    val s = t / LEAD_IN
    return flight(from, view, s * s * (3 - 2 * s))
}

// Van Wijk and Nuij's path. w0, w1: the width of the view at the start and at the end; distance: the way between them (same unit); s: 0 to 1.
// Returns how much of the way is behind (0 to 1) and the width of the view then.
internal fun zoomPath(w0: Double, w1: Double, distance: Double, s: Double): Pair<Double, Double> {
    // Not moving: only zooming, the width changes by the same ratio all the way (geometrically).
    if (distance < 1e-6) return s to w0 * exp(ln(w1 / w0) * s)
    val b0 = (w1 * w1 - w0 * w0 + RHO4 * distance * distance) / (2 * w0 * RHO2 * distance)
    val b1 = (w1 * w1 - w0 * w0 - RHO4 * distance * distance) / (2 * w1 * RHO2 * distance)
    // The paper's ln(√(b²+1) − b); −asinh(b) is the same and stays exact when b is large (a far flight).
    val r0 = -asinh(b0)
    val r1 = -asinh(b1)
    val length = (r1 - r0) / RHO
    val r = RHO * s * length + r0
    val along = w0 / (RHO2 * distance) * (cosh(r0) * tanh(r) - sinh(r0))
    return along.coerceIn(0.0, 1.0) to w0 * cosh(r0) / cosh(r)
}

// The width of ground a camera sees is in proportion to its height (a 45° field of view).
private fun viewWidth(altitude: Double) = altitude.coerceAtLeast(1.0) * WIDTH_PER_ALTITUDE

private fun normalizeLongitude(longitude: Double) = ((longitude + 540.0) % 360.0) - 180.0

private fun normalizeHeading(degrees: Double) = ((degrees % 360.0) + 360.0) % 360.0

private fun Double.radians() = this * PI / 180.0

private fun Double.degrees() = this * 180.0 / PI

private fun unit(view: CameraView): Triple<Double, Double, Double> {
    val lat = view.latitude.radians()
    val lon = view.longitude.radians()
    return Triple(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat))
}

private fun centralAngle(a: CameraView, b: CameraView): Double {
    val (ax, ay, az) = unit(a)
    val (bx, by, bz) = unit(b)
    return acos((ax * bx + ay * by + az * bz).coerceIn(-1.0, 1.0))
}

// Spherical interpolation (slerp) along the great circle.
private fun greatCircle(a: CameraView, b: CameraView, s: Double): Pair<Double, Double> {
    val omega = centralAngle(a, b)
    if (omega < 1e-9) return a.latitude to a.longitude
    val (ax, ay, az) = unit(a)
    val (bx, by, bz) = unit(b)
    val wa = sin((1 - s) * omega) / sin(omega)
    val wb = sin(s * omega) / sin(omega)
    val x = wa * ax + wb * bx
    val y = wa * ay + wb * by
    val z = wa * az + wb * bz
    return asin(z.coerceIn(-1.0, 1.0)).degrees() to atan2(y, x).degrees()
}

private const val EARTH_RADIUS = 6_371_008.8
private const val SPACE_ALTITUDE = 20_000_000.0
private const val LEAD_IN = 0.15f
// 2 · tan(45° / 2): from height to the width of the view.
private const val WIDTH_PER_ALTITUDE = 0.8284271247461901
// Not even a flight halfway round the world takes the camera higher than this.
private const val MAX_ALTITUDE = 30_000_000.0
// The balance of zooming and panning: the larger, the further out it zooms. Mapbox's default is 1.42, d3's √2.
private const val RHO = 1.42
private const val RHO2 = RHO * RHO
private const val RHO4 = RHO2 * RHO2
