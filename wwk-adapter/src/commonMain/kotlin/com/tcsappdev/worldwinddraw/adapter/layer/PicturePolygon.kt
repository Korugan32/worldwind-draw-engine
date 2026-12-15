package com.tcsappdev.worldwinddraw.adapter.layer

import com.tcsappdev.worldwinddraw.adapter.mapper.MAX_IMAGE_DIMENSION
import com.tcsappdev.worldwinddraw.adapter.mapper.decodeImageBytes
import com.tcsappdev.worldwinddraw.adapter.mapper.decodePixels
import com.tcsappdev.worldwinddraw.adapter.mapper.imageSourceFrom
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolygon
import com.tcsappdev.worldwinddraw.core.raster.ImageFillRasterizer
import com.tcsappdev.worldwinddraw.core.raster.PictureArea
import com.tcsappdev.worldwinddraw.core.style.ColorRgba
import com.tcsappdev.worldwinddraw.core.style.ImageFit
import com.tcsappdev.worldwinddraw.core.style.ImageRef
import com.tcsappdev.worldwinddraw.core.style.ShapeStyle
import earth.worldwind.draw.DrawShapeState
import earth.worldwind.geom.Angle
import earth.worldwind.geom.Matrix3
import earth.worldwind.geom.Position
import earth.worldwind.render.RenderContext
import earth.worldwind.render.image.ImageOptions
import earth.worldwind.render.image.ImageSource
import earth.worldwind.render.image.WrapMode
import earth.worldwind.shape.ShapeAttributes
import earth.worldwind.util.kgl.GL_TRIANGLES
import earth.worldwind.util.kgl.GL_UNSIGNED_INT
import kotlin.math.max

/** A picture ready to be laid on a polygon: its image, the place on the ground that image covers, and how opaque it is. */
internal class PictureFill(val image: ImageSource, val repeat: Boolean, val area: PictureArea, val opacity: Float)

/**
 * The picture of [fill] for [polygon], or `null` when it can't be laid on the polygon directly: the image isn't in memory or can't be decoded, or
 * the shape is one [ImageFillRasterizer.pictureArea] has no single place for. Nothing here depends on the shape's outline but its bounding box, so
 * a shape that is being edited needs no new picture.
 */
internal fun pictureFill(polygon: DrawnPolygon, fill: ShapeStyle.ImageFill): PictureFill? {
    val bytes = fill.image as? ImageRef.Bytes ?: return null
    if (fill.fit == ImageFit.Inscribed) return null
    val plain = PictureCache.plain(bytes) ?: return null
    val rings = polygon.rings.map { ring -> ring.map { it.position } }
    val area = ImageFillRasterizer.pictureArea(plain.width, plain.height, rings, fill.fit, fill.scale, fill.anchorX, fill.anchorY) ?: return null
    val softness = if (fill.extendEdges && !fill.repeat) 0f else fill.edgeSoftness
    // Around a picture that leaves part of the shape empty is nothing (or the background): that is drawn into the image's own border, which is what
    // the texture carries on outwards.
    val bordered = !fill.repeat && !fill.extendEdges && !area.coversShape
    if (!bordered && !fill.repeat && softness == 0f && fill.backgroundColor == null) return PictureFill(plain.image, false, area, fill.opacity.coerceIn(0f, 1f))

    val border = if (bordered) max(plain.width, plain.height) / BORDER_FRACTION + 1 else 0
    val image = PictureCache.prepared(bytes, fill.backgroundColor, softness, border, fill.repeat) ?: return null
    val latitudeBorder = area.latitudeSpan * border / plain.height
    val longitudeBorder = area.longitudeSpan * border / plain.width
    return PictureFill(
        image, fill.repeat,
        PictureArea(
            area.minLatitude - latitudeBorder, area.minLongitude - longitudeBorder,
            area.latitudeSpan + 2 * latitudeBorder, area.longitudeSpan + 2 * longitudeBorder, area.coversShape,
        ),
        fill.opacity.coerceIn(0f, 1f),
    )
}

/** The border is this fraction of the picture's longer side: wide enough to still be there when the picture is drawn small. */
private const val BORDER_FRACTION = 8

/** Pictures that are ready to draw. WWK knows an in-memory image by reference, so the same one has to be handed back each time. */
private object PictureCache {
    private const val MAX_ENTRIES = 24

    class Plain(val image: ImageSource, val width: Int, val height: Int)
    private data class PreparedKey(val image: String, val background: ColorRgba?, val softness: Float, val border: Int, val repeat: Boolean)

    private val plain = LinkedHashMap<String, Plain>()
    private val prepared = LinkedHashMap<PreparedKey, ImageSource>()

    fun plain(bytes: ImageRef.Bytes): Plain? = plain.getOrMake(bytes.key) {
        decodeImageBytes(bytes.data, MAX_IMAGE_DIMENSION)?.let { Plain(it.source, it.width, it.height) }
    }

    fun prepared(bytes: ImageRef.Bytes, background: ColorRgba?, softness: Float, border: Int, repeat: Boolean): ImageSource? =
        prepared.getOrMake(PreparedKey(bytes.key, background, softness, border, repeat)) {
            imageSourceFrom { decodePixels(bytes.data, MAX_IMAGE_DIMENSION)?.let { ImageFillRasterizer.prepare(it, background, softness, border) } }
        }

    /** The value of [key], made if it isn't there; the one used longest ago goes when there are too many. */
    private fun <K, V : Any> LinkedHashMap<K, V>.getOrMake(key: K, make: () -> V?): V? {
        val value = remove(key) ?: make() ?: return null
        if (size >= MAX_ENTRIES) remove(keys.first())
        put(key, value)
        return value
    }
}

/**
 * A polygon filled with a picture. The GPU cuts the picture to the polygon's own triangles, so unlike a picture cut to the shape beforehand it costs
 * nothing when the shape changes, and as it is an ordinary surface shape it doesn't break up WWK's batches (a `SurfaceImage` between two polygons
 * makes WWK draw every terrain tile again on every frame).
 */
internal class PicturePolygon(positions: List<Position>, attributes: ShapeAttributes, val picture: PictureFill) : FixedPolygon(positions, attributes) {
    private val toPicture = Matrix3()

    override fun drawInterior(rc: RenderContext, drawState: DrawShapeState, cameraDistance: Double) {
        if (rc.isPickMode || !isSurfaceShape) return super.drawInterior(rc, drawState, cameraDistance)
        if (!activeAttributes.isDrawInterior) return
        val texture = rc.getTexture(picture.image, if (picture.repeat) REPEAT else null) ?: return
        val area = picture.area
        val geometry = data[rc.globeState] ?: return
        // A surface shape's vertices are degrees (longitude, latitude) from its origin: read as texture coordinates they only have to be moved
        // and scaled to the picture's place.
        toPicture.set(
            1.0 / area.longitudeSpan, 0.0, (geometry.vertexOrigin.x - area.minLongitude) / area.longitudeSpan,
            0.0, 1.0 / area.latitudeSpan, (geometry.vertexOrigin.y - area.minLatitude) / area.latitudeSpan,
            0.0, 0.0, 1.0,
        )
        drawState.texture = texture
        drawState.texCoordMatrix.copy(texture.coordTransform).multiplyByMatrix(toPicture)
        drawState.texCoordAttrib.size = 2
        drawState.texCoordAttrib.offset = 0
        drawState.color.set(1f, 1f, 1f, 1f)
        drawState.opacity = rc.currentLayer.opacity * picture.opacity
        drawState.drawElements(GL_TRIANGLES, geometry.topElements.size, GL_UNSIGNED_INT, 0)
    }

    private companion object {
        val REPEAT = ImageOptions().apply { wrapMode = WrapMode.REPEAT }
    }
}

/** A polygon of which only the outline is ever drawn: its inside isn't cut into triangles, which is most of what a polygon costs to build. */
internal class OutlinePolygon(positions: List<Position>, attributes: ShapeAttributes) : FixedPolygon(positions, attributes) {
    // WWK gives a vertex of this type to the vertex list but not to its tessellator (VERTEX_COMBINED).
    override fun addVertex(rc: RenderContext, latitude: Angle, longitude: Angle, altitude: Double, type: Int): Int =
        super.addVertex(rc, latitude, longitude, altitude, type = 2)
}
