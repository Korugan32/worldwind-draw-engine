package com.tcsappdev.worldwinddraw.adapter.layer

import com.tcsappdev.worldwinddraw.adapter.engine.WorldWindDrawEngine
import com.tcsappdev.worldwinddraw.core.geometry.Antimeridian
import com.tcsappdev.worldwinddraw.core.geometry.DrawableEntity
import com.tcsappdev.worldwinddraw.core.geometry.EntityId
import com.tcsappdev.worldwinddraw.core.geometry.GeoPosition
import com.tcsappdev.worldwinddraw.core.geometry.PolygonCenter
import earth.worldwind.geom.AltitudeMode
import earth.worldwind.geom.Offset
import earth.worldwind.geom.Position
import earth.worldwind.geom.Vec3
import earth.worldwind.layer.AbstractLayer
import earth.worldwind.render.Font
import earth.worldwind.render.FontWeight
import earth.worldwind.render.RenderContext
import earth.worldwind.render.Renderable
import earth.worldwind.shape.Label
import earth.worldwind.shape.Path
import earth.worldwind.shape.Polygon
import earth.worldwind.shape.TextAttributes
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * What a [TitleLayer] writes on a shape.
 *
 * @property text the title.
 * @property opacity how much of it shows, 0 to 1: a title that comes and goes with its shape (as in a transition).
 * @property always written even on a shape too small on the screen for a title, and before the others where titles would overlap.
 */
public class ShapeTitle(
    public val text: String,
    public val opacity: Float = 1f,
    public val always: Boolean = false,
)

/**
 * Writes titles on the polygons and lines of a [WorldWindDrawEngine] (a marker has its own label, see
 * [com.tcsappdev.worldwinddraw.core.geometry.MarkerLabel]). Add it after the engine's layer.
 *
 * A polygon's title goes to its *visual centre* ([PolygonCenter]): inside the shape even when it is not convex, in its fattest part
 * when it has several (a country and its islands), away from its holes. A line's title goes half way along it. The place is taken
 * from the shape as it is drawn on that frame, so a title moves with a corner being dragged.
 *
 * So that the map stays readable, a title is left out when its shape is smaller on the screen than [minShapeSize], when it would
 * overlap a title already written (the bigger shape's goes first), and when its place is on the far side of the globe or close to
 * its edge.
 *
 * @param titleOf the title to write on a shape, or `null` for none. It is asked again each time the engine's shapes change.
 */
public class TitleLayer(
    private val engine: WorldWindDrawEngine,
    private val titleOf: (DrawableEntity) -> ShapeTitle?,
) : AbstractLayer("titles") {
    /** The size of the text, in density-independent pixels (WWK scales it for the screen). Changes on the next frame. */
    public var textSize: Int = DEFAULT_TEXT_SIZE

    /** How big a shape (its box's diagonal) must be on the screen for its title, in the units of [DrawLayer.pixelScale]. */
    public var minShapeSize: Double = 56.0

    private var builtSize = -1
    private var builtScale = 0f
    private val attributes = TextAttributes().apply {
        textOffset = Offset.center()
        isDepthTest = false
    }

    private class Entry(val label: Label) {
        var source: Renderable? = null
        var extentMeters = 0.0
        var opacity = 1f
        var always = false
    }

    private val entries = HashMap<EntityId, Entry>()
    private var titledFor: List<DrawableEntity>? = null
    private var titles: Map<EntityId, ShapeTitle> = emptyMap()
    private val shown = ArrayList<Entry>()
    // The screen boxes of the titles written on this frame: left, bottom, right, top.
    private val placed = ArrayList<DoubleArray>()
    private val point = Vec3()
    private val screen = Vec3()

    init {
        isPickEnabled = false
    }

    override fun doRender(rc: RenderContext) {
        val scale = engine.layer.pixelScale
        if (textSize != builtSize || scale != builtScale) {
            builtSize = textSize
            builtScale = scale
            attributes.font = Font("sans-serif", FontWeight.BOLD, textSize)
            attributes.outlineWidth = OUTLINE_WIDTH * if (textOutlineInPixels) scale else 1f
            // A label takes its font when it is made: they are made again.
            entries.clear()
        }
        val entities = engine.entities.value
        if (entities !== titledFor) {
            titledFor = entities
            titles = buildMap { for (shape in entities) titleOf(shape)?.takeIf { it.text.isNotEmpty() }?.let { put(shape.id, it) } }
            entries.keys.retainAll(titles.keys)
        }
        if (titles.isEmpty()) return
        val pixelMeters = rc.pixelSizeAtDistance(rc.camera.position.altitude)
        shown.clear()

        for (renderable in engine.layer) {
            // A shape's body is pickable; its highlight and handles are not.
            if (!renderable.isPickEnabled) continue
            if (renderable !is Polygon && renderable !is Path) continue
            val id = renderable.getUserProperty<EntityId>(DrawLayer.ENTITY_ID_KEY) ?: continue
            val title = titles[id] ?: continue
            if (title.opacity <= 0f) continue
            if (renderable is Polygon && renderable.boundaryCount == 0 || renderable is Path && renderable.positions.size < 2) continue
            val entry = entries.getOrPut(id) { Entry(Label(Position(), title.text, attributes).apply { altitudeMode = AltitudeMode.CLAMP_TO_GROUND }) }
            // The place is worked out again only when the shape is drawn anew.
            if (entry.source !== renderable) {
                entry.source = renderable
                if (renderable is Polygon) {
                    val rings = (0 until renderable.boundaryCount).map { i -> renderable.getBoundary(i).map { GeoPosition(it.latitude.inDegrees, it.longitude.inDegrees) } }
                    visualCentre(rings, entry.label.position)
                    entry.extentMeters = rings.maxOf { extentMeters(it) }
                } else {
                    val path = (renderable as Path).positions.map { GeoPosition(it.latitude.inDegrees, it.longitude.inDegrees) }
                    halfWay(path, entry.label.position)
                    entry.extentMeters = extentMeters(path)
                }
            }
            entry.always = title.always
            if (entry.extentMeters < minShapeSize * scale * pixelMeters && !entry.always) continue
            entry.label.text = title.text
            entry.opacity = title.opacity
            shown += entry
        }
        // The bigger shape's title first; smaller ones that would overlap it are left out.
        shown.sortWith(compareByDescending<Entry> { it.always }.thenByDescending { it.extentMeters })
        placed.clear()
        val gap = TITLE_GAP * scale
        for (entry in shown) {
            rc.geographicToCartesian(entry.label.position, AltitudeMode.CLAMP_TO_GROUND, point)
            // A place that is seen nearly edge on (close to the globe's rim) would put its text off the globe.
            val eye = rc.cameraPoint
            val dx = eye.x - point.x
            val dy = eye.y - point.y
            val dz = eye.z - point.z
            val facing = (point.x * dx + point.y * dy + point.z * dz) / (point.magnitude * sqrt(dx * dx + dy * dy + dz * dz))
            if (facing < MIN_FACING) continue
            if (!rc.project(point, screen)) continue
            val text = rc.getText(entry.label.text, attributes)
            if (text != null) {
                val box = doubleArrayOf(
                    screen.x - text.width / 2.0 - gap, screen.y - text.height / 2.0 - gap,
                    screen.x + text.width / 2.0 + gap, screen.y + text.height / 2.0 + gap,
                )
                if (placed.any { it[0] < box[2] && box[0] < it[2] && it[1] < box[3] && box[1] < it[3] }) continue
                placed += box
            }
            opacity = entry.opacity
            entry.label.render(rc)
        }
        opacity = 1f
    }

    private companion object {
        const val DEFAULT_TEXT_SIZE = 12
        const val OUTLINE_WIDTH = 1.5f
        // Room kept around a title, in the units of DrawLayer.pixelScale.
        const val TITLE_GAP = 4.0
        // The cosine of the angle the place is seen at from the ground; 0.25 is about 15 degrees above the horizon.
        const val MIN_FACING = 0.25
    }
}

// Whether WWK takes a text's outline width in screen pixels on this platform (else in density-independent pixels).
internal expect val textOutlineInPixels: Boolean

/** [rings]' visual centre, worked out with the shape turned whole if it crosses the antimeridian. */
private fun visualCentre(rings: List<List<GeoPosition>>, into: Position) {
    val turn = Antimeridian.center(rings)
    val centre = PolygonCenter.visualCenterOfRings(Antimeridian.shifted(rings, turn), CENTRE_PRECISION).position
    into.setDegrees(centre.latitude, Antimeridian.unshifted(centre.longitude, turn), 0.0)
}

/** The point half way along [path]'s length (on the longitude/latitude plane, the short way across the antimeridian). */
private fun halfWay(path: List<GeoPosition>, into: Position) {
    fun step(i: Int) = Antimeridian.shortest(path[i + 1].longitude - path[i].longitude)
    fun segment(i: Int) = hypot(path[i + 1].latitude - path[i].latitude, step(i))
    var remaining = (0 until path.size - 1).sumOf { segment(it) } / 2.0
    for (i in 0 until path.size - 1) {
        val length = segment(i)
        if (remaining <= length && length > 0.0) {
            val t = remaining / length
            into.setDegrees(
                path[i].latitude + (path[i + 1].latitude - path[i].latitude) * t,
                Antimeridian.wrap(path[i].longitude + step(i) * t),
                0.0,
            )
            return
        }
        remaining -= length
    }
    into.setDegrees(path.first().latitude, path.first().longitude, 0.0)
}

/** Roughly how big [ring] is, in metres: its box's diagonal. */
private fun extentMeters(ring: List<GeoPosition>): Double {
    val south = ring.minOf { it.latitude }
    val north = ring.maxOf { it.latitude }
    // Longitudes taken from the first point the short way round (a ring across the antimeridian).
    val first = ring.first().longitude
    val west = ring.minOf { Antimeridian.near(it.longitude, first) }
    val east = ring.maxOf { Antimeridian.near(it.longitude, first) }
    return hypot((north - south) * METERS_PER_DEGREE, (east - west) * METERS_PER_DEGREE * cos((north + south) / 2.0 * PI / 180.0))
}

private const val METERS_PER_DEGREE = 111_320.0

// A title needs no finer place than this share of the shape's size; finer costs time on every edit.
private const val CENTRE_PRECISION = 0.01
