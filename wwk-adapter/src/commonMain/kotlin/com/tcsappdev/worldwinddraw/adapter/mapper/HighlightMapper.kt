package com.tcsappdev.worldwinddraw.adapter.mapper

import com.tcsappdev.worldwinddraw.adapter.layer.FixedPath
import com.tcsappdev.worldwinddraw.adapter.layer.OutlinePolygon
import com.tcsappdev.worldwinddraw.adapter.layer.ringImage
import com.tcsappdev.worldwinddraw.core.geometry.DrawnMarker
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolygon
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolyline
import com.tcsappdev.worldwinddraw.core.style.ColorRgba
import com.tcsappdev.worldwinddraw.core.style.ShapeStyle
import earth.worldwind.geom.AltitudeMode
import earth.worldwind.shape.Path
import earth.worldwind.shape.Placemark
import earth.worldwind.shape.PlacemarkAttributes
import earth.worldwind.shape.Polygon
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A separate, outline-only [Polygon] drawn *on top of* the entity's own — so the selection
 * highlight changes how the shape's border looks without ever touching its fill (a solid
 * colour or an image pattern) or the user's own [DrawnPolygon.outlineStyle]. Always wider
 * than that outline so it visibly dominates.
 *
 * Not pickable ([Polygon.isPickEnabled] is `false`): WWK skips it during the pick pass, so a
 * tap on the highlighted border still resolves to the real polygon underneath instead of
 * to an untagged renderable `PickInputBridge` wouldn't recognise.
 */
internal fun DrawnPolygon.toWwkHighlight(color: ColorRgba): Polygon {
    val attributes = ShapeStyle.SolidColor(color).toWwkLineAttributes(outlineWidth + HIGHLIGHT_EXTRA_WIDTH).apply {
        isDrawInterior = false
    }
    return OutlinePolygon(densifiedWwkPositions(vertices.map { it.position }, isClosed = true), attributes).apply {
        altitudeMode = AltitudeMode.CLAMP_TO_GROUND
        isFollowTerrain = true
        disableEdgeSubdivision(this)
        for (ring in extraRings) addBoundary(densifiedWwkPositions(ring.map { it.position }, isClosed = true))
        isPickEnabled = false
    }
}

/**
 * A wider [Path] meant to be added *underneath* the entity's own line, so it shows as a halo
 * on both sides of it. A polyline's style IS its stroke (see [ShapeStyle]'s KDoc), so
 * recolouring it would replace the user's own colour — a halo leaves it intact. Not
 * pickable, for the same reason as [toWwkHighlight] on a polygon.
 */
internal fun DrawnPolyline.toWwkHighlight(color: ColorRgba): Path {
    return FixedPath(
        densifiedWwkPositions(vertices.map { it.position }, isClosed = false),
        ShapeStyle.SolidColor(color).toWwkLineAttributes(lineWidth + HIGHLIGHT_EXTRA_WIDTH * 1.5f),
    ).apply {
        altitudeMode = AltitudeMode.CLAMP_TO_GROUND
        isFollowTerrain = true
        disableEdgeSubdivision(this)
        isPickEnabled = false
    }
}

/**
 * A ring around the marker. An icon is taken to be round, or to leave its corners empty; a plain marker is a square, so the ring goes
 * around its corners. A transparent one is where a host draws its own symbol, usually wider than it is high: in between. Not pickable, for the same reason as [toWwkHighlight] on a polygon.
 */
internal fun DrawnMarker.toWwkHighlight(color: ColorRgba): Placemark {
    val reach = when (val style = style) {
        is ShapeStyle.ImageFill, is ShapeStyle.ImagePattern -> 1f
        is ShapeStyle.SolidColor if style.color.alpha == 0 -> 1.2f
        else -> sqrt(2f)
    }
    val width = (size * RING_WIDTH).coerceAtLeast(2f)
    val diameter = size * reach + width * 4
    val ring = ringImage(diameter.roundToInt(), width)
    val attributes =
        if (ring == null) ShapeStyle.SolidColor(color).toWwkPlacemarkAttributes(size + HIGHLIGHT_EXTRA_WIDTH * 2.5f)
        else PlacemarkAttributes.createWithImage(ring).apply {
            imageColor = color.toWwkColor()
            // The empty middle and corners of the picture must not hide what is around the marker.
            isDepthTest = false
        }
    return Placemark(position.toWwkPosition(), attributes).apply {
        altitudeMode = if (position.altitude > 0.0) AltitudeMode.RELATIVE_TO_GROUND else AltitudeMode.CLAMP_TO_GROUND
        isPickEnabled = false
    }
}

private const val HIGHLIGHT_EXTRA_WIDTH = 4f
private const val RING_WIDTH = 0.07f

