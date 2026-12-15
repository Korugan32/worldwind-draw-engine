package com.tcsappdev.worldwinddraw.morph

import com.tcsappdev.worldwinddraw.core.geometry.DrawableEntity
import com.tcsappdev.worldwinddraw.core.geometry.DrawnMarker
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolygon
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolyline
import com.tcsappdev.worldwinddraw.core.geometry.MarkerLabel
import com.tcsappdev.worldwinddraw.core.style.ColorRgba
import com.tcsappdev.worldwinddraw.core.style.ShapeStyle
import kotlin.math.roundToInt

// Making a shape fainter: what a crossfade is made of. [factor] is how much of the opacity is kept (1 all, 0 none).

internal fun ColorRgba.faded(factor: Float) = copy(alpha = (alpha * factor).roundToInt().coerceIn(0, 255))

internal fun ShapeStyle.faded(factor: Float): ShapeStyle = when (this) {
    is ShapeStyle.SolidColor -> copy(color = color.faded(factor))
    is ShapeStyle.ImagePattern -> copy(opacity = opacity * factor)
    is ShapeStyle.ImageFill -> copy(opacity = opacity * factor)
    is ShapeStyle.Hatch -> copy(opacity = opacity * factor)
}

private fun MarkerLabel.faded(factor: Float) = copy(color = color.faded(factor), outlineColor = outlineColor?.faded(factor))

internal fun DrawableEntity.faded(factor: Float): DrawableEntity {
    val f = factor.coerceIn(0f, 1f)
    return when (this) {
        is DrawnPolygon -> copy(style = style.faded(f), outlineStyle = outlineStyle?.faded(f))
        is DrawnPolyline -> copy(style = style.faded(f))
        is DrawnMarker -> copy(style = style.faded(f), label = label?.faded(f))
    }
}

/**
 * How much of the opacity of the look that is going ([oldCover], see [coverOf]) to keep at [t] while the new one ([newCover]) is laid
 * over it at `t` of its own, so that the two together cover the ground beneath as a straight blend from the one to the other would:
 * 1 − (1 − kept)(1 − new) = old + (new − old)·t. Under an opaque new look the old one stays whole until the end; there is never a
 * moment where both are half there and the map shows through.
 */
internal fun keptShare(oldCover: Float, newCover: Float, t: Float): Float {
    if (oldCover <= 0f) return 0f
    val incoming = newCover * t
    if (incoming >= 0.999f) return 0f
    val target = oldCover + (newCover - oldCover) * t
    val kept = 1f - (1f - target) / (1f - incoming)
    return (kept / oldCover).coerceIn(0f, 1f)
}

/**
 * How much of what is beneath a look covers, on average (0 none, 1 all). The gaps of a hatch and the clear parts of a picture show
 * the ground: counted as solid, the old look would stay whole under the new one and vanish at once at the end.
 */
internal fun coverOf(style: ShapeStyle): Float = when (style) {
    is ShapeStyle.SolidColor -> style.color.alpha / 255f
    is ShapeStyle.Hatch -> {
        val lines = (style.thickness / style.spacing).coerceIn(0f, 1f)
        ((style.backgroundColor?.alpha ?: 0) / 255f + (style.color.alpha - (style.backgroundColor?.alpha ?: 0)) / 255f * lines) * style.opacity
    }
    is ShapeStyle.ImageFill -> style.opacity * PICTURE_COVER
    is ShapeStyle.ImagePattern -> style.opacity * PICTURE_COVER
}

/** A shape that is replaced by one it cannot become (a polygon by a line): the new one is whole by the half way point, the old one stays until then. */
internal fun arriving(t: Float): Float = (2f * t).coerceIn(0f, 1f)

/** See [arriving]: the old one leaves in the second half. Half way both are whole: never a moment with neither. */
internal fun leaving(t: Float): Float = (2f * (1f - t)).coerceIn(0f, 1f)

// A picture is taken to leave a tenth of the ground showing.
private const val PICTURE_COVER = 0.9f
