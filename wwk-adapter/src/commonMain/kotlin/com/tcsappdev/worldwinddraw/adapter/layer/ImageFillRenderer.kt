package com.tcsappdev.worldwinddraw.adapter.layer

import com.tcsappdev.worldwinddraw.adapter.mapper.MAX_IMAGE_DIMENSION
import com.tcsappdev.worldwinddraw.adapter.mapper.decodePixels
import com.tcsappdev.worldwinddraw.adapter.mapper.imageSourceFromPixels
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolygon
import com.tcsappdev.worldwinddraw.core.geometry.GeoPosition
import com.tcsappdev.worldwinddraw.core.raster.ImageFillRasterizer
import com.tcsappdev.worldwinddraw.core.raster.PictureArea
import com.tcsappdev.worldwinddraw.core.raster.PixelImage
import com.tcsappdev.worldwinddraw.core.style.ColorRgba
import com.tcsappdev.worldwinddraw.core.style.ImageFit
import com.tcsappdev.worldwinddraw.core.style.ImageRef
import com.tcsappdev.worldwinddraw.core.style.ShapeStyle
import earth.worldwind.geom.AltitudeMode
import earth.worldwind.geom.Position
import earth.worldwind.render.Renderable
import earth.worldwind.render.image.ImageSource
import earth.worldwind.shape.ShapeAttributes

/**
 * Draws a polygon's [ShapeStyle.ImageFill] when [pictureFill] can't: the picture is placed and cut to the shape by [ImageFillRasterizer] and laid
 * over the shape's bounding box, under the polygon, which keeps its outline and stays pickable.
 *
 * Returns an empty list when the picture can't be produced, in which case the caller draws a placeholder: the image isn't in memory
 * ([ImageRef.Url]), can't be decoded, or the shape is wider than half the globe (see [ImageFillRasterizer.render]). A shape across the
 * antimeridian gets two pictures, one on each side of it: a box that runs past 180 is not one WWK can draw.
 *
 * Producing the picture costs tens of milliseconds, so the result is kept (bounded) until the shape, its picture or its settings change. The
 * opacity is applied when it is drawn, so a fill that fades in or out reuses one picture.
 */
internal fun imageFillSurface(polygon: DrawnPolygon, fill: ShapeStyle.ImageFill): List<Renderable> {
    val bytes = fill.image as? ImageRef.Bytes ?: return emptyList()
    val rings = polygon.rings.map { ring -> ring.map { it.position } }
    val key = FillKey(bytes.key, fill.fit, fill.scale, fill.backgroundColor, fill.repeat, fill.anchorX, fill.anchorY, fill.extendEdges, fill.edgeSoftness, rings)

    val cached = FillCache.results[key]
    val product = cached ?: run {
        val source = FillCache.pixels(bytes) ?: return emptyList()
        val rasterized = ImageFillRasterizer.render(
            source, rings, fill.fit, fill.scale, 1f, MAX_IMAGE_DIMENSION, fill.backgroundColor, fill.repeat, fill.anchorX, fill.anchorY, fill.extendEdges, fill.edgeSoftness,
        )
            ?: return emptyList()
        // The product keeps the pixels (this cache is small and bounded); WWK's texture cache, which can hold hundreds of megabytes, must not.
        val imageSource = imageSourceFromPixels(rasterized.image, retainPixels = false) ?: return emptyList()
        FillProduct(
            imageSource,
            rasterized.image,
            rasterized.minLatitude,
            rasterized.minLongitude,
            rasterized.maxLatitude - rasterized.minLatitude,
            rasterized.maxLongitude - rasterized.minLongitude,
        ).also { FillCache.put(key, it) }
    }
    val area = PictureArea(product.minLatitude, product.minLongitude, product.latitudeSpan, product.longitudeSpan, coversShape = true)
    val west = area.minLongitude
    val east = area.minLongitude + area.longitudeSpan
    // A box past 180 is cut there: each side shows its own share of the one picture, the far side's area moved round by a whole turn.
    val boxes = when {
        east > 180.0 -> listOf(west to 180.0 to area, -180.0 to east - 360.0 to area.shifted(-360.0))
        west < -180.0 -> listOf(west + 360.0 to 180.0 to area.shifted(360.0), -180.0 to east to area)
        else -> listOf(west to east to area)
    }
    return boxes.map { (sides, picture) ->
        val corners = PictureArea(area.minLatitude, sides.first, area.latitudeSpan, sides.second - sides.first, coversShape = true).corners()
        PicturePolygon(corners, ShapeAttributes().apply { isDrawOutline = false }, PictureFill(product.imageSource, false, picture, fill.opacity.coerceIn(0f, 1f))).apply {
            altitudeMode = AltitudeMode.CLAMP_TO_GROUND
            isFollowTerrain = true
            maximumNumEdgeIntervals = 0 // the sides run along the meridians and parallels
            isPickEnabled = false
        }
    }
}

private fun PictureArea.shifted(degrees: Double) = PictureArea(minLatitude, minLongitude + degrees, latitudeSpan, longitudeSpan, coversShape)

private fun PictureArea.corners() = listOf(
    Position.fromDegrees(minLatitude, minLongitude, 0.0),
    Position.fromDegrees(minLatitude, minLongitude + longitudeSpan, 0.0),
    Position.fromDegrees(minLatitude + latitudeSpan, minLongitude + longitudeSpan, 0.0),
    Position.fromDegrees(minLatitude + latitudeSpan, minLongitude, 0.0),
)

private data class FillKey(
    val imageKey: String,
    val fit: ImageFit,
    val scale: Float,
    val background: ColorRgba?,
    val repeat: Boolean,
    val anchorX: Float?,
    val anchorY: Float?,
    val extendEdges: Boolean,
    val edgeSoftness: Float,
    val rings: List<List<GeoPosition>>,
)

private class FillProduct(
    val imageSource: ImageSource,
    /** Held so that the picture can be made again for as long as this product is in the cache (the image source itself holds them weakly). */
    val pixels: PixelImage,
    val minLatitude: Double,
    val minLongitude: Double,
    val latitudeSpan: Double,
    val longitudeSpan: Double,
)

private object FillCache {
    // Bounded so a host that keeps editing shapes can't grow memory without limit (each result is a
    // bitmap, up to about 4 MB). When full the oldest goes and is simply produced again if needed.
    private const val MAX_RESULTS = 8
    private const val MAX_DECODED = 4

    val results = LinkedHashMap<FillKey, FillProduct>()
    private val decoded = LinkedHashMap<String, PixelImage>()

    fun put(key: FillKey, product: FillProduct) {
        if (results.size >= MAX_RESULTS) results.remove(results.keys.first())
        results[key] = product
    }

    /** The decoded pixels of [bytes], decoded once per key (the same bounded-cache reasoning as for in-memory images). */
    fun pixels(bytes: ImageRef.Bytes): PixelImage? {
        decoded[bytes.key]?.let { return it }
        val pixels = decodePixels(bytes.data, MAX_IMAGE_DIMENSION) ?: return null
        if (decoded.size >= MAX_DECODED) decoded.remove(decoded.keys.first())
        decoded[bytes.key] = pixels
        return pixels
    }
}
