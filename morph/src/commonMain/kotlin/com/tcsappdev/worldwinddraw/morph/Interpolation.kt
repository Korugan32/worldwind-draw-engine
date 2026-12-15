package com.tcsappdev.worldwinddraw.morph

import com.tcsappdev.worldwinddraw.core.geometry.GeoPosition
import com.tcsappdev.worldwinddraw.core.geometry.MarkerLabel
import com.tcsappdev.worldwinddraw.core.geometry.Vertex
import com.tcsappdev.worldwinddraw.core.style.ColorRgba
import com.tcsappdev.worldwinddraw.core.style.ShapeStyle
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.roundToInt

// The in-between of two values, `t` of the way from [a] (0) to [b] (1). What cannot have a middle (a text, an image, a list) is not
// blended: it stays [a] up to the half way point and is [b] after it, see [step].

internal fun lerp(a: Double, b: Double, t: Float): Double = a + (b - a) * t

internal fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

internal fun <T> step(a: T, b: T, t: Float): T = if (t < 0.5f) a else b

/** An angle in degrees takes the short way round: from 350 to 10 is 20 degrees, not 340 back. The answer is not wrapped (it may pass 360). */
internal fun lerpAngle(a: Float, b: Float, t: Float): Float {
    var delta = (b - a) % 360f
    if (delta > 180f) delta -= 360f else if (delta < -180f) delta += 360f
    return a + delta * t
}

/**
 * Longitude takes the short way round: from 170 to -170 is 20 degrees across the antimeridian, not 340 back across the whole map.
 * The answer stays within -180..180.
 */
internal fun lerpLongitude(a: Double, b: Double, t: Float): Double {
    var delta = b - a
    if (delta > 180.0) delta -= 360.0 else if (delta < -180.0) delta += 360.0
    val longitude = a + delta * t
    return when {
        longitude > 180.0 -> longitude - 360.0
        longitude < -180.0 -> longitude + 360.0
        else -> longitude
    }.coerceIn(-180.0, 180.0)
}

internal fun lerpPosition(a: GeoPosition, b: GeoPosition, t: Float) =
    GeoPosition(lerp(a.latitude, b.latitude, t), lerpLongitude(a.longitude, b.longitude, t), lerp(a.altitude, b.altitude, t))

/**
 * Colours are blended in OKLab (Björn Ottosson, 2020), a space made to follow how people see colour: half way between two colours
 * looks half way, where a plain blend of the sRGB channels goes dull and dark in the middle (red to green through brown). Opacity
 * is blended as it is. The ends are exactly [a] and [b].
 */
internal fun lerpColor(a: ColorRgba, b: ColorRgba, t: Float): ColorRgba {
    if (a == b || t <= 0f) return a
    if (t >= 1f) return b
    val la = toOklab(a)
    val lb = toOklab(b)
    val (red, green, blue) = fromOklab(DoubleArray(3) { la[it] + (lb[it] - la[it]) * t })
    return ColorRgba(red, green, blue, lerp(a.alpha.toFloat(), b.alpha.toFloat(), t).roundToInt().coerceIn(0, 255))
}

private fun linear(channel: Int): Double {
    val c = channel / 255.0
    return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
}

private fun gamma(c: Double): Int {
    val v = if (c <= 0.0031308) 12.92 * c else 1.055 * c.coerceAtLeast(0.0).pow(1 / 2.4) - 0.055
    return (v * 255).roundToInt().coerceIn(0, 255)
}

private fun toOklab(color: ColorRgba): DoubleArray {
    val r = linear(color.red)
    val g = linear(color.green)
    val b = linear(color.blue)
    val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
    val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
    val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
    return doubleArrayOf(
        0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
        1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
        0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
    )
}

private fun fromOklab(lab: DoubleArray): Triple<Int, Int, Int> {
    val l = (lab[0] + 0.3963377774 * lab[1] + 0.2158037573 * lab[2]).pow(3)
    val m = (lab[0] - 0.1055613458 * lab[1] - 0.0638541728 * lab[2]).pow(3)
    val s = (lab[0] - 0.0894841775 * lab[1] - 1.2914855480 * lab[2]).pow(3)
    return Triple(
        gamma(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s),
        gamma(-1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s),
        gamma(-0.0041960863 * l - 0.7034134229 * m + 1.7076926660 * s),
    )
}

/** A colour that may be missing (no background): blended when both are there, otherwise it changes at the half way point. */
private fun lerpOptionalColor(a: ColorRgba?, b: ColorRgba?, t: Float): ColorRgba? =
    if (a != null && b != null) lerpColor(a, b, t) else step(a, b, t)

/**
 * Blends two looks when they are the same kind of look and differ only in what has a middle: two colours, two opacities, the place
 * and size of a picture. A look that changes kind (a colour to a picture), to another picture or pattern, or a hatch to other colours,
 * changes at the half way point; [Morph] lays the two over each other instead (see [blendStyle]).
 */
internal fun lerpStyle(a: ShapeStyle, b: ShapeStyle, t: Float): ShapeStyle = blendStyle(a, b, t) ?: step(a, b, t)

/** [a] at [t] on its way to [b], or null when the two have no middle (another kind of look, another picture or pattern). */
internal fun blendStyle(a: ShapeStyle, b: ShapeStyle, t: Float): ShapeStyle? = when {
    a == b -> a
    a is ShapeStyle.SolidColor && b is ShapeStyle.SolidColor -> ShapeStyle.SolidColor(lerpColor(a.color, b.color, t))
    a is ShapeStyle.ImagePattern && b is ShapeStyle.ImagePattern && a.image == b.image ->
        a.copy(opacity = lerp(a.opacity, b.opacity, t))
    // The picture's place and size move with it; anything else of a picture is part of the image made from it.
    a is ShapeStyle.ImageFill && b is ShapeStyle.ImageFill && a.copy(opacity = b.opacity, scale = b.scale, anchorX = b.anchorX, anchorY = b.anchorY) == b ->
        a.copy(
            opacity = lerp(a.opacity, b.opacity, t), scale = lerp(a.scale, b.scale, t),
            anchorX = lerpAnchor(a.anchorX, b.anchorX, t), anchorY = lerpAnchor(a.anchorY, b.anchorY, t),
        )
    // A hatch's colours are drawn into its tile: each colour in between would be a new texture on every frame.
    a is ShapeStyle.Hatch && b is ShapeStyle.Hatch && a.copy(opacity = b.opacity) == b -> a.copy(opacity = lerp(a.opacity, b.opacity, t))
    else -> null
}

// Where a picture sits in its box (null is the middle).
private fun lerpAnchor(a: Float?, b: Float?, t: Float): Float? = if (a == b) a else lerp(a ?: 0.5f, b ?: 0.5f, t)

/**
 * The same for a look that may be missing, like a polygon's outline: one that is only at one end fades in or out, and two that
 * have no middle change at the half way point.
 */
internal fun lerpOptionalStyle(a: ShapeStyle?, b: ShapeStyle?, t: Float): ShapeStyle? = when {
    a != null && b != null -> lerpStyle(a, b, t)
    a != null -> a.faded(1f - t)
    b != null -> b.faded(t)
    else -> null
}

/** [a] and [b] must have the same vertices, with the same ids in the same order. */
internal fun lerpVertices(a: List<Vertex>, b: List<Vertex>, t: Float): List<Vertex> =
    a.zip(b) { from, to -> Vertex(from.id, lerpPosition(from.position, to.position, t), step(from.metadata, to.metadata, t)) }

/** Two labels with the same text, place and size are blended in colour; any other pair changes at the half way point. */
internal fun lerpLabel(a: MarkerLabel?, b: MarkerLabel?, t: Float): MarkerLabel? {
    if (a == null || b == null || a.text != b.text || a.size != b.size || a.position != b.position) return step(a, b, t)
    return a.copy(color = lerpColor(a.color, b.color, t), outlineColor = lerpOptionalColor(a.outlineColor, b.outlineColor, t))
}
